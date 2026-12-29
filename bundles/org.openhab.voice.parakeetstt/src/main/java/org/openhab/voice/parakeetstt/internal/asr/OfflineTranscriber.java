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
package org.openhab.voice.parakeetstt.internal.asr;

import static org.openhab.voice.parakeetstt.internal.ParakeetSTTConstants.SAMPLE_RATE;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.audio.AudioStream;
import org.openhab.core.voice.stt.STTException;
import org.openhab.voice.parakeetstt.internal.LoadedModels;
import org.openhab.voice.parakeetstt.internal.ParakeetSTTConfiguration;
import org.openhab.voice.parakeetstt.internal.util.AudioSampleReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.jvoiceproject.parakeet.ParakeetException;
import io.github.jvoiceproject.parakeet.ParakeetModel;
import io.github.jvoiceproject.parakeet.transcribe.TranscribeOptions;
import io.github.jvoiceproject.parakeet.vad.VadEvent;
import io.github.jvoiceproject.parakeet.vad.VadStream;
import io.github.jvoiceproject.parakeet.vad.VadStreamResult;

/**
 * The {@link OfflineTranscriber} segments an audio stream into utterances using VAD and transcribes each utterance
 * with the offline ASR model.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class OfflineTranscriber {
    private final Logger logger = LoggerFactory.getLogger(OfflineTranscriber.class);
    private final ParakeetSTTConfiguration config;
    private final LoadedModels models;
    private final AudioStream audioStream;
    private final @Nullable String language;
    private final AtomicBoolean aborted;

    /**
     * @param config configuration snapshot of the recognition
     * @param models loaded ASR and VAD models
     * @param audioStream incoming audio stream
     * @param language language tag to transcribe in, or null for the default of the model
     * @param aborted cancellation flag of the recognition
     */
    public OfflineTranscriber(ParakeetSTTConfiguration config, LoadedModels models, AudioStream audioStream,
            @Nullable String language, AtomicBoolean aborted) {
        this.config = config;
        this.models = models;
        this.audioStream = audioStream;
        this.language = language;
        this.aborted = aborted;
    }

    /**
     * Transcribes the audio stream using VAD-segmented offline transcription.
     *
     * @return transcribed text
     * @throws STTException if reading audio fails, the VAD model is missing or transcription fails
     */
    public String transcribe() throws STTException {
        ParakeetModel vadModel = models.vadModel();
        if (vadModel == null) {
            throw new STTException(
                    "Offline transcription mode requires a VAD model (configure vadModelName or use a bundle GGUF with a 'vad' component)");
        }
        StoppingLimits limits = StoppingLimits.from(config);
        TranscribeOptions transcribeOptions = config.transcribeOptions(language);
        StringBuilder transcript = new StringBuilder();

        try (VadStream vadStream = vadModel.startVadStream(SAMPLE_RATE, config.vadOptions())) {
            AudioSampleReader reader = new AudioSampleReader(audioStream, limits.stepSamples(), aborted);
            // audioBuffer accumulates all audio samples received during the session. While the VAD is fed
            // incrementally, the offline ASR model requires the entire utterance as a contiguous waveform for batch
            // transcription.
            short[] audioBuffer = new short[limits.maxSamples()];

            int totalSamples = 0;
            int utteranceStartSample = 0;
            int silenceSamples = 0;

            boolean speechActive = false;
            boolean anySpeechDetected = false;
            boolean stopListening = false;

            while (!aborted.get() && !stopListening) {
                int maxRead = Math.min(limits.stepSamples(), limits.maxSamples() - totalSamples);
                short[] chunk = reader.read(maxRead);
                int samplesRead = chunk.length;
                if (aborted.get()) {
                    break;
                }
                // End of input: flush the VAD so it scores buffered partial frames and closes an open speech region
                boolean lastChunk = samplesRead < maxRead || totalSamples + samplesRead >= limits.maxSamples();
                System.arraycopy(chunk, 0, audioBuffer, totalSamples, samplesRead);
                int previousTotalSamples = totalSamples;
                totalSamples += samplesRead;
                VadStreamResult vadResult = vadStream.feed(chunk, lastChunk);

                for (VadEvent event : vadResult.events()) {
                    if ("start".equals(event.type())) {
                        speechActive = true;
                        anySpeechDetected = true;
                        silenceSamples = 0;
                        int startSample = (int) Math.round(event.time() * SAMPLE_RATE);
                        utteranceStartSample = Math.max(utteranceStartSample,
                                Math.min(previousTotalSamples, startSample));
                        logger.debug("VAD speech start at {}s (sample {})", event.time(), utteranceStartSample);
                    } else if ("end".equals(event.type()) && speechActive) {
                        speechActive = false;
                        silenceSamples = 0;
                        int endSample = (int) Math.round(event.time() * SAMPLE_RATE);
                        int utteranceEndSample = Math.max(utteranceStartSample, Math.min(totalSamples, endSample));
                        logger.debug("VAD speech end at {}s (sample {})", event.time(), utteranceEndSample);
                        if (utteranceEndSample > utteranceStartSample) {
                            // Slice out the complete utterance from the cumulative buffer and run ASR transcription
                            short[] segment = Arrays.copyOfRange(audioBuffer, utteranceStartSample, utteranceEndSample);
                            String segmentText = models.asrModel().transcribe(segment, SAMPLE_RATE, transcribeOptions);
                            appendTranscript(transcript, segmentText);
                        }
                        utteranceStartSample = utteranceEndSample;
                        if (config.singleUtteranceMode) {
                            stopListening = true;
                            break;
                        }
                    }
                }

                if (!speechActive && !stopListening) {
                    silenceSamples += samplesRead;
                    int silenceLimit = anySpeechDetected ? limits.maxSilenceSamples() : limits.initSilenceSamples();
                    if (silenceSamples >= silenceLimit) {
                        logger.debug("Silence limit ({} samples) reached in offline mode", silenceLimit);
                        break;
                    }
                }

                if (lastChunk) {
                    break;
                }
            }
        } catch (IOException e) {
            throw new STTException("Failed to read audio stream: " + e.getMessage(), e);
        } catch (ParakeetException e) {
            throw new STTException("Offline speech recognition failed: " + e.getMessage(), e);
        }
        return transcript.toString();
    }

    /**
     * Appends a non-empty piece of independently transcribed text to the accumulator, separating with a space if
     * needed.
     *
     * @param builder the transcription accumulator
     * @param piece the text segment to append
     */
    private static void appendTranscript(StringBuilder builder, String piece) {
        String trimmed = piece.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        if (!builder.isEmpty()) {
            builder.append(' ');
        }
        builder.append(trimmed);
    }
}
