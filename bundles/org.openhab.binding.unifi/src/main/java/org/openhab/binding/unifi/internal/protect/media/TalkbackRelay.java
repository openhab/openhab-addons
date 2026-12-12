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

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Local UDP relay for the talkback (backchannel) audio of a camera.
 * <p>
 * go2rtc's ffmpeg backchannel sends its RTP packets to this relay on the loopback interface instead of directly
 * to the camera. ffmpeg only emits packets while a client actually sends microphone audio, so the relay creates the
 * talkback session through the Integration API on the first packet (and again after a pause), then forwards the
 * packets to the address returned by Protect.
 * <p>
 * An active talkback session switches the camera's talkback receiver to the session's codec: talkback from the
 * UniFi Protect apps is not audible until the camera releases the session (after about 40 minutes), and the
 * Integration API offers no way to end it. Creating sessions on demand keeps the Protect apps working while nobody
 * talks through openHAB and renews sessions the camera has released in the meantime.
 *
 * @author Mathias Schindler - Initial contribution
 */
@NonNullByDefault
public class TalkbackRelay {

    /**
     * Creates a talkback session and returns its RTP URL, for example {@code rtp://192.168.1.10:7004}.
     */
    @FunctionalInterface
    public interface SessionStarter {
        String startSession() throws IOException;
    }

    /** A pause in the audio longer than this starts a new session with the next packet. */
    static final long SESSION_RENEW_AFTER_IDLE_MS = 10_000;
    /** A failed session request is not retried earlier than this. */
    static final long RETRY_AFTER_FAILURE_MS = 5_000;

    private final Logger logger = LoggerFactory.getLogger(TalkbackRelay.class);
    private final String name;
    private final SessionStarter starter;
    private final LongSupplier clock;
    private final DatagramSocket socket;
    // a socket bound to the loopback address cannot reach the camera, so packets are sent from a separate one
    private final DatagramSocket out;
    private final Thread thread;

    // only accessed by the receiving thread
    private @Nullable InetSocketAddress target;
    private long lastPacket;
    private long lastFailure;
    private boolean failed;

    public TalkbackRelay(String name, SessionStarter starter) throws SocketException {
        this(name, starter, System::currentTimeMillis);
    }

    TalkbackRelay(String name, SessionStarter starter, LongSupplier clock) throws SocketException {
        this.name = name;
        this.starter = starter;
        this.clock = clock;
        this.socket = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        try {
            this.out = new DatagramSocket();
        } catch (SocketException e) {
            socket.close();
            throw e;
        }
        // dedicated thread: receiving blocks, which must not happen on a shared scheduler thread
        this.thread = new Thread(this::receiveLoop, "OH-binding-unifiprotect-talkback-" + name);
        this.thread.setDaemon(true);
        this.thread.start();
    }

    /**
     * @return the local RTP URL that the ffmpeg backchannel should send to
     */
    public URI getLocalUri() {
        return rtpUri(InetAddress.getLoopbackAddress(), socket.getLocalPort());
    }

    static URI rtpUri(InetAddress address, int port) {
        String host = address.getHostAddress();
        // IPv6 literals must be enclosed in brackets, otherwise host and port cannot be told apart
        String authorityHost = address instanceof Inet6Address ? "[" + host + "]" : host;
        return URI.create("rtp://" + authorityHost + ":" + port);
    }

    public void close() {
        socket.close();
        out.close();
        thread.interrupt();
    }

    private void receiveLoop() {
        byte[] buf = new byte[2048];
        DatagramPacket packet = new DatagramPacket(buf, buf.length);
        while (!socket.isClosed()) {
            try {
                packet.setLength(buf.length);
                socket.receive(packet);
                InetSocketAddress dest = destinationFor(clock.getAsLong());
                if (dest != null) {
                    out.send(new DatagramPacket(buf, packet.getLength(), dest));
                }
            } catch (IOException | IllegalArgumentException e) {
                if (!socket.isClosed()) {
                    logger.debug("Talkback relay {}: {}", name, e.getMessage());
                }
            }
        }
    }

    private @Nullable InetSocketAddress destinationFor(long now) {
        InetSocketAddress current = target;
        boolean renew = current == null || now - lastPacket > SESSION_RENEW_AFTER_IDLE_MS;
        lastPacket = now;
        if (!renew) {
            return current;
        }
        target = null;
        if (failed && now - lastFailure < RETRY_AFTER_FAILURE_MS) {
            return null;
        }
        try {
            URI uri = new URI(starter.startSession());
            String host = uri.getHost();
            if (host == null || uri.getPort() < 0) {
                throw new IOException("Unexpected talkback URL: " + uri);
            }
            InetSocketAddress dest = new InetSocketAddress(host, uri.getPort());
            target = dest;
            failed = false;
            logger.debug("Talkback relay {}: session started, forwarding to {}", name, dest);
            return dest;
        } catch (IOException | URISyntaxException | IllegalArgumentException e) {
            failed = true;
            lastFailure = now;
            logger.debug("Talkback relay {}: could not start talkback session: {}", name, e.getMessage());
            return null;
        }
    }
}
