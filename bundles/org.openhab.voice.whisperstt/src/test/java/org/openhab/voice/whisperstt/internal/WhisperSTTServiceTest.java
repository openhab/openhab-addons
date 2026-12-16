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
package org.openhab.voice.whisperstt.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.core.audio.AudioFormat;
import org.openhab.core.audio.ByteArrayAudioStream;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.io.rest.LocaleService;
import org.openhab.core.voice.stt.STTEvent;
import org.openhab.core.voice.stt.SpeechRecognitionErrorEvent;
import org.openhab.core.voice.stt.SpeechRecognitionEvent;
import org.openhab.voice.whisperstt.internal.utils.VADTest;

/**
 * Tests for {@link WhisperSTTService}.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
public class WhisperSTTServiceTest {

    @Test
    public void transcribesIncompleteStepAtEndOfAudio() throws Exception {
        short[] speech = VADTest.speechSamples();
        // the clip does not end on a step boundary
        assertNotEquals(0, speech.length % 16000);

        assertEquals(speech.length, transcribedAudio(speech, Map.of("removeSilence", false, "minSeconds", 0f)).length);
    }

    @Test
    public void padsShortAudioToMinSeconds() throws Exception {
        short[] speech = Arrays.copyOf(VADTest.speechSamples(), 24000);

        assertEquals(32000, transcribedAudio(speech, Map.of("removeSilence", false, "minSeconds", 2f)).length);
    }

    @Test
    @SuppressWarnings("PMD.SetDefaultLocale") // The regression only shows under a default locale with non-ASCII digits
    public void sampleFileNameIsAsciiOnly() {
        Locale previous = Locale.getDefault(Locale.Category.FORMAT);
        try {
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("ar-EG"));
            String name = WhisperSTTService.sampleFileName(new Date(0), "Wann wird das nächste Mal der Müll abgeholt?");
            assertTrue(name.matches(
                    "\\d{4}-\\d{2}-\\d{2}\\.\\d{2}\\.\\d{2}\\.\\d{2}\\.\\d+\\(Wann_wird_das_nachste_Mal_der_Mull_abgeholt_\\)"),
                    name);
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous);
        }
    }

    @Test
    public void trimsLeadingSilenceWithoutCuttingFirstWords() throws Exception {
        short[] speech = VADTest.speechSamples();
        for (float stepSeconds : new float[] { 0.5f, 1f }) {
            int step = (int) (stepSeconds * 16000);
            // speech starts at every eighth of a step, up to 2.5 seconds in
            for (int lead = step; lead < 40000; lead += step / 8) {
                int start = firstWordsStart(speech,
                        transcribedAudio(withLeadingSilence(speech, lead), Map.of("stepSeconds", stepSeconds)));
                String context = "step " + stepSeconds + "s, speech at sample " + lead;
                assertNotEquals(-1, start, context);
                assertTrue(start < 16000 + step, context);
            }
        }
    }

    @Test
    public void keepsSpeechStartingAtEndOfInitialSilence() throws Exception {
        short[] speech = VADTest.speechSamples();
        // speech starts shortly before the 3 second initial silence ends, up to its final frame
        for (Map<String, Object> config : List.<Map<String, Object>> of(Map.of(),
                Map.of("stepSeconds", 0.1f, "minSeconds", 1f))) {
            for (int lead : new int[] { 44000, 46000, 47700, 47999 }) {
                int start = firstWordsStart(speech, transcribedAudio(withLeadingSilence(speech, lead), config));
                assertNotEquals(-1, start, config + ", speech at sample " + lead);
            }
        }
    }

    private static short[] withLeadingSilence(short[] speech, int samples) {
        short[] audio = new short[samples + speech.length + 32000];
        System.arraycopy(speech, 0, audio, samples, speech.length);
        return audio;
    }

    private static int firstWordsStart(short[] speech, short[] transcribed) {
        return Collections.indexOfSubList(asList(transcribed), asList(Arrays.copyOf(speech, 8000)));
    }

    private static List<Short> asList(short[] samples) {
        return IntStream.range(0, samples.length).mapToObj(i -> samples[i]).toList();
    }

    private static short[] transcribedAudio(short[] samples, Map<String, Object> config) throws Exception {
        CompletableFuture<short[]> transcribed = new CompletableFuture<>();
        WhisperSTTService service = new WhisperSTTService(mock(LocaleService.class), mock(HttpClientFactory.class)) {
            @Override
            @Nullable
            String transcribe(int audioSamplesOffset, short[] audioSamples, String language) {
                transcribed.complete(Arrays.copyOf(audioSamples, audioSamplesOffset));
                return "turn on the kitchen lights";
            }
        };
        Map<String, Object> serviceConfig = new HashMap<>(config);
        serviceConfig.put("mode", "API");
        service.modified(serviceConfig);

        ByteBuffer bytes = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        bytes.asShortBuffer().put(samples);
        AudioFormat format = new AudioFormat(AudioFormat.CONTAINER_NONE, AudioFormat.CODEC_PCM_SIGNED, false, 16, null,
                16000L, 1);
        CompletableFuture<STTEvent> result = new CompletableFuture<>();
        service.recognize(event -> {
            if (event instanceof SpeechRecognitionEvent || event instanceof SpeechRecognitionErrorEvent) {
                result.complete(event);
            }
        }, new ByteArrayAudioStream(bytes.array(), format), Locale.ENGLISH);

        assertInstanceOf(SpeechRecognitionEvent.class, result.get(30, TimeUnit.SECONDS));
        return transcribed.get();
    }
}
