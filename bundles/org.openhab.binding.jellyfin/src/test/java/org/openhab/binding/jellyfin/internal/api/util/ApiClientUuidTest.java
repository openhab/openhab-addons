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
package org.openhab.binding.jellyfin.internal.api.util;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.openhab.binding.jellyfin.internal.api.ApiClientWrapper;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import tools.jackson.databind.ObjectMapper;

/**
 * Test to verify that the custom ApiClient correctly uses the UUID deserializer
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Patrik Gfeller - Cover Jackson 3 mapper behavior
 */
@NonNullByDefault
public class ApiClientUuidTest {

    @Test
    public void testApiClientUsesCustomUuidDeserializer() throws Exception {
        // Create an ApiClient and get its ObjectMapper
        ApiClientWrapper client = new ApiClientWrapper();
        ObjectMapper mapper = client.getObjectMapper();

        // Test with a simple JSON containing a 32-character UUID
        String jsonWithJellyfinUuid = """
                {
                    "id": "05e66d53183c4be4986c18d7e12694be",
                    "name": "test"
                }
                """;

        // This should work without throwing an exception
        TestDto result = Objects.requireNonNull(mapper.readValue(jsonWithJellyfinUuid, TestDto.class));

        assertNotNull(result);
        assertNotNull(result.id);
        assertEquals("test", result.name);
        // Verify the UUID is correctly converted
        assertNotNull(result.id);
        assertEquals("05e66d53-183c-4be4-986c-18d7e12694be", Objects.requireNonNull(result.id).toString());
    }

    @Test
    public void testApiClientCreateDefaultObjectMapper() throws Exception {
        // Test the static method directly
        ObjectMapper mapper = ApiClientWrapper.createDefaultObjectMapper();

        String jsonWithJellyfinUuid = """
                {
                    "id": "cc89f0df805247a5aab1fe3d27b19183",
                    "name": "openhab"
                }
                """;

        TestDto result = Objects.requireNonNull(mapper.readValue(jsonWithJellyfinUuid, TestDto.class));

        assertNotNull(result);
        assertNotNull(result.id);
        assertEquals("openhab", result.name);
        assertEquals("cc89f0df-8052-47a5-aab1-fe3d27b19183", Objects.requireNonNull(result.id).toString());
    }

    @Test
    public void testApiClientPreservesNullUuidAndIgnoresUnknownProperties() throws Exception {
        ObjectMapper mapper = ApiClientWrapper.createDefaultObjectMapper();
        String json = """
                {
                    "id": null,
                    "name": "openhab",
                    "unknown": true
                }
                """;

        TestDto result = Objects.requireNonNull(mapper.readValue(json, TestDto.class));

        assertNull(result.id);
        assertEquals("openhab", result.name);
    }

    public static class TestDto {
        public @Nullable UUID id;
        public @Nullable String name;
    }
}
