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
package org.openhab.binding.homeassistant.internal;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.mqtt.generic.ChannelState.PayloadCodec;

/**
 * Applies Home Assistant's MQTT encoding to text channels.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
public final class HomeAssistantPayloadCodec implements PayloadCodec {
    private final HomeAssistantPythonBridge python;
    private final String encoding;
    private final @Nullable Charset charset;

    public HomeAssistantPayloadCodec(HomeAssistantPythonBridge python, String encoding) {
        this.python = python;
        this.encoding = encoding;
        // Only use Java codecs with matching Python semantics. For example, plain UTF-16 handles byte order
        // differently.
        charset = switch (encoding.toLowerCase(Locale.ROOT).replace('_', '-')) {
            case "utf-8", "utf8" -> StandardCharsets.UTF_8;
            case "ascii", "us-ascii" -> StandardCharsets.US_ASCII;
            case "", "latin", "latin-1", "latin1", "l1", "iso-8859-1", "iso8859-1", "cp819" ->
                StandardCharsets.ISO_8859_1;
            case "cp1252", "windows-1252" ->
                Charset.isSupported("windows-1252") ? Charset.forName("windows-1252") : null;
            case "utf-16le", "utf-16-le" -> StandardCharsets.UTF_16LE;
            case "utf-16be", "utf-16-be" -> StandardCharsets.UTF_16BE;
            default -> null;
        };
    }

    boolean isRaw() {
        return encoding.isEmpty();
    }

    @Override
    public @Nullable String decode(byte[] payload) {
        Charset charset = this.charset;
        if (charset != null) {
            try {
                return charset.newDecoder().decode(ByteBuffer.wrap(payload)).toString();
            } catch (CharacterCodingException e) {
                return null;
            }
        }
        // ISO-8859-1 carries the bytes through the Java/Python boundary without changing them.
        return python.decodePayload(new String(payload, StandardCharsets.ISO_8859_1), encoding);
    }

    @Override
    public byte @Nullable [] encode(String payload) {
        if (isRaw()) {
            return null;
        }
        Charset charset = this.charset;
        if (charset != null) {
            try {
                ByteBuffer encoded = charset.newEncoder().encode(CharBuffer.wrap(payload));
                byte[] bytes = new byte[encoded.remaining()];
                encoded.get(bytes);
                return bytes;
            } catch (CharacterCodingException e) {
                return null;
            }
        }
        String bytes = python.encodePayload(payload, encoding);
        return bytes == null ? null : bytes.getBytes(StandardCharsets.ISO_8859_1);
    }
}
