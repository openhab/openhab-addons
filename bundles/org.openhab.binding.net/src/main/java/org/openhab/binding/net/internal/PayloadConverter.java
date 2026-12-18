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

import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Base64;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.util.HexUtils;

/**
 * Converts raw incoming wire bytes into a {@link ReceivedFrame} (both {@code rawBytes} and {@code payload} string)
 * according to the configured encoding:
 * <ul>
 * <li>{@code BINARY} (alias {@code BIN}): raw binary wire bytes converted to an uppercase hex string.</li>
 * <li>{@code HEX} (alias {@code HEXASTRING}): ASCII hex text on the wire (whitespace/case tolerant), decoded into
 * binary {@code rawBytes} and normalized to an uppercase hex string.</li>
 * <li>{@code BASE64}: raw binary wire bytes encoded to a Base64 string.</li>
 * <li>Any valid JVM {@link Charset} (e.g. {@code UTF-8}, {@code US-ASCII}, {@code ISO-8859-1}).</li>
 * </ul>
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class PayloadConverter {

    private enum Mode {
        BINARY,
        HEX,
        BASE64,
        CHARSET
    }

    private final Mode mode;
    private final @Nullable Charset charset;

    public PayloadConverter(String encoding) {
        String normalized = encoding.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Encoding must not be blank");
        }
        switch (normalized) {
            case "BINARY":
            case "BIN":
                this.mode = Mode.BINARY;
                this.charset = null;
                break;
            case "HEX":
            case "HEXASTRING":
                this.mode = Mode.HEX;
                this.charset = null;
                break;
            case "BASE64":
                this.mode = Mode.BASE64;
                this.charset = null;
                break;
            case "UTF8":
                this.mode = Mode.CHARSET;
                this.charset = StandardCharsets.UTF_8;
                break;
            case "ASCII":
                this.mode = Mode.CHARSET;
                this.charset = StandardCharsets.US_ASCII;
                break;
            default:
                try {
                    this.charset = Charset.forName(encoding.trim());
                    this.mode = Mode.CHARSET;
                } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
                    throw new IllegalArgumentException("Unsupported encoding '" + encoding + "'", e);
                }
                break;
        }
    }

    /**
     * Converts raw wire bytes into a {@link ReceivedFrame}.
     *
     * @throws IllegalArgumentException if {@code HEX} mode receives invalid hexadecimal text
     */
    public ReceivedFrame toFrame(byte[] wireBytes, @Nullable String sourceAddress, @Nullable String sourceMetadata,
            String protocol) {
        if (mode == Mode.HEX) {
            String ascii = new String(wireBytes, StandardCharsets.US_ASCII).replaceAll("\\s+", "");
            byte[] decoded = HexUtils.hexToBytes(ascii);
            return new ReceivedFrame(decoded, HexUtils.bytesToHex(decoded), sourceAddress, sourceMetadata, protocol);
        }
        return new ReceivedFrame(wireBytes, convert(wireBytes), sourceAddress, sourceMetadata, protocol);
    }

    /**
     * Converts the given wire bytes to a string according to the configured encoding.
     *
     * @param bytes raw wire byte array
     * @return converted string
     */
    public String convert(byte[] bytes) {
        return switch (mode) {
            case BINARY -> HexUtils.bytesToHex(bytes);
            case HEX -> {
                String ascii = new String(bytes, StandardCharsets.US_ASCII).replaceAll("\\s+", "");
                yield HexUtils.bytesToHex(HexUtils.hexToBytes(ascii));
            }
            case BASE64 -> Base64.getEncoder().encodeToString(bytes);
            case CHARSET -> {
                Charset cs = this.charset;
                yield cs != null ? new String(bytes, cs) : "";
            }
        };
    }
}
