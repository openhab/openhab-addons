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
package org.openhab.binding.tapocontrol.internal.api.protocol.tpap;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.binding.tapocontrol.internal.constants.TapoErrorCode.ERR_BINDING_CREDENTIALS;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Unit tests for the TPAP probe-result parsing, passcode-type selection and owner check in {@link TtapProtocol}.
 *
 * @author Simmon Yau - Initial contribution
 */
class TtapProtocolTest {

    private static final String MAC = "aabbccddeeff";

    private static JsonObject json(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }

    @Test
    void fromAnnouncedWithoutTpapObjectUsesCompatibilityDefaults() {
        TtapProtocol.TtapParameters params = TtapProtocol.TtapParameters.fromAnnounced(null, MAC);
        assertEquals(0, params.tls());
        assertEquals(List.of(2), params.pake());
        assertFalse(params.dac());
        assertEquals(MAC, params.mac());
        assertNull(params.owner());
    }

    @Test
    void fromAnnouncedWithEmptyObject() {
        TtapProtocol.TtapParameters params = TtapProtocol.TtapParameters.fromAnnounced(json("{}"), MAC);
        assertEquals(0, params.tls());
        assertNull(params.pake());
        assertFalse(params.dac());
        assertEquals(MAC, params.mac());
    }

    @Test
    void fromAnnouncedParsesTls() {
        assertEquals(80, TtapProtocol.TtapParameters.fromAnnounced(json("{\"tls\":80}"), MAC).tls());
        // numeric strings are accepted, booleans and fractions are not
        assertEquals(80, TtapProtocol.TtapParameters.fromAnnounced(json("{\"tls\":\"80\"}"), MAC).tls());
        assertEquals(0, TtapProtocol.TtapParameters.fromAnnounced(json("{\"tls\":true}"), MAC).tls());
        assertEquals(0, TtapProtocol.TtapParameters.fromAnnounced(json("{\"tls\":1.5}"), MAC).tls());
    }

    @Test
    void fromAnnouncedParsesPakeList() {
        assertNull(TtapProtocol.TtapParameters.fromAnnounced(json("{}"), MAC).pake());
        assertEquals(List.of(), TtapProtocol.TtapParameters.fromAnnounced(json("{\"pake\":[]}"), MAC).pake());
        // invalid entries are dropped, an all-invalid list is treated as absent
        assertEquals(List.of(1, 2),
                TtapProtocol.TtapParameters.fromAnnounced(json("{\"pake\":[1,\"x\",2]}"), MAC).pake());
        assertNull(TtapProtocol.TtapParameters.fromAnnounced(json("{\"pake\":[\"x\"]}"), MAC).pake());
    }

    @Test
    void fromAnnouncedParsesDac() {
        assertTrue(TtapProtocol.TtapParameters.fromAnnounced(json("{\"dac\":1}"), MAC).dac());
        assertTrue(TtapProtocol.TtapParameters.fromAnnounced(json("{\"dac\":\"1\"}"), MAC).dac());
        assertFalse(TtapProtocol.TtapParameters.fromAnnounced(json("{\"dac\":0}"), MAC).dac());
    }

    @Test
    void selectPasscodeType() {
        assertNull(TtapProtocol.selectPasscodeType(null));
        assertEquals("default_userpw", TtapProtocol.selectPasscodeType(List.of(0)));
        assertEquals("userpw", TtapProtocol.selectPasscodeType(List.of(2)));
        assertEquals("userpw", TtapProtocol.selectPasscodeType(List.of(5)));
        assertEquals("shared_token", TtapProtocol.selectPasscodeType(List.of(3)));
        // unsupported or empty lists fall back to the MAC-derived default passcode
        assertEquals("default_userpw", TtapProtocol.selectPasscodeType(List.of(1, 4)));
        assertEquals("default_userpw", TtapProtocol.selectPasscodeType(List.of()));
    }

    @Test
    void checkOwnerAcceptsMatchingAccounts() throws Exception {
        assertDoesNotThrow(() -> TtapProtocol.checkOwner(null, "user1"));
        assertDoesNotThrow(() -> TtapProtocol.checkOwner("", "user1"));
        // no username configured - nothing to compare against
        assertDoesNotThrow(() -> TtapProtocol.checkOwner(Spake2p.md5Hex("other"), "  "));

        assertDoesNotThrow(() -> TtapProtocol.checkOwner(Spake2p.md5Hex("user1"), "user1"));
        // the username is stripped and case-insensitive, the owner hash comparison likewise
        assertDoesNotThrow(() -> TtapProtocol.checkOwner(Spake2p.md5Hex("user1"), " User1 "));
        assertDoesNotThrow(() -> TtapProtocol.checkOwner(Spake2p.md5Hex("user1").toUpperCase(), "user1"));
        // plain names also match their @tplink.id variants
        assertDoesNotThrow(() -> TtapProtocol.checkOwner(Spake2p.md5Hex("user1@tplink.id"), "user1"));
    }

    @Test
    void checkOwnerRejectsForeignAccount() {
        TapoErrorHandler error = assertThrows(TapoErrorHandler.class,
                () -> TtapProtocol.checkOwner(Spake2p.md5Hex("other-account"), "user1"));
        assertEquals(ERR_BINDING_CREDENTIALS, error.getError());
    }
}
