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

import static org.hamcrest.CoreMatchers.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.jvoiceproject.parakeet.ModelKind;
import io.github.jvoiceproject.parakeet.ParakeetException;
import io.github.jvoiceproject.parakeet.ParakeetModel;

/**
 * Unit tests for {@link ParakeetModelManager}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ParakeetModelManagerTest {
    private @TempDir @NonNullByDefault({}) Path tempDir;
    private @NonNullByDefault({}) FakeParakeetBinding fakeBinding;
    private @NonNullByDefault({}) ParakeetModelManager manager;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @BeforeEach
    void setUp() {
        fakeBinding = new FakeParakeetBinding();
        FakeParakeetBinding.setParakeetInstance(fakeBinding);
        manager = new ParakeetModelManager(tempDir);
    }

    @AfterEach
    void tearDown() {
        manager.deactivate();
        executor.shutdownNow();
        FakeParakeetBinding.setParakeetInstance(null);
    }

    private void createModel(String filename) throws IOException {
        GgufTestFiles.create(tempDir, filename, null, "parakeet", null);
    }

    private static ParakeetSTTConfiguration config(String modelName, boolean preloadModel) {
        ParakeetSTTConfiguration config = new ParakeetSTTConfiguration();
        config.modelName = modelName;
        config.vadModelName = "";
        config.preloadModel = preloadModel;
        return config;
    }

    /**
     * Starts an acquire on a new thread and waits until it is parked waiting for the running load.
     */
    private WaitingAcquire startWaitingAcquire(ParakeetSTTConfiguration config) throws InterruptedException {
        CompletableFuture<LoadedModels> result = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                result.complete(manager.acquire(config));
            } catch (IOException | RuntimeException e) {
                result.completeExceptionally(e);
            }
        });
        thread.setDaemon(true);
        thread.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.WAITING) {
            if (System.nanoTime() > deadline) {
                fail("Acquire did not wait for the running load");
            }
            Thread.sleep(10);
        }
        return new WaitingAcquire(thread, result);
    }

    private record WaitingAcquire(Thread thread, CompletableFuture<LoadedModels> result) {
    }

    @Test
    void acquireLoadsModelsAndReleaseClosesThemWithoutPreloading() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration config = config("asr", false);
        manager.activate(config);

        LoadedModels models = manager.acquire(config);
        assertThat(models.asrModel().kind(), is(ModelKind.ASR));
        assertThat(models.vadModel(), is(nullValue()));
        assertThat(fakeBinding.modelInitCount.get(), is(1));

        manager.release(models);
        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void acquireAppliesConcurrencySettings() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", false);
        config.backends = 2;
        config.threads = 6;
        manager.activate(config);

        manager.release(manager.acquire(config));

        assertThat(fakeBinding.lastBackends, is(2));
        assertThat(fakeBinding.lastThreads, is(6));
    }

    @Test
    void acquireRestoresDefaultSharedThreadCountWhenThreadsAreReset() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration limited = config("asr.gguf", false);
        limited.threads = 3;
        manager.activate(limited);
        manager.release(manager.acquire(limited));
        assertThat(fakeBinding.lastSharedThreads, is(3));

        ParakeetSTTConfiguration defaults = config("asr.gguf", false);
        manager.updateConfig(defaults);
        manager.release(manager.acquire(defaults));

        assertThat(fakeBinding.lastSharedThreads, is(Math.clamp(Runtime.getRuntime().availableProcessors(), 1, 8)));
    }

    @Test
    void preloadCachesModelsForReuseUntilDeactivation() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", true);
        manager.activate(config);

        manager.preload(config);
        assertThat(fakeBinding.modelInitCount.get(), is(1));

        manager.release(manager.acquire(config));
        assertThat(fakeBinding.modelInitCount.get(), is(1));
        assertThat(fakeBinding.modelFreeCount.get(), is(0));

        manager.deactivate();
        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void preloadDoesNothingWhenDisabled() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", false);
        manager.activate(config);

        manager.preload(config);

        assertThat(fakeBinding.modelInitCount.get(), is(0));
    }

    @Test
    void updateConfigUnloadsCachedModelsWhenModelChanges() throws IOException {
        createModel("asr.gguf");
        createModel("other.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", true);
        manager.activate(config);
        manager.preload(config);

        manager.updateConfig(config("other.gguf", true));

        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void updateConfigUnloadsCachedModelsWhenPreloadingIsDisabled() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", true);
        manager.activate(config);
        manager.preload(config);

        manager.updateConfig(config("asr.gguf", false));

        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void updateConfigKeepsCachedModelsWhenModelSettingsAreUnchanged() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", true);
        manager.activate(config);
        manager.preload(config);

        ParakeetSTTConfiguration newConfig = config("asr.gguf", true);
        newConfig.vadThreshold = 0.7;
        newConfig.maxSilenceSeconds = 2.0;
        manager.updateConfig(newConfig);
        manager.preload(newConfig);
        manager.release(manager.acquire(newConfig));

        assertThat(fakeBinding.modelInitCount.get(), is(1));
        assertThat(fakeBinding.modelFreeCount.get(), is(0));
    }

    @Test
    void enablingPreloadingCachesModelsInUse() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", false);
        manager.activate(config);
        LoadedModels models = manager.acquire(config);

        ParakeetSTTConfiguration newConfig = config("asr.gguf", true);
        manager.updateConfig(newConfig);
        manager.release(models);
        assertThat(fakeBinding.modelFreeCount.get(), is(0));

        manager.preload(newConfig);
        assertThat(fakeBinding.modelInitCount.get(), is(1));

        manager.deactivate();
        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void unloadedModelsStayOpenUntilReleased() throws IOException {
        createModel("asr.gguf");
        createModel("other.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", true);
        manager.activate(config);
        manager.preload(config);
        LoadedModels models = manager.acquire(config);

        manager.updateConfig(config("other.gguf", true));
        assertThat(fakeBinding.modelFreeCount.get(), is(0));

        manager.release(models);
        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void modelsInUseAreSharedWithoutPreloading() throws IOException {
        createModel("asr.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", false);
        manager.activate(config);

        LoadedModels first = manager.acquire(config);
        LoadedModels second = manager.acquire(config);
        assertThat(second, is(sameInstance(first)));
        assertThat(fakeBinding.modelInitCount.get(), is(1));

        manager.release(first);
        assertThat(fakeBinding.modelFreeCount.get(), is(0));
        manager.release(second);
        assertThat(fakeBinding.modelFreeCount.get(), is(1));

        // Closed models are not reused
        manager.release(manager.acquire(config));
        assertThat(fakeBinding.modelInitCount.get(), is(2));
    }

    @Test
    void concurrentAcquiresWaitForSingleLoad() throws Exception {
        createModel("slow.gguf");
        CountDownLatch slowLoadGate = new CountDownLatch(1);
        fakeBinding.slowLoadGate = slowLoadGate;
        ParakeetSTTConfiguration config = config("slow.gguf", false);
        manager.activate(config);

        Future<LoadedModels> loader = executor.submit(() -> manager.acquire(config));
        assertTrue(fakeBinding.slowLoadStarted.await(5, TimeUnit.SECONDS));
        WaitingAcquire waiter = startWaitingAcquire(config);

        slowLoadGate.countDown();
        LoadedModels first = loader.get(5, TimeUnit.SECONDS);
        LoadedModels second = waiter.result.get(5, TimeUnit.SECONDS);

        assertThat(second, is(sameInstance(first)));
        assertThat(fakeBinding.modelInitCount.get(), is(1));
        manager.release(first);
        assertThat(fakeBinding.modelFreeCount.get(), is(0));
        manager.release(second);
        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void failedLoadIsReportedToWaitersAndRetried() throws Exception {
        createModel("slow.gguf");
        CountDownLatch slowLoadGate = new CountDownLatch(1);
        fakeBinding.slowLoadGate = slowLoadGate;
        fakeBinding.loadFails = true;
        ParakeetSTTConfiguration config = config("slow.gguf", false);
        manager.activate(config);

        Future<LoadedModels> loader = executor.submit(() -> manager.acquire(config));
        assertTrue(fakeBinding.slowLoadStarted.await(5, TimeUnit.SECONDS));
        WaitingAcquire waiter = startWaitingAcquire(config);

        slowLoadGate.countDown();
        ExecutionException loaderError = assertThrows(ExecutionException.class, () -> loader.get(5, TimeUnit.SECONDS));
        ExecutionException waiterError = assertThrows(ExecutionException.class,
                () -> waiter.result.get(5, TimeUnit.SECONDS));
        assertThat(loaderError.getCause(), instanceOf(ParakeetException.class));
        assertThat(waiterError.getCause(), is(sameInstance(loaderError.getCause())));

        fakeBinding.loadFails = false;
        manager.release(manager.acquire(config));
        assertThat(fakeBinding.modelInitCount.get(), is(2));
    }

    @Test
    void interruptedWaiterReleasesItsReference() throws Exception {
        createModel("slow.gguf");
        CountDownLatch slowLoadGate = new CountDownLatch(1);
        fakeBinding.slowLoadGate = slowLoadGate;
        ParakeetSTTConfiguration config = config("slow.gguf", false);
        manager.activate(config);

        Future<LoadedModels> loader = executor.submit(() -> manager.acquire(config));
        assertTrue(fakeBinding.slowLoadStarted.await(5, TimeUnit.SECONDS));
        WaitingAcquire waiter = startWaitingAcquire(config);

        waiter.thread.interrupt();
        ExecutionException waiterError = assertThrows(ExecutionException.class,
                () -> waiter.result.get(5, TimeUnit.SECONDS));
        assertThat(waiterError.getCause(), instanceOf(InterruptedIOException.class));

        slowLoadGate.countDown();
        manager.release(loader.get(5, TimeUnit.SECONDS));
        assertThat(fakeBinding.modelInitCount.get(), is(1));
        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void loadFinishingAfterDeactivationIsNotCached() throws Exception {
        createModel("slow.gguf");
        CountDownLatch slowLoadGate = new CountDownLatch(1);
        fakeBinding.slowLoadGate = slowLoadGate;
        ParakeetSTTConfiguration config = config("slow.gguf", true);
        manager.activate(config);

        Future<?> preload = executor.submit(() -> manager.preload(config));
        assertTrue(fakeBinding.slowLoadStarted.await(5, TimeUnit.SECONDS));
        manager.deactivate();
        slowLoadGate.countDown();
        preload.get(5, TimeUnit.SECONDS);

        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void loadForObsoleteConfigDoesNotEvictCurrentCache() throws Exception {
        createModel("slow.gguf");
        createModel("fast.gguf");
        CountDownLatch slowLoadGate = new CountDownLatch(1);
        fakeBinding.slowLoadGate = slowLoadGate;
        ParakeetSTTConfiguration slowConfig = config("slow.gguf", true);
        manager.activate(slowConfig);

        Future<?> slowPreload = executor.submit(() -> manager.preload(slowConfig));
        assertTrue(fakeBinding.slowLoadStarted.await(5, TimeUnit.SECONDS));
        ParakeetSTTConfiguration fastConfig = config("fast.gguf", true);
        manager.updateConfig(fastConfig);
        manager.preload(fastConfig);
        assertThat(fakeBinding.modelInitCount.get(), is(2));

        // The obsolete slow model is released without evicting the cached fast model
        slowLoadGate.countDown();
        slowPreload.get(5, TimeUnit.SECONDS);
        assertThat(fakeBinding.modelFreeCount.get(), is(1));

        manager.release(manager.acquire(fastConfig));
        assertThat(fakeBinding.modelInitCount.get(), is(2));
        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void acquireLoadsConfiguredVadModel() throws IOException {
        createModel("asr.gguf");
        createModel("silero-vad.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", false);
        config.vadModelName = "silero-vad";
        manager.activate(config);

        LoadedModels models = manager.acquire(config);
        ParakeetModel vadModel = models.vadModel();
        assertNotNull(vadModel);
        assertThat(vadModel.kind(), is(ModelKind.VAD));

        manager.release(models);
        assertThat(fakeBinding.modelFreeCount.get(), is(2));
    }

    @Test
    void acquireLoadsVadComponentFromBundle() throws IOException {
        GgufTestFiles.create(tempDir, "bundle.gguf", null, "parakeet-bundle", null);
        fakeBinding.bundleComponentsJson = "[{\"name\":\"asr\",\"kind\":\"asr\",\"offset\":0,\"size\":100},{\"name\":\"vad\",\"kind\":\"vad\",\"offset\":100,\"size\":50}]";
        ParakeetSTTConfiguration config = config("bundle.gguf", false);
        manager.activate(config);

        LoadedModels models = manager.acquire(config);
        ParakeetModel vadModel = models.vadModel();
        assertNotNull(vadModel);
        assertThat(vadModel.kind(), is(ModelKind.VAD));
        assertThat(fakeBinding.bundleComponentLoadCount.get(), is(1));
        manager.release(models);
    }

    @Test
    void acquireRejectsVadModelAsAsrModel() throws IOException {
        createModel("silero-vad.gguf");
        ParakeetSTTConfiguration config = config("silero-vad.gguf", false);
        manager.activate(config);

        assertThrows(IOException.class, () -> manager.acquire(config));
        assertThat(fakeBinding.modelFreeCount.get(), is(1));
    }

    @Test
    void acquireRejectsAsrModelAsVadModelAndClosesBoth() throws IOException {
        createModel("asr.gguf");
        createModel("other-asr.gguf");
        ParakeetSTTConfiguration config = config("asr.gguf", false);
        config.vadModelName = "other-asr.gguf";
        manager.activate(config);

        assertThrows(IOException.class, () -> manager.acquire(config));
        assertThat(fakeBinding.modelFreeCount.get(), is(2));
    }

    @Test
    void resolveModelPathAppendsExtension() throws IOException {
        createModel("asr.gguf");

        assertThat(manager.resolveModelPath(" asr "), is(tempDir.toAbsolutePath().normalize().resolve("asr.gguf")));
    }

    @Test
    void resolveModelPathRejectsInvalidNames() throws IOException {
        Path modelFolder = Files.createDirectories(tempDir.resolve("models"));
        ParakeetModelManager modelFolderManager = new ParakeetModelManager(modelFolder);
        createModel("outside.gguf");

        assertThrows(IOException.class, () -> modelFolderManager.resolveModelPath(" "));
        assertThrows(IOException.class, () -> modelFolderManager.resolveModelPath("missing"));
        assertThrows(IOException.class, () -> modelFolderManager.resolveModelPath("../outside"));
    }
}
