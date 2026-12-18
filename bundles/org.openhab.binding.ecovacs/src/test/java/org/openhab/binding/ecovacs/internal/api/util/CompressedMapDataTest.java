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
package org.openhab.binding.ecovacs.internal.api.util;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
class CompressedMapDataTest {

    @Test
    void decodesZstandard() throws DataParsingException {
        byte[] result = CompressedMapData.decode("KLUv/SAJSQAAaGVsbG8gbWFw");
        assertEquals("hello map", new String(result, StandardCharsets.UTF_8));
    }

    @Test
    void decodesLzmaWithShortHeader() throws DataParsingException {
        // as sent by the device: no end marker
        byte[] result = CompressedMapData.decode("XQAABAAFAAAAAEoAALkRj/vgAA==");
        assertArrayEquals(new byte[] { (byte) 0x94, 0x00, 0x27, 0x01, 0x40 }, result);
    }

    @Test
    void rejectsInvalidData() {
        assertThrows(DataParsingException.class, () -> CompressedMapData.decode("not base64!"));
        assertThrows(DataParsingException.class, () -> CompressedMapData.decode("AAAA"));
    }
}
