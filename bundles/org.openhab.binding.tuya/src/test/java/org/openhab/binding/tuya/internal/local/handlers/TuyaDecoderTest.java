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
package org.openhab.binding.tuya.internal.local.handlers;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.Mockito.when;
import static org.openhab.binding.tuya.internal.local.TuyaDevice.*;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.tuya.internal.local.CommandType;
import org.openhab.binding.tuya.internal.local.MessageWrapper;
import org.openhab.binding.tuya.internal.local.ProtocolVersion;
import org.openhab.binding.tuya.internal.local.dto.RequestRefusal;
import org.openhab.binding.tuya.internal.util.CryptoUtil;
import org.openhab.core.util.HexUtils;

import com.google.gson.Gson;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.util.Attribute;

/**
 * The {@link TuyaDecoderTest} is a test class for the {@link TuyaDecoder} class
 *
 * @author Jan N. Klug - Initial contribution
 * @author Michael Weger - Tests for version markers in the raw payload
 */
@ExtendWith(MockitoExtension.class)
@NonNullByDefault
public class TuyaDecoderTest {

    private static final byte[] KEY = "5c8c3ccc1f0fbdbb".getBytes(StandardCharsets.UTF_8);

    private final Gson gson = new Gson();
    private @Mock @NonNullByDefault({}) ChannelHandlerContext ctxMock;
    private @Mock @NonNullByDefault({}) Channel channelMock;
    private @Mock @NonNullByDefault({}) Attribute<String> deviceIdAttrMock;
    private @Mock @NonNullByDefault({}) Attribute<ProtocolVersion> protocolAttrMock;
    private @Mock @NonNullByDefault({}) Attribute<byte[]> sessionKeyAttrMock;

    @Test
    public void decode34Test() throws Exception {
        when(ctxMock.channel()).thenReturn(channelMock);

        when(channelMock.hasAttr(DEVICE_ID_ATTR)).thenReturn(true);
        when(channelMock.attr(DEVICE_ID_ATTR)).thenReturn(deviceIdAttrMock);
        when(deviceIdAttrMock.get()).thenReturn("");

        when(channelMock.hasAttr(PROTOCOL_ATTR)).thenReturn(true);
        when(channelMock.attr(PROTOCOL_ATTR)).thenReturn(protocolAttrMock);
        when(protocolAttrMock.get()).thenReturn(ProtocolVersion.V3_4);

        when(channelMock.hasAttr(SESSION_KEY_ATTR)).thenReturn(true);
        when(channelMock.attr(SESSION_KEY_ATTR)).thenReturn(sessionKeyAttrMock);
        when(sessionKeyAttrMock.get()).thenReturn("5c8c3ccc1f0fbdbb".getBytes(StandardCharsets.UTF_8));

        byte[] packet = HexUtils.hexToBytes(
                "000055aa0000fc6c0000000400000068000000004b578f442ec0802f26ca6794389ce4ebf57f94561e9367569b0ff90afebe08765460b35678102c0a96b666a6f6a3aabf9328e42ea1f29fd0eca40999ab964927c340dba68f847cb840b473c19572f8de9e222de2d5b1793dc7d4888a8b4f11b00000aa55");
        byte[] expectedResult = HexUtils.hexToBytes(
                "3965333963353564643232333163336605ca4f27a567a763d0df1ed6c34fa5bb334a604d900cc86b8085eef6acd0193d");

        List<Object> out = new ArrayList<>();

        TuyaDecoder decoder = new TuyaDecoder(gson);
        decoder.decode(ctxMock, Unpooled.copiedBuffer(packet), out);

        assertThat(out, hasSize(1));
        MessageWrapper<?> result = (MessageWrapper<?>) out.get(0);
        assertThat(result.content, is(expectedResult));
    }

    @Test
    public void refusalIsPassedOn33() throws Exception {
        when(ctxMock.channel()).thenReturn(channelMock);
        when(channelMock.hasAttr(DEVICE_ID_ATTR)).thenReturn(true);
        when(channelMock.attr(DEVICE_ID_ATTR)).thenReturn(deviceIdAttrMock);
        when(deviceIdAttrMock.get()).thenReturn("");
        when(channelMock.hasAttr(PROTOCOL_ATTR)).thenReturn(true);
        when(channelMock.attr(PROTOCOL_ATTR)).thenReturn(protocolAttrMock);
        when(protocolAttrMock.get()).thenReturn(ProtocolVersion.V3_3);
        when(channelMock.hasAttr(SESSION_KEY_ATTR)).thenReturn(true);
        when(channelMock.attr(SESSION_KEY_ATTR)).thenReturn(sessionKeyAttrMock);
        when(sessionKeyAttrMock.get()).thenReturn(KEY);

        List<Object> out = new ArrayList<>();
        TuyaDecoder decoder = new TuyaDecoder(gson);
        decoder.decode(ctxMock, Unpooled.copiedBuffer(deviceFrame33(CommandType.DP_QUERY, "json obj data unvalid")),
                out);

        assertThat(out, hasSize(1));
        MessageWrapper<?> result = (MessageWrapper<?>) out.get(0);
        assertThat(result.commandType, is(CommandType.DP_QUERY));
        assertThat(result.content, is(new RequestRefusal("json obj data unvalid")));
    }

    @Test
    public void versionHeaderIsRemovedBeforeDecryptionFor33() throws Exception {
        mockChannel(ProtocolVersion.V3_3);
        String json = "{\"dps\":{\"1\":true}}";
        byte[] encrypted = Objects
                .requireNonNull(CryptoUtil.encryptAesEcb(json.getBytes(StandardCharsets.UTF_8), KEY, true));
        byte[] payload = new byte[15 + encrypted.length];
        System.arraycopy("3.3".getBytes(StandardCharsets.UTF_8), 0, payload, 0, 3);
        System.arraycopy(encrypted, 0, payload, 15, encrypted.length);

        assertThat(decodeSingle(deviceFrame33Raw(CommandType.CONTROL, payload)).content, is(json));
    }

    @Test
    public void ciphertextStartingWithVersionMarkerIsDecryptedFor34() throws Exception {
        mockChannel(ProtocolVersion.V3_4);
        // AES-ECB encrypts block by block: choose the first ciphertext block to start with "3.4" and derive the
        // plaintext block that produces it, followed by an ordinary message
        byte[] firstCipherBlock = Arrays.copyOf("3.4".getBytes(StandardCharsets.UTF_8), 16);
        byte[] firstPlainBlock = Objects.requireNonNull(CryptoUtil.decryptAesEcb(firstCipherBlock, KEY, false));
        String json = "{\"dps\":{\"1\":true}}";
        byte[] jsonBytes = json.getBytes(StandardCharsets.UTF_8);
        byte[] plain = new byte[16 + jsonBytes.length];
        System.arraycopy(firstPlainBlock, 0, plain, 0, 16);
        System.arraycopy(jsonBytes, 0, plain, 16, jsonBytes.length);
        byte[] encrypted = Objects.requireNonNull(CryptoUtil.encryptAesEcb(plain, KEY, true));
        assertArrayEquals(firstCipherBlock, Arrays.copyOf(encrypted, 16));

        MessageWrapper<?> result = decodeSingle(deviceFrame34(CommandType.CONTROL_NEW, encrypted));
        assertThat(((String) Objects.requireNonNull(result.content)).endsWith(json), is(true));
    }

    @Test
    public void nonceStartingWithVersionMarkerIsDecryptedFor35() throws Exception {
        mockChannel(ProtocolVersion.V3_5);
        String json = "{\"dps\":{\"1\":true}}";
        byte[] jsonBytes = json.getBytes(StandardCharsets.UTF_8);
        // the device puts a 4-byte return code in front of the encrypted message
        byte[] plain = new byte[4 + jsonBytes.length];
        System.arraycopy(jsonBytes, 0, plain, 4, jsonBytes.length);
        // the 12-byte GCM nonce is sent in clear text at the start of the payload
        byte[] nonce = Arrays.copyOf("3.5".getBytes(StandardCharsets.UTF_8), 12);

        assertThat(decodeSingle(deviceFrame35(CommandType.CONTROL_NEW, plain, nonce)).content, is(json));
    }

    private void mockChannel(ProtocolVersion protocol) {
        when(ctxMock.channel()).thenReturn(channelMock);
        when(channelMock.hasAttr(DEVICE_ID_ATTR)).thenReturn(true);
        when(channelMock.attr(DEVICE_ID_ATTR)).thenReturn(deviceIdAttrMock);
        when(deviceIdAttrMock.get()).thenReturn("");
        when(channelMock.hasAttr(PROTOCOL_ATTR)).thenReturn(true);
        when(channelMock.attr(PROTOCOL_ATTR)).thenReturn(protocolAttrMock);
        when(protocolAttrMock.get()).thenReturn(protocol);
        when(channelMock.hasAttr(SESSION_KEY_ATTR)).thenReturn(true);
        when(channelMock.attr(SESSION_KEY_ATTR)).thenReturn(sessionKeyAttrMock);
        when(sessionKeyAttrMock.get()).thenReturn(KEY);
    }

    private MessageWrapper<?> decodeSingle(byte[] frame) throws Exception {
        List<Object> out = new ArrayList<>();
        new TuyaDecoder(gson).decode(ctxMock, Unpooled.copiedBuffer(frame), out);
        assertThat(out, hasSize(1));
        return (MessageWrapper<?>) out.get(0);
    }

    private byte[] deviceFrame33Raw(CommandType commandType, byte[] payload) {
        ByteBuffer frame = ByteBuffer.allocate(16 + 4 + payload.length + 8);
        frame.putInt(0x000055AA).putInt(1).putInt(commandType.getCode()).putInt(4 + payload.length + 8);
        frame.putInt(0);
        frame.put(payload);
        frame.putInt(CryptoUtil.calculateChecksum(frame.array(), 0, frame.position()));
        frame.putInt(0x0000AA55);
        return frame.array();
    }

    private byte[] deviceFrame34(CommandType commandType, byte[] encrypted) {
        // prefix, sequence, command and length, the return code, the payload, then HMAC-SHA256 and suffix
        ByteBuffer frame = ByteBuffer.allocate(16 + 4 + encrypted.length + 32 + 4);
        frame.putInt(0x000055AA).putInt(1).putInt(commandType.getCode()).putInt(4 + encrypted.length + 32 + 4);
        frame.putInt(0);
        frame.put(encrypted);
        frame.put(Objects.requireNonNull(CryptoUtil.hmac(Arrays.copyOf(frame.array(), frame.position()), KEY)));
        frame.putInt(0x0000AA55);
        return frame.array();
    }

    private byte[] deviceFrame35(CommandType commandType, byte[] plain, byte[] nonce) {
        // prefix, 2 unknown bytes, sequence, command and length, then nonce, ciphertext and GCM tag, and suffix
        int length = 12 + plain.length + 16;
        ByteBuffer frame = ByteBuffer.allocate(18 + length + 4);
        frame.putInt(0x00006699).putShort((short) 0).putInt(1).putInt(commandType.getCode()).putInt(length);
        byte[] header = Arrays.copyOfRange(frame.array(), 4, 18);
        frame.put(Objects.requireNonNull(CryptoUtil.encryptAesGcm(plain, KEY, header, nonce)));
        frame.putInt(0x00009966);
        return frame.array();
    }

    private byte[] deviceFrame33(CommandType commandType, String text) {
        byte[] encrypted = Objects
                .requireNonNull(CryptoUtil.encryptAesEcb(text.getBytes(StandardCharsets.UTF_8), KEY, true));

        // prefix, sequence, command and length, then the return code a device puts in front of the payload, and
        // the checksum and suffix at the end
        ByteBuffer frame = ByteBuffer.allocate(16 + 4 + encrypted.length + 8);
        frame.putInt(0x000055AA).putInt(1).putInt(commandType.getCode()).putInt(4 + encrypted.length + 8);
        frame.putInt(0);
        frame.put(encrypted);
        frame.putInt(CryptoUtil.calculateChecksum(frame.array(), 0, frame.position()));
        frame.putInt(0x0000AA55);
        return frame.array();
    }
}
