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
package org.openhab.binding.net.internal.transport;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.net.internal.config.TcpFramingConfiguration;
import org.openhab.core.util.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stateful byte-stream frame decoder supporting RAW, DELIMITER, FIXED_LENGTH, and IDLE_TIMEOUT modes.
 * Each TCP connection gets its own {@link FrameDecoder} instance.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class FrameDecoder {

    private final Logger logger = LoggerFactory.getLogger(FrameDecoder.class);

    public enum FramingMode {
        RAW,
        DELIMITER,
        FIXED_LENGTH,
        IDLE_TIMEOUT
    }

    private final FramingMode mode;
    private final byte[] delimiter;
    private final int fixedLength;
    private final int idleTimeoutMs;
    private final int maxFrameSize;

    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

    public FrameDecoder(TcpFramingConfiguration config) {
        this.mode = parseMode(config.framing);
        this.delimiter = parseDelimiter(config.frameDelimiter);
        this.fixedLength = config.frameLength;
        this.idleTimeoutMs = config.frameIdleTimeout;
        this.maxFrameSize = config.maxFrameSize > 0 ? config.maxFrameSize : 65536;

        if (this.mode == FramingMode.DELIMITER && this.delimiter.length == 0) {
            throw new IllegalArgumentException("Frame delimiter must not be empty for DELIMITER framing mode");
        }
        if (this.mode == FramingMode.FIXED_LENGTH && this.fixedLength <= 0) {
            throw new IllegalArgumentException("Frame length must be > 0 for FIXED_LENGTH framing mode");
        }
        if (this.mode == FramingMode.IDLE_TIMEOUT && this.idleTimeoutMs <= 0) {
            throw new IllegalArgumentException("Frame idle timeout must be > 0 for IDLE_TIMEOUT framing mode");
        }
    }

    public FramingMode getMode() {
        return mode;
    }

    public int getIdleTimeoutMs() {
        return idleTimeoutMs;
    }

    /**
     * Feeds newly read bytes into the decoder and returns zero or more complete frames.
     */
    public List<byte[]> feed(byte[] chunk, int length) {
        if (length <= 0) {
            return List.of();
        }
        return switch (mode) {
            case RAW -> List.of(Arrays.copyOf(chunk, length));
            case DELIMITER -> feedDelimiter(chunk, length);
            case FIXED_LENGTH -> feedFixedLength(chunk, length);
            case IDLE_TIMEOUT -> feedIdleTimeout(chunk, length);
        };
    }

    /**
     * Flushes any buffered bytes (used on socket read timeout in IDLE_TIMEOUT mode or on EOF).
     */
    public List<byte[]> flush() {
        if (buffer.size() == 0) {
            return List.of();
        }
        byte[] frame = buffer.toByteArray();
        buffer.reset();
        return List.of(frame);
    }

    private List<byte[]> feedDelimiter(byte[] chunk, int length) {
        appendBounded(chunk, length);
        byte[] data = buffer.toByteArray();
        List<byte[]> frames = new ArrayList<>();

        int start = 0;
        int pos = indexOf(data, delimiter, start);
        while (pos >= 0) {
            frames.add(Arrays.copyOfRange(data, start, pos));
            start = pos + delimiter.length;
            pos = indexOf(data, delimiter, start);
        }

        if (start > 0) {
            buffer.reset();
            if (start < data.length) {
                buffer.write(data, start, data.length - start);
            }
        }
        return frames;
    }

    private List<byte[]> feedFixedLength(byte[] chunk, int length) {
        appendBounded(chunk, length);
        byte[] data = buffer.toByteArray();
        if (data.length < fixedLength) {
            return List.of();
        }

        List<byte[]> frames = new ArrayList<>();
        int offset = 0;
        while (data.length - offset >= fixedLength) {
            frames.add(Arrays.copyOfRange(data, offset, offset + fixedLength));
            offset += fixedLength;
        }
        buffer.reset();
        if (offset < data.length) {
            buffer.write(data, offset, data.length - offset);
        }
        return frames;
    }

    private List<byte[]> feedIdleTimeout(byte[] chunk, int length) {
        if (buffer.size() + length > maxFrameSize) {
            List<byte[]> frames = new ArrayList<>();
            if (buffer.size() > 0) {
                frames.add(buffer.toByteArray());
                buffer.reset();
            }
            buffer.write(chunk, 0, Math.min(length, maxFrameSize));
            return frames;
        }
        buffer.write(chunk, 0, length);
        return List.of();
    }

    private void appendBounded(byte[] chunk, int length) {
        if (buffer.size() + length > maxFrameSize) {
            logger.warn("TCP frame buffer exceeded maxFrameSize ({} bytes); discarding {} buffered bytes", maxFrameSize,
                    buffer.size());
            buffer.reset();
        }
        buffer.write(chunk, 0, Math.min(length, maxFrameSize));
    }

    private static FramingMode parseMode(String framing) {
        try {
            return FramingMode.valueOf(framing.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unsupported framing mode '" + framing + "'", e);
        }
    }

    static byte[] parseDelimiter(String delimiterSpec) {
        if (delimiterSpec.isEmpty()) {
            return new byte[0];
        }
        if (delimiterSpec.startsWith("0x") || delimiterSpec.startsWith("0X")) {
            return HexUtils.hexToBytes(delimiterSpec.substring(2));
        }
        String unescaped = delimiterSpec.replace("\\r", "\r").replace("\\n", "\n").replace("\\t", "\t").replace("\\0",
                "\0");
        return unescaped.getBytes(StandardCharsets.UTF_8);
    }

    private static int indexOf(byte[] data, byte[] pattern, int fromIndex) {
        int limit = data.length - pattern.length;
        outer: for (int i = fromIndex; i <= limit; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
