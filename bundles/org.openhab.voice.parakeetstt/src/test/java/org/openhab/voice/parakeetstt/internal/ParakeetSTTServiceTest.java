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
import static org.mockito.Mockito.*;
import static org.openhab.voice.parakeetstt.internal.ParakeetSTTConstants.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.core.audio.AudioFormat;
import org.openhab.core.audio.AudioStream;
import org.openhab.core.audio.ByteArrayAudioStream;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.voice.stt.RecognitionStartEvent;
import org.openhab.core.voice.stt.RecognitionStopEvent;
import org.openhab.core.voice.stt.STTEvent;
import org.openhab.core.voice.stt.STTException;
import org.openhab.core.voice.stt.STTListener;
import org.openhab.core.voice.stt.STTServiceHandle;
import org.openhab.core.voice.stt.SpeechRecognitionErrorEvent;
import org.openhab.core.voice.stt.SpeechRecognitionEvent;
import org.openhab.voice.parakeetstt.internal.util.ModelTestServer;
import org.osgi.framework.Bundle;

/**
 * Unit tests for {@link ParakeetSTTService}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ParakeetSTTServiceTest {
    private static final AudioFormat RAW_PCM_FORMAT = new AudioFormat(AudioFormat.CONTAINER_NONE,
            AudioFormat.CODEC_PCM_SIGNED, false, 16, null, (long) SAMPLE_RATE, 1);

    private @TempDir @NonNullByDefault({}) Path tempDir;
    private @NonNullByDefault({}) FakeParakeetBinding fakeBinding;
    private @NonNullByDefault({}) TranslationProvider i18nProvider;
    private @NonNullByDefault({}) Bundle bundle;
    private @NonNullByDefault({}) ModelTestServer server;
    private @NonNullByDefault({}) ParakeetSTTService service;

    @BeforeEach
    void setUp() throws Exception {
        fakeBinding = new FakeParakeetBinding();
        FakeParakeetBinding.setParakeetInstance(fakeBinding);

        LocaleProvider localeProvider = mock(LocaleProvider.class);
        when(localeProvider.getLocale()).thenReturn(Locale.ENGLISH);
        // Like the translation provider, fall back to the default text when there is no translation
        i18nProvider = mock(TranslationProvider.class);
        when(i18nProvider.getText(any(), anyString(), anyString(), any()))
                .thenAnswer(invocation -> invocation.getArgument(2));
        bundle = mock(Bundle.class);
        server = new ModelTestServer();
        service = new ParakeetSTTService(localeProvider, i18nProvider, bundle, tempDir,
                server.createDownloader(Duration.ofSeconds(30)));
    }

    @AfterEach
    void tearDown() throws Exception {
        service.deactivate();
        server.close();
        FakeParakeetBinding.setParakeetInstance(null);
    }

    private void activate(Map<String, Object> config) {
        service.activate(withoutDefaultVadModel(config));
    }

    private void modified(Map<String, Object> config) {
        service.modified(withoutDefaultVadModel(config));
    }

    /**
     * Only tests configuring a VAD model depend on one.
     */
    private static Map<String, Object> withoutDefaultVadModel(Map<String, Object> config) {
        Map<String, Object> result = new HashMap<>(config);
        result.putIfAbsent("vadModelName", "");
        return result;
    }

    /**
     * Creates a model file that is not in the model directory, but available for download.
     */
    private void provideDownload(String filename, String architecture) throws IOException {
        Path path = createGgufModelFile(filename, null, architecture, null);
        server.files.put(filename, Files.readAllBytes(path));
        Files.delete(path);
    }

    private STTEvent recognize() throws Exception {
        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }
        return listener.events.getLast();
    }

    private Path createGgufModelFile(String filename, @Nullable String name, @Nullable String architecture,
            @Nullable List<String> languages) throws IOException {
        return GgufTestFiles.create(tempDir, filename, name, architecture, languages);
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("Condition not met within timeout");
            }
            Thread.sleep(10);
        }
    }

    private static AudioStream createAudioStream(int numSamples) {
        byte[] bytes = new byte[numSamples * Short.BYTES];
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < numSamples; i++) {
            buffer.putShort((short) 1000);
        }
        return new ByteArrayAudioStream(bytes, RAW_PCM_FORMAT);
    }

    @Test
    void getSupportedLocalesAndFormats() {
        activate(Map.of());
        assertEquals(Set.of(Locale.ENGLISH), service.getSupportedLocales());

        assertEquals(2, service.getSupportedFormats().size());
        AudioFormat unsupported = new AudioFormat(AudioFormat.CONTAINER_NONE, AudioFormat.CODEC_MP3, false, 16, null,
                16000L, 1);
        STTListener listener = event -> {
        };
        assertThrows(STTException.class,
                () -> service.recognize(listener, new ByteArrayAudioStream(new byte[0], unsupported), Locale.ENGLISH));
    }

    @Test
    void streamingModeRecognizesAndFlushesOnEou() throws Exception {
        createGgufModelFile("streaming-model.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = true;
        // Deltas are raw slices of the running transcript and may split words
        fakeBinding.streamFeedJsonResponses
                .add("{\"text\":\" Turn on the li\",\"eou\":false,\"eob\":false,\"frame_sec\":0.1}");
        fakeBinding.streamFeedJsonResponses.add("{\"text\":\"ght\",\"eou\":true,\"eob\":false,\"frame_sec\":0.2}");
        fakeBinding.streamFinishJson = "{\"text\":\".\",\"eou\":true,\"eob\":false,\"frame_sec\":0.2}";

        activate(Map.of( //
                "modelName", "streaming-model.gguf", //
                "mode", "STREAMING", //
                "stepSeconds", 0.1, //
                "singleUtteranceMode", true));

        RecordingListener listener = new RecordingListener();
        // Provide 4 steps of audio (0.4s); singleUtteranceMode should stop after step 2 when eou=true
        fakeBinding.lastTargetLang = "unset";
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE * 4 / 10)) {
            service.recognize(listener, audioStream, Locale.GERMAN);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.getFirst(), instanceOf(RecognitionStartEvent.class));
        assertThat(listener.events.get(1), instanceOf(RecognitionStopEvent.class));
        assertThat(listener.events.get(2), instanceOf(SpeechRecognitionEvent.class));
        SpeechRecognitionEvent speechEvent = (SpeechRecognitionEvent) listener.events.get(2);
        assertThat(speechEvent.getTranscript(), is("Turn on the light."));
        assertThat(fakeBinding.streamFeedCount.get(), is(2));
        assertThat(fakeBinding.lastTargetLang, is(nullValue()));
    }

    @Test
    void offlineModeSegmentsWithVadAndBatchTranscribes() throws Exception {
        createGgufModelFile("offline-asr.gguf", null, "parakeet", null);
        createGgufModelFile("silero-vad.gguf", null, "silero_vad", null);
        fakeBinding.streamingSupported = false;
        fakeBinding.vadFeedJsonResponses.add(
                "{\"frame_sec\":0.032,\"first_frame\":0,\"events\":[{\"type\":\"start\",\"time\":0.0}],\"probabilities\":[]}");
        fakeBinding.vadFeedJsonResponses.add(
                "{\"frame_sec\":0.032,\"first_frame\":3,\"events\":[{\"type\":\"end\",\"time\":0.2}],\"probabilities\":[]}");
        fakeBinding.batchTranscript = "Kitchen light off";

        activate(Map.of( //
                "modelName", "offline-asr", //
                "vadModelName", "silero-vad", //
                "mode", "OFFLINE", //
                "decoder", "TRANSDUCER", //
                "stepSeconds", 0.1, //
                "singleUtteranceMode", true));

        RecordingListener listener = new RecordingListener();
        fakeBinding.lastTargetLang = "unset";
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE * 3 / 10)) {
            service.recognize(listener, audioStream, Locale.GERMAN);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.size(), is(3));
        SpeechRecognitionEvent speechEvent = (SpeechRecognitionEvent) listener.events.get(2);
        assertThat(speechEvent.getTranscript(), is("Kitchen light off"));
        assertThat(fakeBinding.batchTranscribeCalls.get(), is(1));
        assertThat(fakeBinding.lastDecoder, is(2));
        assertThat(fakeBinding.lastTargetLang, is(nullValue()));
    }

    @Test
    void offlineModeTranscribesSpeechDetectedWhenFlushingVadAtEndOfInput() throws Exception {
        createGgufModelFile("offline-asr.gguf", null, "parakeet", null);
        createGgufModelFile("silero-vad.gguf", null, "silero_vad", null);
        // The utterance only reaches minSpeechSeconds in the buffered partial frame scored by the final flush
        fakeBinding.vadFinalFeedJson = "{\"frame_sec\":0.032,\"first_frame\":0,\"events\":[{\"type\":\"start\",\"time\":0.0},{\"type\":\"end\",\"time\":0.2}],\"probabilities\":[]}";
        fakeBinding.batchTranscript = "Lights on";

        activate(Map.of( //
                "modelName", "offline-asr", //
                "vadModelName", "silero-vad", //
                "mode", "OFFLINE", //
                "stepSeconds", 0.1));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 5)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.get(2), instanceOf(SpeechRecognitionEvent.class));
        SpeechRecognitionEvent speechEvent = (SpeechRecognitionEvent) listener.events.get(2);
        assertThat(speechEvent.getTranscript(), is("Lights on"));
    }

    @Test
    void autoModeFallsBackToOfflineAndUsesBundledVadComponent() throws Exception {
        createGgufModelFile("bundle-model.gguf", null, "parakeet-bundle", null);
        fakeBinding.streamingSupported = false;
        fakeBinding.bundleComponentsJson = "[{\"name\":\"asr\",\"kind\":\"asr\",\"offset\":0,\"size\":100},{\"name\":\"vad\",\"kind\":\"vad\",\"offset\":100,\"size\":50}]";
        fakeBinding.vadFeedJsonResponses.add(
                "{\"frame_sec\":0.032,\"first_frame\":0,\"events\":[{\"type\":\"start\",\"time\":0.0},{\"type\":\"end\",\"time\":0.1}],\"probabilities\":[]}");
        fakeBinding.batchTranscript = "Set temperature to twenty";

        activate(Map.of( //
                "modelName", "bundle-model.gguf", //
                "mode", "AUTO", //
                "stepSeconds", 0.1));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.size(), is(3));
        SpeechRecognitionEvent speechEvent = (SpeechRecognitionEvent) listener.events.get(2);
        assertThat(speechEvent.getTranscript(), is("Set temperature to twenty"));
        assertThat(fakeBinding.bundleComponentLoadCount.get(), is(1));
    }

    @Test
    void preloadModelReusesLoadedModelAcrossRecognitions() throws Exception {
        createGgufModelFile("preloaded.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = true;
        fakeBinding.streamFinishJson = "{\"text\":\"Hello\",\"eou\":true,\"eob\":false,\"frame_sec\":0.1}";

        activate(Map.of( //
                "modelName", "preloaded.gguf", //
                "preloadModel", true, //
                "mode", "STREAMING", //
                "stepSeconds", 0.1));

        waitFor(() -> fakeBinding.modelInitCount.get() == 1);
        assertThat(fakeBinding.modelFreeCount.get(), is(0));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(fakeBinding.modelInitCount.get(), is(1));
        assertThat(fakeBinding.modelFreeCount.get(), is(0));

        service.deactivate();
        waitFor(() -> fakeBinding.modelFreeCount.get() == 1);
    }

    @Test
    void modifiedReplacesPreloadedModel() throws Exception {
        createGgufModelFile("first.gguf", null, "parakeet", null);
        createGgufModelFile("second.gguf", null, "parakeet", null);

        activate(Map.of( //
                "modelName", "first.gguf", //
                "preloadModel", true));
        waitFor(() -> fakeBinding.modelInitCount.get() == 1);

        modified(Map.of( //
                "modelName", "second.gguf", //
                "preloadModel", true));
        waitFor(() -> fakeBinding.modelFreeCount.get() == 1);
        waitFor(() -> fakeBinding.modelInitCount.get() == 2);
    }

    @Test
    void modifiedKeepsPreloadedModelWhenModelSettingsAreUnchanged() throws Exception {
        createGgufModelFile("preloaded.gguf", null, "parakeet", null);

        activate(Map.of( //
                "modelName", "preloaded.gguf", //
                "preloadModel", true));
        waitFor(() -> fakeBinding.modelInitCount.get() == 1);

        modified(Map.of( //
                "modelName", "preloaded.gguf", //
                "preloadModel", true, //
                "vadThreshold", 0.7));

        fakeBinding.streamFinishJson = "{\"text\":\"Hello\",\"eou\":true,\"eob\":false,\"frame_sec\":0.1}";
        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(fakeBinding.modelInitCount.get(), is(1));
        assertThat(fakeBinding.modelFreeCount.get(), is(0));
    }

    @Test
    void abortWhileLoadingModelSkipsTranscription() throws Exception {
        createGgufModelFile("slow-model.gguf", null, "parakeet", null);
        CountDownLatch slowLoadGate = new CountDownLatch(1);
        fakeBinding.slowLoadGate = slowLoadGate;

        activate(Map.of( //
                "modelName", "slow-model.gguf", //
                "mode", "STREAMING"));

        RecordingListener listener = new RecordingListener();
        STTServiceHandle handle = service.recognize(listener, createAudioStream(SAMPLE_RATE / 10), Locale.ENGLISH);
        assertTrue(fakeBinding.slowLoadStarted.await(5, TimeUnit.SECONDS));

        handle.abort();
        slowLoadGate.countDown();

        // The recognition task releases its models without starting a transcription
        waitFor(() -> fakeBinding.modelFreeCount.get() == 1);
        assertThat(fakeBinding.streamBeginCount.get(), is(0));
        assertThat(listener.events.size(), is(1));
    }

    @Test
    void noResultsMessageIsTranslatedToRecognitionLocale() throws Exception {
        createGgufModelFile("silence-model.gguf", null, "parakeet", null);
        when(i18nProvider.getText(bundle, MESSAGE_NO_RESULTS, "No speech recognized", Locale.GERMAN))
                .thenReturn("Keine Sprache erkannt");

        activate(Map.of( //
                "modelName", "silence-model.gguf", //
                "mode", "STREAMING", //
                "initSilenceSeconds", 0.2));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 2)) {
            service.recognize(listener, audioStream, Locale.GERMAN);
            assertTrue(listener.awaitTerminalEvent());
        }

        SpeechRecognitionErrorEvent errorEvent = (SpeechRecognitionErrorEvent) listener.events.get(2);
        assertEquals("Keine Sprache erkannt", errorEvent.getMessage());
    }

    @Test
    void errorMessageIsTranslatedToRecognitionLocale() throws Exception {
        createGgufModelFile("fail-streaming.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = false;
        when(i18nProvider.getText(bundle, MESSAGE_ERROR, "Speech recognition failed", Locale.GERMAN))
                .thenReturn("Spracherkennung fehlgeschlagen");

        activate(Map.of( //
                "modelName", "fail-streaming.gguf", //
                "mode", "STREAMING"));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.GERMAN);
            assertTrue(listener.awaitTerminalEvent());
        }

        SpeechRecognitionErrorEvent errorEvent = (SpeechRecognitionErrorEvent) listener.events.get(1);
        assertEquals("Spracherkennung fehlgeschlagen", errorEvent.getMessage());
    }

    @Test
    void unexpectedRuntimeExceptionEmitsSpeechRecognitionErrorEvent() throws Exception {
        createGgufModelFile("throwing.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = true;
        fakeBinding.streamFeedThrows = true;

        activate(Map.of( //
                "modelName", "throwing.gguf", //
                "mode", "STREAMING", //
                "stepSeconds", 0.1));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.getFirst(), instanceOf(RecognitionStartEvent.class));
        assertThat(listener.events.get(1), instanceOf(SpeechRecognitionErrorEvent.class));
    }

    @Test
    void streamingModeWithoutVadDoesNotTreatEmptyDeltasAfterSpeechAsSilence() throws Exception {
        createGgufModelFile("streaming-model.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = true;
        String empty = "{\"text\":\"\",\"eou\":false,\"eob\":false,\"frame_sec\":0.1}";
        fakeBinding.streamFeedJsonResponses
                .add("{\"text\":\" Turn on\",\"eou\":false,\"eob\":false,\"frame_sec\":0.1}");
        fakeBinding.streamFeedJsonResponses.add(empty);
        fakeBinding.streamFeedJsonResponses.add(empty);
        fakeBinding.streamFeedJsonResponses
                .add("{\"text\":\" the light\",\"eou\":false,\"eob\":false,\"frame_sec\":0.1}");

        activate(Map.of( //
                "modelName", "streaming-model.gguf", //
                "mode", "STREAMING", //
                "stepSeconds", 0.1, //
                "maxSilenceSeconds", 0.1));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 2)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        SpeechRecognitionEvent speechEvent = (SpeechRecognitionEvent) listener.events.get(2);
        assertThat(speechEvent.getTranscript(), is("Turn on the light"));
    }

    @Test
    void streamingModeStopsAtMaxSeconds() throws Exception {
        createGgufModelFile("streaming-model.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = true;
        fakeBinding.streamFinishJson = "{\"text\":\"Hello\",\"eou\":false,\"eob\":false,\"frame_sec\":0.1}";

        activate(Map.of( //
                "modelName", "streaming-model.gguf", //
                "mode", "STREAMING", //
                "stepSeconds", 0.3, //
                "maxSeconds", 1));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE * 2)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        // A full last step would process 1.2 seconds of audio
        assertThat(fakeBinding.streamFedSamples.get(), is(SAMPLE_RATE));
    }

    @Test
    void abortUnblocksPendingAudioRead() throws Exception {
        createGgufModelFile("streaming-model.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = true;

        activate(Map.of( //
                "modelName", "streaming-model.gguf", //
                "mode", "STREAMING"));

        RecordingListener listener = new RecordingListener();
        BlockingAudioStream audioStream = new BlockingAudioStream();
        STTServiceHandle handle = service.recognize(listener, audioStream, Locale.ENGLISH);
        assertTrue(audioStream.readStarted.await(5, TimeUnit.SECONDS));

        handle.abort();

        // The recognition task finishes and releases its models
        waitFor(() -> fakeBinding.modelFreeCount.get() == 1);
        assertThat(listener.events.size(), is(1));
    }

    @Test
    void initialSilenceTimeoutEmitsErrorEvent() throws Exception {
        createGgufModelFile("silence-model.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = true;

        activate(Map.of( //
                "modelName", "silence-model.gguf", //
                "mode", "STREAMING", //
                "stepSeconds", 0.1, //
                "initSilenceSeconds", 0.2));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 2)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.getFirst(), instanceOf(RecognitionStartEvent.class));
        assertThat(listener.events.get(1), instanceOf(RecognitionStopEvent.class));
        assertThat(listener.events.get(2), instanceOf(SpeechRecognitionErrorEvent.class));
    }

    @Test
    void getSupportedLocalesExtractsLanguagesFromModelGgufMetadata() throws IOException {
        createGgufModelFile("canary-multilingual.gguf", "nvidia/canary-1b", "canary", List.of("en", "de", "es", "fr"));

        activate(Map.of("modelName", "canary-multilingual.gguf"));
        assertEquals(Set.of(Locale.ENGLISH, Locale.GERMAN, Locale.forLanguageTag("es"), Locale.FRENCH),
                service.getSupportedLocales());
    }

    @ParameterizedTest
    @CsvSource({ "de-DE,de-DE", "de-AT,de", "de,de", "pt-BR,pt-BR", "pt-PT-POSIX,pt-PT", "th,th-TH" })
    void streamingModeForcesLanguageOfRecognitionLocale(String locale, String expectedLanguage) throws Exception {
        createGgufModelFile("multilingual.gguf", null, "parakeet",
                List.of("en-US", "en", "de-DE", "de", "pt-BR", "pt-PT", "th-TH"));
        fakeBinding.streamFinishJson = "{\"text\":\"Hallo\",\"eou\":true,\"eob\":false,\"frame_sec\":0.1}";

        activate(Map.of("modelName", "multilingual.gguf", "mode", "STREAMING"));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.forLanguageTag(locale));
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.getLast(), instanceOf(SpeechRecognitionEvent.class));
        assertThat(fakeBinding.lastTargetLang, is(expectedLanguage));
    }

    @Test
    void autoModeForcesLanguageOfRecognitionLocaleInOfflineFallback() throws Exception {
        createGgufModelFile("multilingual.gguf", null, "parakeet", List.of("en-US", "en", "de-DE", "de"));
        createGgufModelFile("silero-vad.gguf", null, "silero_vad", null);
        fakeBinding.streamingSupported = false;
        fakeBinding.vadFinalFeedJson = "{\"frame_sec\":0.032,\"first_frame\":0,\"events\":[{\"type\":\"start\",\"time\":0.0},{\"type\":\"end\",\"time\":0.1}],\"probabilities\":[]}";
        fakeBinding.batchTranscript = "Licht an";

        activate(Map.of("modelName", "multilingual.gguf", "vadModelName", "silero-vad.gguf"));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.GERMANY);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(fakeBinding.batchTranscribeCalls.get(), is(1));
        assertThat(fakeBinding.lastTargetLang, is("de-DE"));
    }

    @Test
    void localeNotSupportedByModelEmitsErrorEventWithoutLoadingModel() throws Exception {
        createGgufModelFile("multilingual.gguf", null, "parakeet", List.of("en", "de"));

        activate(Map.of("modelName", "multilingual.gguf"));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.FRENCH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.getLast(), instanceOf(SpeechRecognitionErrorEvent.class));
        assertThat(fakeBinding.modelInitCount.get(), is(0));
    }

    @Test
    void streamingModeFailureEmitsSpeechRecognitionErrorEvent() throws IOException, STTException, InterruptedException {
        createGgufModelFile("fail-streaming.gguf", null, "parakeet", null);
        fakeBinding.streamingSupported = false; // startTranscribeStream will fail

        activate(Map.of( //
                "modelName", "fail-streaming.gguf", //
                "mode", "STREAMING"));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.getFirst(), instanceOf(RecognitionStartEvent.class));
        assertThat(listener.events.get(1), instanceOf(SpeechRecognitionErrorEvent.class));
        SpeechRecognitionErrorEvent errorEvent = (SpeechRecognitionErrorEvent) listener.events.get(1);
        assertEquals("Speech recognition failed", errorEvent.getMessage());
    }

    @Test
    void offlineModeFailureEmitsSpeechRecognitionErrorEvent() throws IOException, STTException, InterruptedException {
        createGgufModelFile("offline-fail.gguf", null, "parakeet", null);
        createGgufModelFile("silero-vad.gguf", null, "silero_vad", null);
        fakeBinding.batchTranscribeReturnsNull = true; // transcribe fails
        fakeBinding.vadFeedJsonResponses.add(
                "{\"frame_sec\":0.032,\"first_frame\":0,\"events\":[{\"type\":\"start\",\"time\":0.0},{\"type\":\"end\",\"time\":0.1}],\"probabilities\":[]}");

        activate(Map.of( //
                "modelName", "offline-fail", //
                "vadModelName", "silero-vad", //
                "mode", "OFFLINE"));

        RecordingListener listener = new RecordingListener();
        try (AudioStream audioStream = createAudioStream(SAMPLE_RATE / 10)) {
            service.recognize(listener, audioStream, Locale.ENGLISH);
            assertTrue(listener.awaitTerminalEvent());
        }

        assertThat(listener.events.getFirst(), instanceOf(RecognitionStartEvent.class));
        assertThat(listener.events.get(1), instanceOf(SpeechRecognitionErrorEvent.class));
        SpeechRecognitionErrorEvent errorEvent = (SpeechRecognitionErrorEvent) listener.events.get(1);
        assertEquals("Speech recognition failed", errorEvent.getMessage());
    }

    @Test
    void activateDownloadsDefaultVadModel() throws Exception {
        provideDownload(DEFAULT_VAD_MODEL, "silero_vad");

        service.activate(Map.of());

        waitFor(() -> Files.exists(tempDir.resolve(DEFAULT_VAD_MODEL)));
    }

    @Test
    void modifiedDownloadsAndPreloadsSelectedModel() throws Exception {
        provideDownload("selected.gguf", "parakeet");
        activate(Map.of());

        modified(Map.of("modelName", "selected", "preloadModel", true));

        waitFor(() -> fakeBinding.modelInitCount.get() == 1);
        assertTrue(Files.exists(tempDir.resolve("selected.gguf")));
    }

    @Test
    void recognitionFailsWithoutWaitingForRunningDownload() throws Exception {
        provideDownload("large.gguf", "parakeet");
        server.stalledFile = "large.gguf";
        fakeBinding.streamFinishJson = "{\"text\":\"Hello\",\"eou\":true,\"eob\":false,\"frame_sec\":0.1}";
        activate(Map.of("modelName", "large.gguf", "mode", "STREAMING"));
        assertTrue(server.stalled.await(5, TimeUnit.SECONDS));

        SpeechRecognitionErrorEvent errorEvent = assertInstanceOf(SpeechRecognitionErrorEvent.class, recognize());
        assertEquals("The speech recognition model is not available yet", errorEvent.getMessage());

        server.resume.countDown();
        waitFor(() -> Files.exists(tempDir.resolve("large.gguf")));
        assertInstanceOf(SpeechRecognitionEvent.class, recognize());
        assertEquals(List.of("large.gguf"), server.requests);
    }

    @Test
    void recognitionRetriesFailedDownload() throws Exception {
        activate(Map.of("modelName", "late.gguf"));
        waitFor(() -> server.requests.size() == 1);
        provideDownload("late.gguf", "parakeet");

        // The failed download may still be finishing when the first recognition runs
        waitFor(() -> {
            try {
                recognize();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            return Files.exists(tempDir.resolve("late.gguf"));
        });
    }

    @Test
    void modifiedKeepsRunningDownloadOfSameModelAndUsesNewConfiguration() throws Exception {
        provideDownload("large.gguf", "parakeet");
        server.stalledFile = "large.gguf";
        activate(Map.of("modelName", "large.gguf"));
        assertTrue(server.stalled.await(5, TimeUnit.SECONDS));

        modified(Map.of("modelName", "large.gguf", "preloadModel", true));
        server.resume.countDown();

        waitFor(() -> fakeBinding.modelInitCount.get() == 1);
        assertEquals(List.of("large.gguf"), server.requests);
    }

    @Test
    void modifiedCancelsDownloadOfReplacedModel() throws Exception {
        provideDownload("large.gguf", "parakeet");
        provideDownload("other.gguf", "parakeet");
        server.stalledFile = "large.gguf";
        activate(Map.of("modelName", "large.gguf"));
        assertTrue(server.stalled.await(5, TimeUnit.SECONDS));

        modified(Map.of("modelName", "other.gguf"));

        waitFor(() -> Files.exists(tempDir.resolve("other.gguf")));
        assertFalse(Files.exists(tempDir.resolve("large.gguf")));
        assertFalse(Files.exists(tempDir.resolve("large.gguf.part")));
    }

    @Test
    void deactivateCancelsDownload() throws Exception {
        provideDownload("large.gguf", "parakeet");
        server.stalledFile = "large.gguf";
        activate(Map.of("modelName", "large.gguf"));
        assertTrue(server.stalled.await(5, TimeUnit.SECONDS));

        service.deactivate();

        waitFor(() -> !Files.exists(tempDir.resolve("large.gguf.part")));
        assertFalse(Files.exists(tempDir.resolve("large.gguf")));
    }

    /**
     * Audio stream whose reads block until the stream is closed, like a live microphone stream.
     */
    private static class BlockingAudioStream extends AudioStream {
        final CountDownLatch readStarted = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public AudioFormat getFormat() {
            return RAW_PCM_FORMAT;
        }

        @Override
        public int read() throws IOException {
            readStarted.countDown();
            try {
                if (!closed.await(10, TimeUnit.SECONDS)) {
                    throw new IOException("Timed out waiting for close");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            throw new IOException("Stream closed");
        }

        @Override
        public void close() {
            closed.countDown();
        }
    }

    private static class RecordingListener implements STTListener {
        final List<STTEvent> events = new CopyOnWriteArrayList<>();
        final CountDownLatch terminalLatch = new CountDownLatch(1);

        @Override
        public void sttEventReceived(STTEvent sttEvent) {
            events.add(sttEvent);
            if (sttEvent instanceof SpeechRecognitionEvent || sttEvent instanceof SpeechRecognitionErrorEvent) {
                terminalLatch.countDown();
            }
        }

        boolean awaitTerminalEvent() throws InterruptedException {
            return terminalLatch.await(5, TimeUnit.SECONDS);
        }
    }
}
