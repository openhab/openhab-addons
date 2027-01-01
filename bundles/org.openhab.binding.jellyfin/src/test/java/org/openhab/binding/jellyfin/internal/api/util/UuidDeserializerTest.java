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
import org.openhab.binding.jellyfin.internal.gen.current.model.UserDto;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * Unit tests for {@link UuidDeserializer}
 *
 * @author Patrik Gfeller - Initial contribution
 * @author Patrik Gfeller - Cover Jackson 3 deserialization
 */
public class UuidDeserializerTest {

    @Test
    public void testDeserializeJellyfinUuidFormat() throws Exception {
        SimpleModule uuidModule = new SimpleModule();
        uuidModule.addDeserializer(UUID.class, new UuidDeserializer());
        ObjectMapper mapper = JsonMapper.builder().addModule(uuidModule).build();

        // Test JSON from Jellyfin with 32-character UUID (without hyphens)
        String jellyfinUserJson = """
                {
                    "Name": "testuser",
                    "ServerId": "f7873c7a09f94f358321478d31cf3f97",
                    "Id": "05e66d53183c4be4986c18d7e12694be",
                    "HasPassword": true,
                    "HasConfiguredPassword": true,
                    "HasConfiguredEasyPassword": false,
                    "EnableAutoLogin": false,
                    "LastLoginDate": "2024-11-06T00:40:18.8487902Z",
                    "LastActivityDate": "2024-11-06T00:40:18.8487902Z",
                    "Configuration": {},
                    "Policy": {}
                }
                """;

        // This should now work without throwing an exception
        UserDto user = Objects.requireNonNull(mapper.readValue(jellyfinUserJson, UserDto.class));

        assertNotNull(user);
        assertEquals("testuser", user.getName());

        // Verify the UUID was properly parsed
        UUID expectedId = UUID.fromString("05e66d53-183c-4be4-986c-18d7e12694be");
        assertEquals(expectedId, user.getId());
    }

    @Test
    public void testDeserializeStandardUuidFormat() throws Exception {
        SimpleModule uuidModule = new SimpleModule();
        uuidModule.addDeserializer(UUID.class, new UuidDeserializer());
        ObjectMapper mapper = JsonMapper.builder().addModule(uuidModule).build();

        // Test JSON with standard 36-character UUID (with hyphens)
        String standardUserJson = """
                {
                    "Name": "testuser",
                    "ServerId": "f7873c7a-09f9-4f35-8321-478d31cf3f97",
                    "Id": "05e66d53-183c-4be4-986c-18d7e12694be",
                    "HasPassword": true,
                    "HasConfiguredPassword": true,
                    "HasConfiguredEasyPassword": false,
                    "EnableAutoLogin": false,
                    "LastLoginDate": "2024-11-06T00:40:18.8487902Z",
                    "LastActivityDate": "2024-11-06T00:40:18.8487902Z",
                    "Configuration": {},
                    "Policy": {}
                }
                """;

        // This should also work (standard format should still be supported)
        UserDto user = Objects.requireNonNull(mapper.readValue(standardUserJson, UserDto.class));

        assertNotNull(user);
        assertEquals("testuser", user.getName());

        // Verify the UUID was properly parsed
        UUID expectedId = UUID.fromString("05e66d53-183c-4be4-986c-18d7e12694be");
        assertEquals(expectedId, user.getId());
    }

    @Test
    public void testDeserializeMalformedUuid() {
        SimpleModule uuidModule = new SimpleModule();
        uuidModule.addDeserializer(UUID.class, new UuidDeserializer());
        ObjectMapper mapper = JsonMapper.builder().addModule(uuidModule).build();

        assertThrows(RuntimeException.class, () -> mapper.readValue("""
                {"Id": "not-a-valid-uuid"}
                """, UserDto.class));
    }
}
