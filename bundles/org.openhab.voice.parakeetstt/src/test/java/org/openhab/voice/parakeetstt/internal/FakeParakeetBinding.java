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

import java.lang.foreign.MemorySegment;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.Nullable;

import io.github.jvoiceproject.parakeet.Parakeet;
import io.github.jvoiceproject.parakeet.internal.ParakeetBinding;

/**
 * Fake {@link ParakeetBinding} replacing the native parakeet.cpp library in tests, with scriptable responses and
 * counters for loaded and freed models. Models whose path contains "vad" are VAD models, all others are ASR models.
 *
 * @author Florian Hotze - Initial contribution
 */
class FakeParakeetBinding implements ParakeetBinding {
    private static final long ASR_CTX_ADDR = 0x1000L;
    private static final long VAD_CTX_ADDR = 0x2000L;
    private static final int MODEL_KIND_ASR = 1;
    private static final int MODEL_KIND_VAD = 5;

    final AtomicInteger modelInitCount = new AtomicInteger();
    final AtomicInteger modelFreeCount = new AtomicInteger();
    final AtomicInteger bundleComponentLoadCount = new AtomicInteger();
    final AtomicInteger streamBeginCount = new AtomicInteger();
    final AtomicInteger streamFeedCount = new AtomicInteger();
    final AtomicInteger streamFedSamples = new AtomicInteger();
    final AtomicInteger batchTranscribeCalls = new AtomicInteger();
    final List<String> streamFeedJsonResponses = new CopyOnWriteArrayList<>();
    final List<String> vadFeedJsonResponses = new CopyOnWriteArrayList<>();
    volatile @Nullable String vadFinalFeedJson = null;

    volatile boolean streamingSupported = true;
    volatile boolean batchTranscribeReturnsNull = false;
    volatile String streamFinishJson = "{\"text\":\"\",\"eou\":false,\"eob\":false,\"frame_sec\":0.0}";
    volatile String batchTranscript = "";
    volatile @Nullable String bundleComponentsJson = null;
    volatile int lastBackends = -1;
    volatile int lastThreads = -1;
    volatile int lastSharedThreads = -1;
    volatile int lastDecoder = -1;
    volatile @Nullable String lastTargetLang = null;
    volatile boolean streamFeedThrows = false;
    volatile boolean loadFails = false;
    /**
     * When set, loading a model whose path contains "slow" blocks until the gate is opened.
     */
    volatile @Nullable CountDownLatch slowLoadGate = null;
    final CountDownLatch slowLoadStarted = new CountDownLatch(1);

    /**
     * Injects a binding through the package-private {@code Parakeet.setInstance}, as parakeet-ffm offers no public
     * API to replace the native binding.
     */
    static void setParakeetInstance(@Nullable ParakeetBinding binding) {
        try {
            Method setInstance = Parakeet.class.getDeclaredMethod("setInstance", ParakeetBinding.class);
            setInstance.setAccessible(true);
            // The receiver is ignored for static methods
            setInstance.invoke(Parakeet.class, binding);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to set Parakeet binding", e);
        }
    }

    /**
     * Waits like a native model load, which cannot be interrupted.
     */
    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    if (latch.await(10, TimeUnit.SECONDS)) {
                        return;
                    }
                    throw new IllegalStateException("Timed out waiting for gate");
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public int parakeet_capi_abi_version() {
        return 10;
    }

    @Override
    public String parakeet_version() {
        return "0.6.1-test";
    }

    @Override
    public MemorySegment parakeet_capi_load(String ggufPath) {
        modelInitCount.incrementAndGet();
        CountDownLatch gate = slowLoadGate;
        if (gate != null && ggufPath.contains("slow")) {
            slowLoadStarted.countDown();
            awaitUninterruptibly(gate);
        }
        if (loadFails) {
            return MemorySegment.NULL;
        }
        return MemorySegment.ofAddress(ggufPath.contains("vad") ? VAD_CTX_ADDR : ASR_CTX_ADDR);
    }

    @Override
    public MemorySegment parakeet_capi_load_component(String ggufPath, String component) {
        bundleComponentLoadCount.incrementAndGet();
        return MemorySegment.ofAddress("vad".equalsIgnoreCase(component) ? VAD_CTX_ADDR : ASR_CTX_ADDR);
    }

    @Override
    public @Nullable String parakeet_capi_bundle_components_json(String ggufPath) {
        return bundleComponentsJson;
    }

    @Override
    public void parakeet_capi_free(MemorySegment ctx) {
        modelFreeCount.incrementAndGet();
    }

    @Override
    public int parakeet_capi_model_kind(MemorySegment ctx) {
        return ctx.address() == VAD_CTX_ADDR ? MODEL_KIND_VAD : MODEL_KIND_ASR;
    }

    @Override
    public String parakeet_capi_last_error(MemorySegment ctx) {
        return "fake error";
    }

    @Override
    public String parakeet_capi_load_error() {
        return "fake load error";
    }

    @Override
    public int parakeet_capi_set_concurrency(MemorySegment ctx, int backends, int threadsEach) {
        this.lastBackends = backends;
        this.lastThreads = threadsEach;
        return backends;
    }

    @Override
    public int parakeet_capi_set_threads(int nThreads) {
        this.lastSharedThreads = nThreads;
        return nThreads;
    }

    @Override
    public @Nullable String parakeet_capi_transcribe_path_lang(MemorySegment ctx, String wavPath, int decoder,
            @Nullable String targetLang) {
        this.lastDecoder = decoder;
        this.lastTargetLang = targetLang;
        return batchTranscript;
    }

    @Override
    public @Nullable String parakeet_capi_transcribe_pcm_lang(MemorySegment ctx, float[] pcm, int nSamples,
            int sampleRate, int decoder, @Nullable String targetLang) {
        batchTranscribeCalls.incrementAndGet();
        this.lastDecoder = decoder;
        this.lastTargetLang = targetLang;
        return batchTranscribeReturnsNull ? null : batchTranscript;
    }

    @Override
    public @Nullable String parakeet_capi_transcribe_path_json(MemorySegment ctx, String wavPath, int decoder) {
        return "{\"text\":\"" + batchTranscript + "\",\"words\":[]}";
    }

    @Override
    public MemorySegment parakeet_capi_stream_begin_lang(MemorySegment ctx, @Nullable String targetLang) {
        this.lastTargetLang = targetLang;
        streamBeginCount.incrementAndGet();
        if (!streamingSupported) {
            return MemorySegment.NULL;
        }
        return MemorySegment.ofAddress(0x3000L);
    }

    @Override
    public @Nullable String parakeet_capi_stream_feed_json(MemorySegment stream, float[] pcm, int nSamples) {
        if (streamFeedThrows) {
            throw new IllegalStateException("fake unexpected failure");
        }
        streamFedSamples.addAndGet(nSamples);
        int idx = streamFeedCount.getAndIncrement();
        if (idx < streamFeedJsonResponses.size()) {
            return streamFeedJsonResponses.get(idx);
        }
        return "{\"text\":\"\",\"eou\":false,\"eob\":false,\"frame_sec\":0.1}";
    }

    @Override
    public @Nullable String parakeet_capi_stream_finalize_json(MemorySegment stream) {
        return streamFinishJson;
    }

    @Override
    public void parakeet_capi_stream_free(MemorySegment stream) {
    }

    @Override
    public @Nullable String parakeet_capi_vad_pcm_json(MemorySegment ctx, float[] pcm, int nSamples, int sampleRate,
            String optionsJson) {
        return "{\"events\":[]}";
    }

    @Override
    public @Nullable String parakeet_capi_vad_path_json(MemorySegment ctx, String wavPath, String optionsJson) {
        return "{\"events\":[]}";
    }

    @Override
    public @Nullable String parakeet_capi_transcribe_path_json_vad_with(MemorySegment asrCtx, MemorySegment vadCtx,
            String wavPath, int decoder, String vadOptsJson) {
        return "{\"text\":\"" + batchTranscript + "\",\"words\":[]}";
    }

    @Override
    public MemorySegment parakeet_capi_vad_stream_begin(MemorySegment vadCtx, int sampleRate, String optionsJson) {
        return MemorySegment.ofAddress(0x4000L);
    }

    @Override
    public @Nullable String parakeet_capi_vad_stream_feed_json(MemorySegment vadStream, float[] pcm, int nSamples,
            int isLast) {
        String finalJson = vadFinalFeedJson;
        if (isLast != 0 && finalJson != null) {
            return finalJson;
        }
        if (!vadFeedJsonResponses.isEmpty()) {
            return vadFeedJsonResponses.removeFirst();
        }
        return "{\"frame_sec\":0.032,\"first_frame\":0,\"events\":[],\"probabilities\":[]}";
    }

    @Override
    public int parakeet_capi_vad_stream_reset(MemorySegment vadStream) {
        return 0;
    }

    @Override
    public void parakeet_capi_vad_stream_free(MemorySegment vadStream) {
    }
}
