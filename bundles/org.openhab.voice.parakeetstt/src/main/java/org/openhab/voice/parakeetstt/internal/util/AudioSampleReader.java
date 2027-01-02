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
package org.openhab.voice.parakeetstt.internal.util;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.audio.AudioStream;

/**
 * Reads 16-bit little-endian PCM samples from an {@link AudioStream} in chunks of at most one step, reusing its
 * buffers across reads.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class AudioSampleReader {
    private final AudioStream audioStream;
    private final AtomicBoolean aborted;
    private final ByteBuffer captureBuffer;
    private final short[] stepSamples;

    /**
     * @param audioStream source audio stream, its format must be 16-bit little-endian PCM
     * @param stepSamples maximum number of samples read at once
     * @param aborted cancellation flag that stops reading
     */
    public AudioSampleReader(AudioStream audioStream, int stepSamples, AtomicBoolean aborted) {
        this.audioStream = audioStream;
        this.aborted = aborted;
        this.captureBuffer = ByteBuffer.allocate(stepSamples * Short.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        this.stepSamples = new short[stepSamples];
    }

    /**
     * Reads up to {@code maxSamples} samples, blocking until they are available, the stream ends or reading is
     * aborted.
     *
     * @param maxSamples maximum number of samples to read, at most the step size
     * @return the samples read, fewer than {@code maxSamples} only at the end of the stream or when aborted; a full
     *         step is returned in a buffer that is overwritten by the next read
     * @throws IOException if an I/O error occurs
     */
    public short[] read(int maxSamples) throws IOException {
        int bytesToRead = maxSamples * Short.BYTES;
        captureBuffer.clear();

        int offset = 0;
        byte[] bufferArray = captureBuffer.array();
        while (offset < bytesToRead && !aborted.get()) {
            int read = audioStream.read(bufferArray, offset, bytesToRead - offset);
            if (read == -1) {
                break;
            }
            offset += read;
        }
        int samplesRead = offset / Short.BYTES;
        if (samplesRead > 0) {
            captureBuffer.position(0);
            captureBuffer.limit(samplesRead * Short.BYTES);
            captureBuffer.asShortBuffer().get(stepSamples, 0, samplesRead);
        }
        return samplesRead == stepSamples.length ? stepSamples : Arrays.copyOf(stepSamples, samplesRead);
    }
}
