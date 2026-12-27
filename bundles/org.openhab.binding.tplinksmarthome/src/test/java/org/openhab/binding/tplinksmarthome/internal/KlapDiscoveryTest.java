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
package org.openhab.binding.tplinksmarthome.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.zip.CRC32;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.tplinksmarthome.internal.KlapDiscovery.Login;

/**
 * Tests for {@link KlapDiscovery}. The replies are shaped like those of an EP10 on firmware 1.1.2 and of an EP25
 * hardware
 * 2.6 on the SMART protocol, with made-up ids.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class KlapDiscoveryTest {

    static final String DEVICE_ID = "8006000000000000000000000000000000000001";
    static final String HASHED_DEVICE_ID = "A637D531B234A0D710C24AE500ACE081";

    static String reply(String deviceType, String encryptType) {
        return reply(deviceType, encryptType, "EP10(US)");
    }

    static String reply(String deviceType, String encryptType, String model) {
        return """
                {"result":{"device_id":"%s","owner":"00000000000000000000000000000000",
                "device_type":"%s","device_model":"%s","hw_ver":"1.0","ip":"192.168.1.20",
                "mac":"00-11-22-33-44-55","obd_src":"tplink","protocol_version":1,"factory_default":false,
                "mgt_encrypt_schm":{"is_support_https":false,"encrypt_type":"%s","new_klap":1,"ANS":true,
                "http_port":80,"lv":2}},"error_code":0}
                """.formatted(HASHED_DEVICE_ID.toLowerCase(), deviceType, model, encryptType);
    }

    static byte[] replyPacket(String json) {
        return KlapDiscovery.packet(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void testRequestHeaderHasLengthAndChecksum() throws Exception {
        byte[] request = KlapDiscovery.request();
        ByteBuffer header = ByteBuffer.wrap(request);

        assertArrayEquals(new byte[] { 0x02, 0x00, 0x00, 0x01 }, Arrays.copyOf(request, 4));
        assertEquals(request.length - 16, header.getShort(4));
        assertEquals((short) 0x1100, header.getShort(6));
        String payload = new String(request, 16, request.length - 16, StandardCharsets.UTF_8);
        assertTrue(payload.contains("\"rsa_key\":\"-----BEGIN PUBLIC KEY-----"), payload);

        byte[] seeded = request.clone();
        ByteBuffer.wrap(seeded).putInt(12, 0x5A6B7C8D);
        CRC32 crc = new CRC32();
        crc.update(seeded);
        assertEquals((int) crc.getValue(), header.getInt(12));
    }

    @Test
    public void testParsesKasaDeviceUsingKlap() {
        byte[] packet = replyPacket(reply("IOT.SMARTPLUGSWITCH", "KLAP"));

        assertEquals(Optional.of(new KlapDiscovery.Device("EP10(US)", HASHED_DEVICE_ID, "00-11-22-33-44-55", "1.0",
                false, Login.KLAP, 80, 2)), KlapDiscovery.parse(packet, packet.length));
    }

    @ParameterizedTest
    @EnumSource(Login.class)
    public void testParsesDeviceOnSmartProtocol(Login login) {
        byte[] packet = replyPacket(reply("SMART.KASAPLUG", login.name(), "EP25(US)"));

        assertEquals(Optional.of(
                new KlapDiscovery.Device("EP25(US)", HASHED_DEVICE_ID, "00-11-22-33-44-55", "1.0", true, login, 80, 2)),
                KlapDiscovery.parse(packet, packet.length));
    }

    @ParameterizedTest
    @ValueSource(strings = { "AES", "KLAP", "SOMETHING_NEW" })
    public void testTpapObjectSelectsTpapOnSmartProtocol(String encryptType) {
        byte[] packet = replyPacket(withTpapObject(reply("SMART.KASASWITCH", encryptType, "HS200(US)")));

        assertEquals(Optional.of(Login.TPAP),
                KlapDiscovery.parse(packet, packet.length).map(KlapDiscovery.Device::login));
    }

    @Test
    public void testTpapObjectDoesNotChangeKasaDeviceUsingKlap() {
        byte[] packet = replyPacket(withTpapObject(reply("IOT.SMARTPLUGSWITCH", "KLAP")));

        assertEquals(Optional.of(Login.KLAP),
                KlapDiscovery.parse(packet, packet.length).map(KlapDiscovery.Device::login));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"tls\":1", "\"tls\":true", "\"tls\":0,\"dac\":1", "\"tls\":0,\"dac\":true" })
    public void testTpapObjectAskingForTlsOrAttestationKeepsAnnouncedLogin(String members) {
        byte[] packet = replyPacket(withTpapObject(reply("SMART.KASASWITCH", "AES", "HS200(US)"), members));

        assertEquals(Optional.of(Login.AES),
                KlapDiscovery.parse(packet, packet.length).map(KlapDiscovery.Device::login));
    }

    @Test
    public void testLoginMembersLeaveOutDeviceAndOwnerIdentifiers() {
        byte[] packet = replyPacket(withTpapObject(reply("SMART.KASASWITCH", "AES", "HS200(US)")));

        String logged = KlapDiscovery.loginMembers(packet, packet.length);

        assertTrue(logged.contains("\"device_model\":\"HS200(US)\""), logged);
        assertTrue(logged.contains("\"encrypt_type\":\"AES\""), logged);
        assertTrue(logged.contains("\"tpap\""), logged);
        assertFalse(logged.contains("device_id"), logged);
        assertFalse(logged.contains("owner"), logged);
        assertFalse(logged.contains("mac"), logged);
        assertFalse(logged.contains("192.168.1.20"), logged);
    }

    @Test
    public void testLoginMembersOfMalformedReply() {
        byte[] packet = replyPacket("not json");

        assertEquals("no valid JSON", KlapDiscovery.loginMembers(packet, packet.length));
    }

    private static String withTpapObject(String reply) {
        return withTpapObject(reply, "\"tls\":0");
    }

    private static String withTpapObject(String reply, String members) {
        return reply.replace("\"mgt_encrypt_schm\"",
                "\"tpap\":{" + members + ",\"pake\":[2],\"port\":80},\"mgt_encrypt_schm\"");
    }

    @Test
    public void testIgnoresDeviceWithUnknownLogin() {
        byte[] packet = replyPacket(reply("SMART.KASAPLUG", "SOMETHING_NEW"));

        assertEquals(Optional.empty(), KlapDiscovery.parse(packet, packet.length));
    }

    @Test
    public void testIgnoresDeviceWithoutKlap() {
        byte[] packet = replyPacket(reply("IOT.SMARTPLUGSWITCH", "XOR"));

        assertEquals(Optional.empty(), KlapDiscovery.parse(packet, packet.length));
    }

    @Test
    public void testIgnoresMalformedReplies() {
        byte[] notJson = replyPacket("not json");
        byte[] noResult = replyPacket("{\"error_code\":-1}");

        assertEquals(Optional.empty(), KlapDiscovery.parse(notJson, notJson.length));
        assertEquals(Optional.empty(), KlapDiscovery.parse(noResult, noResult.length));
        assertEquals(Optional.empty(), KlapDiscovery.parse(new byte[8], 8));
    }

    @Test
    public void testHashesDeviceIdAsTheDiscoveryReplyDoes() {
        assertEquals(HASHED_DEVICE_ID, KlapDiscovery.hashDeviceId(DEVICE_ID));
    }
}
