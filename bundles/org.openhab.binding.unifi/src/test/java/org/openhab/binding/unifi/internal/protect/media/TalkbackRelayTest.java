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
package org.openhab.binding.unifi.internal.protect.media;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Tests that {@link TalkbackRelay} creates talkback sessions only when audio arrives and forwards the audio to the
 * session address.
 *
 * @author Mathias Schindler - Initial contribution
 */
@NonNullByDefault
@Timeout(30)
public class TalkbackRelayTest {

    private static final int RECEIVE_TIMEOUT_MS = 5_000;
    private static final int NOTHING_RECEIVED_TIMEOUT_MS = 500;

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final AtomicInteger sessions = new AtomicInteger();
    private final AtomicBoolean failSession = new AtomicBoolean();
    private final AtomicReference<@Nullable String> sessionUrlOverride = new AtomicReference<>();

    private @Nullable DatagramSocket camera;
    private @Nullable DatagramSocket sender;
    private @Nullable TalkbackRelay relay;

    @BeforeEach
    public void setUp() throws IOException {
        DatagramSocket camera = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        this.camera = camera;
        sender = new DatagramSocket();
        String sessionUrl = TalkbackRelay.rtpUri(InetAddress.getLoopbackAddress(), camera.getLocalPort()).toString();
        relay = new TalkbackRelay("test", () -> {
            sessions.incrementAndGet();
            if (failSession.get()) {
                throw new IOException("session refused");
            }
            String override = sessionUrlOverride.get();
            return override != null ? override : sessionUrl;
        }, now::get);
    }

    @AfterEach
    public void tearDown() {
        TalkbackRelay relay = this.relay;
        if (relay != null) {
            relay.close();
        }
        DatagramSocket camera = this.camera;
        if (camera != null) {
            camera.close();
        }
        DatagramSocket sender = this.sender;
        if (sender != null) {
            sender.close();
        }
    }

    @Test
    public void noSessionWithoutAudio() throws IOException {
        relayed(); // relay created, nothing sent
        assertEquals(0, sessions.get());
        assertTrue(getRelay().getLocalUri().toString().startsWith("rtp://"));
    }

    @Test
    public void rtpUriWithIpv4Address() throws IOException {
        URI uri = TalkbackRelay.rtpUri(InetAddress.getByName("127.0.0.1"), 5004);
        assertEquals("rtp://127.0.0.1:5004", uri.toString());
        assertEquals("127.0.0.1", uri.getHost());
        assertEquals(5004, uri.getPort());
    }

    @Test
    public void rtpUriWithIpv6LoopbackAddress() throws IOException {
        URI uri = TalkbackRelay.rtpUri(InetAddress.getByName("::1"), 5004);
        assertEquals("rtp://[0:0:0:0:0:0:0:1]:5004", uri.toString());
        assertEquals("[0:0:0:0:0:0:0:1]", uri.getHost());
        assertEquals(5004, uri.getPort());
    }

    @Test
    public void firstPacketStartsSessionAndIsForwarded() throws IOException {
        send("a");
        assertEquals("a", receive());
        assertEquals(1, sessions.get());
    }

    @Test
    public void continuousAudioUsesOneSession() throws IOException {
        for (int i = 0; i < 5; i++) {
            now.addAndGet(20);
            send("p" + i);
            assertEquals("p" + i, receive());
        }
        assertEquals(1, sessions.get());
    }

    @Test
    public void audioAfterPauseStartsNewSession() throws IOException {
        send("first");
        assertEquals("first", receive());
        now.addAndGet(TalkbackRelay.SESSION_RENEW_AFTER_IDLE_MS + 1);
        send("second");
        assertEquals("second", receive());
        assertEquals(2, sessions.get());
    }

    @Test
    public void failedSessionDropsAudioAndIsRetriedLater() throws IOException {
        failSession.set(true);
        send("lost");
        assertNull(relayed());
        assertEquals(1, sessions.get());

        // no new request right after a failure
        now.addAndGet(100);
        send("lost too");
        assertNull(relayed());
        assertEquals(1, sessions.get());

        failSession.set(false);
        now.addAndGet(TalkbackRelay.RETRY_AFTER_FAILURE_MS);
        send("ok");
        assertEquals("ok", receive());
        assertEquals(2, sessions.get());
    }

    @Test
    public void invalidSessionPortDropsAudioAndRelayKeepsRunning() throws IOException {
        // a port out of range makes InetSocketAddress throw IllegalArgumentException
        sessionUrlOverride.set("rtp://127.0.0.1:70000");
        send("lost");
        assertNull(relayed());
        assertEquals(1, sessions.get());

        sessionUrlOverride.set(null);
        now.addAndGet(TalkbackRelay.RETRY_AFTER_FAILURE_MS);
        send("ok");
        assertEquals("ok", receive());
        assertEquals(2, sessions.get());
    }

    private TalkbackRelay getRelay() {
        TalkbackRelay relay = this.relay;
        assertNotNull(relay);
        return relay;
    }

    private void send(String text) throws IOException {
        DatagramSocket sender = this.sender;
        assertNotNull(sender);
        URI local = getRelay().getLocalUri();
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        sender.send(new DatagramPacket(data, data.length, new InetSocketAddress(local.getHost(), local.getPort())));
    }

    private String receive() throws IOException {
        DatagramSocket camera = this.camera;
        assertNotNull(camera);
        camera.setSoTimeout(RECEIVE_TIMEOUT_MS);
        DatagramPacket packet = new DatagramPacket(new byte[2048], 2048);
        camera.receive(packet);
        return new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
    }

    private @Nullable String relayed() throws IOException {
        DatagramSocket camera = this.camera;
        assertNotNull(camera);
        camera.setSoTimeout(NOTHING_RECEIVED_TIMEOUT_MS);
        DatagramPacket packet = new DatagramPacket(new byte[2048], 2048);
        try {
            camera.receive(packet);
            return new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
        } catch (SocketTimeoutException e) {
            return null;
        }
    }
}
