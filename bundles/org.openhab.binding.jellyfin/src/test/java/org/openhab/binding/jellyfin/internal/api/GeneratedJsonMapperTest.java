/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.jellyfin.internal.api;

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.jellyfin.internal.gen.JSON;
import org.openhab.binding.jellyfin.internal.gen.current.model.PlayerStateInfo;

import tools.jackson.core.JacksonException;

/**
 * Tests generated JSON mapper compatibility.
 *
 * @author Patrik Gfeller - Initial contribution
 */
@NonNullByDefault
class GeneratedJsonMapperTest {

    @Test
    void acceptsNativeNumbersAndBooleans() {
        PlayerStateInfo state = new JSON().getMapper()
                .readValue("{\"VolumeLevel\":20,\"IsPaused\":true}", PlayerStateInfo.class);

        assertEquals(20, state.getVolumeLevel());
        assertEquals(Boolean.TRUE, state.getIsPaused());
    }

    @Test
    void rejectsNumbersAndBooleansEncodedAsStrings() {
        var mapper = new JSON().getMapper();

        assertThrows(JacksonException.class,
                () -> mapper.readValue("{\"VolumeLevel\":\"20\"}", PlayerStateInfo.class));
        assertThrows(JacksonException.class,
                () -> mapper.readValue("{\"IsPaused\":\"true\"}", PlayerStateInfo.class));
    }
}
