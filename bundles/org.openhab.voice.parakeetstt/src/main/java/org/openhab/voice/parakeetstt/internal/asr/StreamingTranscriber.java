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
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.audio.AudioStream;
import org.openhab.core.voice.stt.STTException;
import org.openhab.voice.parakeetstt.internal.LoadedModels;
import org.openhab.voice.parakeetstt.internal.ParakeetSTTConfiguration;
import org.openhab.voice.parakeetstt.internal.util.AudioSampleReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.github.jvoiceproject.parakeet.ParakeetModel;
import io.github.jvoiceproject.parakeet.transcribe.TranscribeStream;
import io.github.jvoiceproject.parakeet.transcribe.TranscribeStreamResult;
import io.github.jvoiceproject.parakeet.vad.VadEvent;
import io.github.jvoiceproject.parakeet.vad.VadStream;
import io.github.jvoiceproject.parakeet.vad.VadStreamResult;

/**
 * The {@link StreamingTranscriber} transcribes an audio stream in real-time using a streaming ASR session, stopping
 * on End-of-Utterance, VAD end-of-speech, silence or duration limits.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class StreamingTranscriber {
    private final Logger logger = LoggerFactory.getLogger(StreamingTranscriber.class);
    private final ParakeetSTTConfiguration config;
    private final LoadedModels models;
    private final AudioStream audioStream;
    private final AtomicBoolean aborted;

    /**
     * @param config configuration snapshot of the recognition
     * @param models loaded ASR and optional VAD models
     * @param audioStream incoming audio stream
     * @param aborted cancellation flag of the recognition
     */
    public StreamingTranscriber(ParakeetSTTConfiguration config, LoadedModels models, AudioStream audioStream,
            AtomicBoolean aborted) {
        this.config = config;
        this.models = models;
        this.audioStream = audioStream;
        this.aborted = aborted;
    }

    /**
     * Consumes audio chunks in steps and feeds them into the transcription stream and the optional VAD stream.
     *
     * @param transcribeStream active streaming transcription session
     * @return transcribed text
     * @throws STTException if reading audio fails
     */
    public String transcribe(TranscribeStream transcribeStream) throws STTException {
        StoppingLimits limits = StoppingLimits.from(config);
        StringBuilder transcript = new StringBuilder();
        ParakeetModel vadModel = models.vadModel();

        // Models with integrated VAD components are loaded into models.vadModel() during initialization;
        // models with native End-Of-Utterance (EOU) prediction are handled via streamResult.eou().
        try (VadStream vadStream = vadModel != null ? vadModel.startVadStream(SAMPLE_RATE, config.vadOptions())
                : null) {
            AudioSampleReader reader = new AudioSampleReader(audioStream, limits.stepSamples(), aborted);
            int totalSamples = 0;
            int silenceSamples = 0;

            boolean speechDetected = false;
            boolean vadSpeechActive = false;

            while (!aborted.get() && totalSamples < limits.maxSamples()) {
                int maxRead = Math.min(limits.stepSamples(), limits.maxSamples() - totalSamples);
                short[] chunk = reader.read(maxRead);
                int samplesRead = chunk.length;
                if (samplesRead == 0 || aborted.get()) {
                    break;
                }
                totalSamples += samplesRead;
                boolean stepHadActivity = false;
                boolean vadEndedUtterance = false;

                if (vadStream != null) {
                    VadStreamResult vadResult = vadStream.feed(chunk, false);
                    for (VadEvent event : vadResult.events()) {
                        if ("start".equals(event.type())) {
                            speechDetected = true;
                            vadSpeechActive = true;
                            stepHadActivity = true;
                        } else if ("end".equals(event.type())) {
                            vadSpeechActive = false;
                            vadEndedUtterance = config.singleUtteranceMode;
                        }
                    }
                    stepHadActivity |= vadSpeechActive;
                }

                // In streaming mode, chunks must be fed continuously to maintain acoustic streaming context and avoid
                // clipping speech before VAD detects start; VAD utterance boundaries are checked afterward.
                TranscribeStreamResult streamResult = transcribeStream.feed(chunk);
                if (!streamResult.text().isEmpty()) {
                    // Streaming results are raw slices of the running transcript, which may split words
                    transcript.append(streamResult.text());
                    speechDetected = true;
                    stepHadActivity = true;
                }

                if (streamResult.eou()) {
                    speechDetected = true;
                    if (config.singleUtteranceMode) {
                        logger.debug("Streaming EOU detected, stopping single-utterance recognition");
                        break;
                    }
                }

                if (vadEndedUtterance) {
                    logger.debug("VAD end-of-speech detected in streaming mode, stopping single-utterance recognition");
                    break;
                }

                if (stepHadActivity) {
                    silenceSamples = 0;
                } else {
                    silenceSamples += samplesRead;
                    // Without VAD, a step without new text does not imply silence, as the ASR model buffers audio into
                    // encoder chunks: after speech has been detected, rely on EOU and the max duration instead.
                    if (vadStream != null || !speechDetected) {
                        int silenceLimit = speechDetected ? limits.maxSilenceSamples() : limits.initSilenceSamples();
                        if (silenceSamples >= silenceLimit) {
                            logger.debug("Silence limit ({} samples) reached in streaming mode", silenceLimit);
                            break;
                        }
                    }
                }

                if (samplesRead < maxRead) {
                    break;
                }
            }

            if (!aborted.get()) {
                TranscribeStreamResult finalResult = transcribeStream.finish();
                transcript.append(finalResult.text());
            }
        } catch (IOException e) {
            throw new STTException("Failed to read audio stream: " + e.getMessage(), e);
        }
        return transcript.toString();
    }
}
