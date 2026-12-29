/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.voice.parakeetstt.internal;

import static org.openhab.voice.parakeetstt.internal.ParakeetSTTConstants.*;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.jvoiceproject.parakeet.BundleComponent;
import io.github.jvoiceproject.parakeet.ModelKind;
import io.github.jvoiceproject.parakeet.Parakeet;
import io.github.jvoiceproject.parakeet.ParakeetException;
import io.github.jvoiceproject.parakeet.ParakeetModel;

/**
 * The {@link ParakeetModelManager} loads Parakeet models from the model directory, shares them between concurrent
 * recognitions and, if model preloading is enabled, keeps the models of the current configuration cached across
 * recognitions.
 *
 * <p>
 * Models are reference counted: every {@link #acquire(ParakeetSTTConfiguration)} must be paired with a
 * {@link #release(LoadedModels)}, and models are closed once they are neither used nor cached. Concurrent requests for
 * the same models wait for a single load instead of each loading their own copy.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ParakeetModelManager {
    private final Logger logger = LoggerFactory.getLogger(ParakeetModelManager.class);
    private final Path parakeetFolder;

    /**
     * Synchronization lock coordinating thread-safe access to {@link #sharedModels}, {@link #cached},
     * {@link #pendingLoads}, {@link #active}, {@link #currentConfig} and model lifecycle reference counts.
     */
    private final Object modelLock = new Object();

    /**
     * Open models of the current configuration that new recognitions reuse instead of loading their own copy.
     */
    private @Nullable LoadedModels sharedModels;

    /**
     * Whether the manager holds a reference on {@link #sharedModels} to keep them loaded while unused, i.e. whether
     * model preloading is enabled.
     */
    private boolean cached;

    /**
     * Running model loads by the models they load, which later requests for the same models wait for.
     */
    private final Map<ModelKey, PendingLoad> pendingLoads = new HashMap<>();

    /**
     * Whether the service is active; models loaded after deactivation must not be shared or cached.
     */
    private boolean active;

    /**
     * The current configuration snapshot; only models loaded for it may be shared or cached.
     */
    private @Nullable ParakeetSTTConfiguration currentConfig;

    ParakeetModelManager(Path parakeetFolder) {
        this.parakeetFolder = parakeetFolder;
    }

    /**
     * Activates model sharing and caching for the given configuration.
     *
     * @param config the current configuration snapshot
     */
    void activate(ParakeetSTTConfiguration config) {
        synchronized (modelLock) {
            active = true;
            currentConfig = config;
        }
    }

    /**
     * Updates the current configuration. The shared models are kept if the new configuration still uses them, and
     * they stay cached if model preloading remains enabled; otherwise they are no longer shared or cached.
     *
     * @param config the new configuration snapshot
     */
    void updateConfig(ParakeetSTTConfiguration config) {
        LoadedModels toClose = null;
        synchronized (modelLock) {
            currentConfig = config;
            LoadedModels existing = sharedModels;
            if (existing != null) {
                if (!existing.matches(config)) {
                    sharedModels = null;
                    if (cached) {
                        cached = false;
                        toClose = releaseLocked(existing);
                    }
                } else if (cached && !config.preloadModel) {
                    cached = false;
                    toClose = releaseLocked(existing);
                } else if (!cached && config.preloadModel) {
                    // Keep the models of running recognitions loaded instead of reloading them for the preload
                    cached = true;
                    existing.consumers().incrementAndGet();
                }
            }
        }
        close(toClose);
    }

    /**
     * Deactivates model sharing and caching and unloads the cached models.
     */
    void deactivate() {
        LoadedModels toClose = null;
        synchronized (modelLock) {
            active = false;
            LoadedModels existing = sharedModels;
            sharedModels = null;
            if (existing != null && cached) {
                toClose = releaseLocked(existing);
            }
            cached = false;
        }
        close(toClose);
    }

    /**
     * Loads and caches the models of the given configuration if model preloading is enabled.
     *
     * @apiNote Execute this method asynchronously on a background thread, as loading models may take a while.
     *
     * @param config configuration snapshot to preload the models for
     */
    void preload(ParakeetSTTConfiguration config) {
        if (!config.preloadModel || config.modelName.isBlank()) {
            return;
        }
        try {
            release(acquire(config));
        } catch (InterruptedIOException e) {
            logger.debug("Preloading Parakeet model '{}' was interrupted", config.modelName);
        } catch (IOException | ParakeetException e) {
            logger.warn("Unable to preload Parakeet model '{}': {}", config.modelName, e.getMessage());
        } catch (LinkageError e) {
            logger.warn("Missing or incompatible Parakeet native library: {}", e.getMessage());
        } catch (RuntimeException e) {
            logger.warn("Unexpected error preloading Parakeet model '{}': {}", config.modelName, e.getMessage(), e);
        }
    }

    /**
     * Acquires model instances matching the configuration, reusing the shared models, waiting for a running load of
     * the same models, or loading them from disk.
     *
     * @param config configuration snapshot specifying model files and concurrency parameters
     * @return the acquired {@link LoadedModels} instance with an incremented consumer count
     * @throws IOException if model files cannot be read or validated, or if interrupted while waiting for a load
     */
    LoadedModels acquire(ParakeetSTTConfiguration config) throws IOException {
        PendingLoad load;
        boolean waiting;
        synchronized (modelLock) {
            LoadedModels existing = sharedModels;
            if (existing != null && existing.matches(config)) {
                existing.consumers().incrementAndGet();
                return existing;
            }
            ModelKey key = ModelKey.of(config);
            PendingLoad pending = pendingLoads.get(key);
            if (pending != null) {
                // The reference is handed over by the loader when completing the load
                pending.waiters++;
                load = pending;
                waiting = true;
            } else {
                load = new PendingLoad(key);
                pendingLoads.put(key, load);
                waiting = false;
            }
        }
        return waiting ? awaitLoad(load) : load(config, load);
    }

    /**
     * Releases a consumer reference for the given models and closes them if no consumers remain.
     *
     * @param models the models to release
     */
    void release(LoadedModels models) {
        LoadedModels toClose;
        synchronized (modelLock) {
            toClose = releaseLocked(models);
        }
        close(toClose);
    }

    /**
     * Loads the models for a pending load, then hands them out to the requests waiting for it and shares and caches
     * them if they belong to the current configuration.
     */
    private LoadedModels load(ParakeetSTTConfiguration config, PendingLoad load) throws IOException {
        try {
            LoadedModels loaded = loadModelsFromDisk(config);
            synchronized (modelLock) {
                pendingLoads.remove(load.key(), load);
                loaded.consumers().addAndGet(load.waiters);
                ParakeetSTTConfiguration current = currentConfig;
                // Models of an obsolete configuration or finishing after deactivation are neither shared nor cached.
                // Shared models always match the current configuration, as configuration changes stop sharing others.
                if (active && current != null && loaded.matches(current) && sharedModels == null) {
                    sharedModels = loaded;
                    cached = current.preloadModel;
                    if (cached) {
                        loaded.consumers().incrementAndGet();
                    }
                }
            }
            load.result().complete(loaded);
            return loaded;
        } catch (IOException | RuntimeException | Error e) {
            synchronized (modelLock) {
                pendingLoads.remove(load.key(), load);
            }
            load.result().completeExceptionally(e);
            throw e;
        }
    }

    /**
     * Waits for a pending load whose reference was reserved for the caller.
     */
    private LoadedModels awaitLoad(PendingLoad load) throws IOException {
        try {
            return load.result().get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            // Give back the reference reserved for this caller once the load completes
            load.result().thenAccept(this::release);
            InterruptedIOException interrupted = new InterruptedIOException("Interrupted while waiting for models");
            interrupted.initCause(e);
            throw interrupted;
        } catch (ExecutionException e) {
            // Rethrow the original failure so callers can classify it
            Throwable cause = e.getCause();
            if (cause instanceof IOException ioException) {
                throw ioException;
            } else if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            } else if (cause instanceof Error error) {
                throw error;
            }
            throw new IOException("Failed to load models", cause);
        }
    }

    /**
     * Decrements the consumer count of the given models and, once no consumers remain, stops sharing them.
     *
     * @return the models to close outside the lock, or null if they are still in use
     */
    private @Nullable LoadedModels releaseLocked(LoadedModels models) {
        if (models.consumers().decrementAndGet() > 0) {
            return null;
        }
        if (models.equals(sharedModels)) {
            sharedModels = null;
            cached = false;
        }
        return models;
    }

    private void close(@Nullable LoadedModels models) {
        if (models != null) {
            logger.debug("Unloading Parakeet models '{}'", models.modelName());
            models.close();
        }
    }

    /**
     * Determines the path of a model within the Parakeet model storage directory, whether it exists or not.
     *
     * @param modelName filename or relative name of the model
     * @return absolute {@link Path} of the model file
     * @throws IOException if the model name is empty or escapes the base directory
     */
    Path getModelPath(String modelName) throws IOException {
        String filename = modelName.trim();
        if (filename.isEmpty()) {
            throw new IOException("Model name must not be empty");
        }
        if (!filename.endsWith(MODEL_EXTENSION)) {
            filename = filename + MODEL_EXTENSION;
        }
        Path baseFolder = parakeetFolder.toAbsolutePath().normalize();
        Path modelPath = baseFolder.resolve(filename).normalize();
        if (!modelPath.startsWith(baseFolder)) {
            throw new IOException("Invalid model path outside Parakeet directory: " + modelName);
        }
        return modelPath;
    }

    /**
     * Resolves and validates a model filename within the Parakeet model storage directory.
     *
     * @param modelName filename or relative name of the model
     * @return resolved absolute {@link Path} to the model file
     * @throws IOException if the model name is empty, escapes the base directory, or does not exist
     */
    Path resolveModelPath(String modelName) throws IOException {
        Path modelPath = getModelPath(modelName);
        if (!Files.isRegularFile(modelPath)) {
            throw new IOException("Missing model file: " + modelPath);
        }
        return modelPath;
    }

    /**
     * Loads the ASR model and optional VAD model from disk and configures concurrency parameters.
     *
     * @param config configuration snapshot specifying model files and settings
     * @return new {@link LoadedModels} instance initialized with 1 consumer
     * @throws IOException if model loading or validation fails
     */
    private LoadedModels loadModelsFromDisk(ParakeetSTTConfiguration config) throws IOException {
        // The native library is loaded asynchronously on activation, make sure it is loaded before model access
        Parakeet.loadLibrary();
        Path asrPath = resolveModelPath(config.modelName);
        logger.debug("Loading Parakeet ASR model from {}", asrPath);
        ParakeetModel asrModel = Parakeet.loadModel(asrPath);
        boolean success = false;
        ParakeetModel vadModel = null;
        try {
            if (asrModel.kind() != ModelKind.ASR) {
                throw new IOException("Expected ASR model but '" + asrPath + "' has kind " + asrModel.kind());
            }
            Parakeet.setThreads(config.threads);
            if (config.backends >= 0 && config.threads >= 0) {
                asrModel.setConcurrency(config.backends, config.threads);
            }
            if (!config.vadModelName.isBlank()) {
                Path vadPath = resolveModelPath(config.vadModelName);
                logger.debug("Loading Parakeet VAD model from {}", vadPath);
                vadModel = Parakeet.loadModel(vadPath);
                if (vadModel.kind() != ModelKind.VAD) {
                    throw new IOException("Expected VAD model but '" + vadPath + "' has kind " + vadModel.kind());
                }
            } else {
                vadModel = tryLoadBundleVadComponent(asrPath);
            }
            LoadedModels loaded = new LoadedModels(config.modelName, config.vadModelName, config.backends,
                    config.threads, asrModel, vadModel, new AtomicInteger(1));
            success = true;
            return loaded;
        } finally {
            if (!success) {
                try {
                    if (vadModel != null) {
                        vadModel.close();
                    }
                } finally {
                    asrModel.close();
                }
            }
        }
    }

    /**
     * Attempts to find and load a bundled VAD model component from a unified GGUF bundle file.
     *
     * @param bundlePath path to the GGUF model bundle
     * @return loaded VAD {@link ParakeetModel}, or null if the file is not a bundle or lacks a VAD component
     */
    private @Nullable ParakeetModel tryLoadBundleVadComponent(Path bundlePath) {
        try {
            List<BundleComponent> components = Parakeet.bundleComponents(bundlePath);
            for (BundleComponent component : components) {
                if (BUNDLE_VAD_COMPONENT.equalsIgnoreCase(component.name())
                        || BUNDLE_VAD_COMPONENT.equalsIgnoreCase(component.kind())) {
                    logger.debug("Loading bundled VAD component '{}' from {}", component.name(), bundlePath);
                    ParakeetModel vadModel = Parakeet.loadModel(bundlePath, component.name());
                    if (vadModel.kind() == ModelKind.VAD) {
                        return vadModel;
                    }
                    vadModel.close();
                }
            }
        } catch (ParakeetException e) {
            logger.debug("Model '{}' is not a bundle or has no VAD component: {}", bundlePath.getFileName(),
                    e.getMessage());
        }
        return null;
    }

    /**
     * Identifies the models loaded for a configuration, i.e. the configuration parameters that require reloading the
     * models when changed.
     */
    private record ModelKey(String modelName, String vadModelName, int backends, int threads) {
        static ModelKey of(ParakeetSTTConfiguration config) {
            return new ModelKey(config.modelName, config.vadModelName, config.backends, config.threads);
        }
    }

    /**
     * A running model load that later requests for the same models wait for.
     */
    private static final class PendingLoad {
        private final ModelKey key;
        private final CompletableFuture<LoadedModels> result = new CompletableFuture<>();

        /**
         * Number of waiting requests whose references the loader adds when completing the load, guarded by
         * {@link ParakeetModelManager#modelLock}.
         */
        private int waiters;

        PendingLoad(ModelKey key) {
            this.key = key;
        }

        ModelKey key() {
            return key;
        }

        CompletableFuture<LoadedModels> result() {
            return result;
        }
    }
}
