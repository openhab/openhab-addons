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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.voice.parakeetstt.internal.ParakeetSTTConfiguration;

/**
 * Audio chunking and stopping limits of a recognition, in samples.
 *
 * <p>
 * These limits must be enforced by the add-on: VAD models only classify speech presence and do not impose stream
 * duration limits, nor does VAD apply when running in streaming mode without a VAD model.
 *
 * @param stepSamples number of samples read from the audio stream per step
 * @param maxSamples maximum number of samples processed in a recognition
 * @param initSilenceSamples maximum number of silent samples before speech has started
 * @param maxSilenceSamples number of silent samples after speech that mark the end of an utterance
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
record StoppingLimits(int stepSamples, int maxSamples, int initSilenceSamples, int maxSilenceSamples) {

    static StoppingLimits from(ParakeetSTTConfiguration config) {
        int stepSamples = Math.max(1, (int) Math.round(config.stepSeconds * SAMPLE_RATE));
        return new StoppingLimits(stepSamples, //
                Math.max(stepSamples, config.maxSeconds * SAMPLE_RATE), //
                Math.max(stepSamples, (int) Math.round(config.initSilenceSeconds * SAMPLE_RATE)), //
                Math.max(stepSamples, (int) Math.round(config.maxSilenceSeconds * SAMPLE_RATE)));
    }
}
