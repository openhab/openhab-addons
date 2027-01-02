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
package org.openhab.voice.glinerhli.internal.model;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import ai.djl.huggingface.tokenizers.jni.LibUtils;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

/**
 * Loading and lifecycle helpers for ONNX Runtime sessions and Hugging Face tokenizers.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class OnnxRuntimeSupport {

    /**
     * A thread context class loader change, to be restored in a {@code finally} block.
     */
    @FunctionalInterface
    public interface ContextClassLoaderScope {
        /**
         * Restores the previous thread context class loader.
         */
        void restore();
    }

    private static final String DJL_CACHE_DIR_PROPERTY = "ENGINE_CACHE_DIR";
    private static final String DJL_FLAVOR_PROPERTY = "RUST_FLAVOR";

    private static boolean tokenizerLibraryLoaded; // guarded by the class

    private OnnxRuntimeSupport() {
    }

    /**
     * Sets the thread context class loader to the bundle class loader of the given class until the returned scope is
     * restored. ONNX Runtime and DJL locate their native libraries through the thread context class loader, which in
     * OSGi is not the bundle class loader of the calling thread.
     *
     * @apiNote The caller must call {@link ContextClassLoaderScope#restore()} after loading the native libraries.
     */
    public static ContextClassLoaderScope useBundleClassLoader(Class<?> owner) {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(owner.getClassLoader());
        return () -> thread.setContextClassLoader(previous);
    }

    /**
     * Creates the session options for an inference session. At most 4 threads per inference: more rarely pays off for
     * these small models and would starve other openHAB work; inter-op parallelism is pointless for sequential encoder
     * graphs.
     *
     * @apiNote The caller must close the options.
     */
    public static OrtSession.SessionOptions createSessionOptions() throws OrtException {
        int intraThreads = Math.clamp(Runtime.getRuntime().availableProcessors(), 1, 4);
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        try {
            options.setIntraOpNumThreads(intraThreads);
            options.setInterOpNumThreads(1);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
        } catch (OrtException e) {
            options.close();
            throw e;
        }
        return options;
    }

    /**
     * Loads the {@code tokenizer.json} of the given model directory. Requires the bundle class loader, see
     * {@link #useBundleClassLoader(Class)}.
     *
     * @param options DJL tokenizer options, e.g. padding and truncation
     */
    public static HuggingFaceTokenizer loadTokenizer(Path modelDir, Map<String, String> options) throws IOException {
        loadTokenizerLibrary();
        return HuggingFaceTokenizer.newInstance(modelDir.resolve("tokenizer.json"), options);
    }

    /**
     * Loads the native library of DJL from a new temporary directory instead of its fixed cache directory. The JVM
     * refuses to load the same file in two class loaders, so a reloaded bundle could not load it from the cache.
     */
    private static synchronized void loadTokenizerLibrary() throws IOException {
        if (tokenizerLibraryLoaded) {
            return;
        }
        Path directory = Files.createTempDirectory("glinerhli-tokenizers");
        // DJL can only be configured through system properties, which it reads when its LibUtils class is initialized
        String previousCacheDir = System.getProperty(DJL_CACHE_DIR_PROPERTY);
        String previousFlavor = System.getProperty(DJL_FLAVOR_PROPERTY);
        try {
            System.setProperty(DJL_CACHE_DIR_PROPERTY, directory.toString());
            // The library for GPUs is not bundled and would be downloaded into each new directory
            System.setProperty(DJL_FLAVOR_PROPERTY, "cpu");
            LibUtils.checkStatus();
            tokenizerLibraryLoaded = true;
        } finally {
            restoreProperty(DJL_CACHE_DIR_PROPERTY, previousCacheDir);
            restoreProperty(DJL_FLAVOR_PROPERTY, previousFlavor);
            deleteDirectory(directory);
        }
    }

    private static void restoreProperty(String key, @Nullable String value) {
        if (value != null) {
            System.setProperty(key, value);
        } else {
            System.clearProperty(key);
        }
    }

    /**
     * Deletes the directory, on JVM exit if that is not possible yet: Windows locks loaded libraries.
     */
    private static void deleteDirectory(Path directory) throws IOException {
        List<Path> paths;
        try (Stream<Path> files = Files.walk(directory)) {
            paths = files.toList();
        }
        // Children first. Files are deleted on exit in the reverse order of their registration.
        for (Path path : paths.reversed()) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                paths.forEach(remaining -> remaining.toFile().deleteOnExit());
                return;
            }
        }
    }

    /**
     * Copies the remaining values of a float tensor. The tensor stays owned by its {@link OrtSession.Result}.
     */
    public static float[] readFloats(OnnxTensor tensor) {
        FloatBuffer buffer = tensor.getFloatBuffer();
        float[] values = new float[buffer.remaining()];
        buffer.get(values);
        return values;
    }

    /**
     * Closes the resources loaded before a failure, in the given order, adding exceptions while closing to the
     * failure as suppressed.
     */
    public static void closeOnFailure(Throwable failure, @Nullable AutoCloseable... resources) {
        for (AutoCloseable resource : resources) {
            if (resource != null) {
                try {
                    resource.close();
                } catch (Exception e) {
                    failure.addSuppressed(e);
                }
            }
        }
    }

    /**
     * Closes the resources in the given order, logging exceptions while closing at debug level.
     */
    public static void closeQuietly(Logger logger, @Nullable AutoCloseable... resources) {
        for (AutoCloseable resource : resources) {
            if (resource != null) {
                try {
                    resource.close();
                } catch (Exception e) {
                    logger.debug("Error closing {}: {}", resource.getClass().getSimpleName(), e.getMessage());
                }
            }
        }
    }
}
