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
package org.openhab.binding.smartthings.internal.ocf;

import java.io.IOException;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.cbor.CBORFactory;
import tools.jackson.dataformat.cbor.CBORReadFeature;

/**
 * Bounded CBOR representations with unambiguous map keys for the appliance's OIC 1.1 interface.
 *
 * @author Kai Kreuzer - Initial contribution
 */
@NonNullByDefault
final class Cbor {
    static final int MAX_BODY_SIZE = 65536;
    private static final ObjectMapper MAPPER = new ObjectMapper(CBORFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(CBORReadFeature.READ_SIMPLE_VALUE_AS_EMBEDDED_OBJECT).streamReadConstraints(StreamReadConstraints
                    .builder().maxNestingDepth(64).maxStringLength(MAX_BODY_SIZE).maxNumberLength(100).build())
            .build());
    private static final ObjectMapper JSON = new ObjectMapper();

    private Cbor() {
    }

    static JsonElement decode(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_BODY_SIZE) {
            throw new IOException("Invalid CBOR representation size");
        }
        try (JsonParser parser = MAPPER.createParser(bytes)) {
            JsonNode value = MAPPER.readTree(parser);
            if (value == null || parser.nextToken() != null) {
                throw new IOException("Expected one CBOR representation");
            }
            try {
                return com.google.gson.JsonParser.parseString(value.toString());
            } catch (JsonParseException e) {
                throw new IOException("Invalid CBOR representation");
            }
        } catch (JacksonException e) {
            throw new IOException("Invalid CBOR representation");
        }
    }

    static byte[] encode(JsonElement value) throws IOException {
        try {
            byte[] result = MAPPER.writeValueAsBytes(JSON.readTree(value.toString()));
            if (result.length > MAX_BODY_SIZE) {
                throw new IOException("CBOR representation is too large");
            }
            return result;
        } catch (JacksonException e) {
            throw new IOException("Cannot encode appliance CBOR representation");
        }
    }
}
