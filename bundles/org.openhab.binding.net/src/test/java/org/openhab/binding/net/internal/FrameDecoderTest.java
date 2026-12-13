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
package org.openhab.binding.net.internal;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.net.internal.config.TcpFramingConfiguration;
import org.openhab.binding.net.internal.transport.FrameDecoder;

/**
 * Unit tests for {@link FrameDecoder}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class FrameDecoderTest {

    @Test
    void rawModeEmitsEachChunkDirectly() {
        TcpFramingConfiguration cfg = new TcpFramingConfiguration();
        cfg.framing = "RAW";
        FrameDecoder decoder = new FrameDecoder(cfg);

        byte[] input = new byte[] { 1, 2, 3, 4 };
        List<byte[]> frames = decoder.feed(input, 3);
        assertThat(frames, hasSize(1));
        assertArrayEquals(new byte[] { 1, 2, 3 }, frames.get(0));
    }

    @Test
    void delimiterModeHandlesSplitAndMultipleFrames() {
        TcpFramingConfiguration cfg = new TcpFramingConfiguration();
        cfg.framing = "DELIMITER";
        cfg.frameDelimiter = "\\r\\n";
        FrameDecoder decoder = new FrameDecoder(cfg);

        byte[] part1 = "hel".getBytes(StandardCharsets.UTF_8);
        assertThat(decoder.feed(part1, part1.length), is(empty()));

        byte[] part2 = "lo\r\nworld\r\nrem".getBytes(StandardCharsets.UTF_8);
        List<byte[]> frames = decoder.feed(part2, part2.length);
        assertThat(frames, hasSize(2));
        assertThat(new String(frames.get(0), StandardCharsets.UTF_8), is("hello"));
        assertThat(new String(frames.get(1), StandardCharsets.UTF_8), is("world"));

        List<byte[]> flushed = decoder.flush();
        assertThat(flushed, hasSize(1));
        assertThat(new String(flushed.get(0), StandardCharsets.UTF_8), is("rem"));
    }

    @Test
    void delimiterModeSupportsHexDelimiter() {
        TcpFramingConfiguration cfg = new TcpFramingConfiguration();
        cfg.framing = "DELIMITER";
        cfg.frameDelimiter = "0x0D0A";
        FrameDecoder decoder = new FrameDecoder(cfg);

        byte[] data = new byte[] { 0x01, 0x02, 0x0D, 0x0A, 0x03, 0x0D, 0x0A };
        List<byte[]> frames = decoder.feed(data, data.length);
        assertThat(frames, hasSize(2));
        assertArrayEquals(new byte[] { 0x01, 0x02 }, frames.get(0));
        assertArrayEquals(new byte[] { 0x03 }, frames.get(1));
    }

    @Test
    void fixedLengthModeAccumulatesAndSplitsFrames() {
        TcpFramingConfiguration cfg = new TcpFramingConfiguration();
        cfg.framing = "FIXED_LENGTH";
        cfg.frameLength = 3;
        FrameDecoder decoder = new FrameDecoder(cfg);

        assertThat(decoder.feed(new byte[] { 1, 2 }, 2), is(empty()));
        List<byte[]> frames = decoder.feed(new byte[] { 3, 4, 5, 6, 7 }, 5);
        assertThat(frames, hasSize(2));
        assertArrayEquals(new byte[] { 1, 2, 3 }, frames.get(0));
        assertArrayEquals(new byte[] { 4, 5, 6 }, frames.get(1));

        List<byte[]> remaining = decoder.feed(new byte[] { 8, 9 }, 2);
        assertThat(remaining, hasSize(1));
        assertArrayEquals(new byte[] { 7, 8, 9 }, remaining.get(0));
    }

    @Test
    void idleTimeoutModeBuffersUntilFlush() {
        TcpFramingConfiguration cfg = new TcpFramingConfiguration();
        cfg.framing = "IDLE_TIMEOUT";
        cfg.frameIdleTimeout = 50;
        FrameDecoder decoder = new FrameDecoder(cfg);

        assertThat(decoder.feed(new byte[] { 10, 20 }, 2), is(empty()));
        assertThat(decoder.feed(new byte[] { 30 }, 1), is(empty()));
        List<byte[]> flushed = decoder.flush();
        assertThat(flushed, hasSize(1));
        assertArrayEquals(new byte[] { 10, 20, 30 }, flushed.get(0));
        assertThat(decoder.flush(), is(empty()));
    }

    @Test
    void rejectsInvalidFramingConfig() {
        TcpFramingConfiguration cfg = new TcpFramingConfiguration();
        cfg.framing = "UNKNOWN";
        assertThrows(IllegalArgumentException.class, () -> new FrameDecoder(cfg));
    }
}
