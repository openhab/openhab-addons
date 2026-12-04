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
package org.openhab.binding.icloud.internal.testing;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.auth.bridge.ApnsConnection;
import org.openhab.binding.icloud.internal.auth.bridge.ApnsConnector;
import org.openhab.binding.icloud.internal.auth.bridge.MiniProtobuf;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * A push service that exchanges frames in memory. Every {@link #open} answers the connect message with the next
 * scripted status, or fails.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public class FakeApnsConnector implements ApnsConnector {

    /** Push token that the fake service hands out, base64 of the bytes 1 to 4. */
    public static final String PUSH_TOKEN = Base64.getEncoder().encodeToString(new byte[] { 1, 2, 3, 4 });
    /** The same token as hex, as the binding sends it. */
    public static final String PTKN_HEX = "01020304";

    private static final byte[] TOPIC = "topic-hash".getBytes(StandardCharsets.UTF_8);

    /** One open connection. */
    public static class Connection implements ApnsConnection {
        private final ApnsConnection.Listener listener;
        public final List<byte[]> sent = new CopyOnWriteArrayList<>();
        public final AtomicBoolean closed = new AtomicBoolean();
        public final URI uri;

        Connection(URI uri, ApnsConnection.Listener listener) {
            this.uri = uri;
            this.listener = listener;
        }

        @Override
        public void sendBinary(byte[] frame) {
            sent.add(frame);
        }

        @Override
        public void close() {
            closed.set(true);
        }

        /** Delivers a push with a JSON payload, as the push service would. */
        public void push(Map<String, Object> payload) {
            pushRaw(String.valueOf(JsonUtils.toJson(payload)).getBytes(StandardCharsets.UTF_8));
        }

        public void pushRaw(byte[] payload) {
            byte[] push = new MiniProtobuf.Writer().bytes(1, TOPIC).varint(2, 7).bytes(4, payload).toByteArray();
            listener.onFrame(new MiniProtobuf.Writer().bytes(2, push).toByteArray());
        }

        /** The push service closes the connection. */
        public void serverClose(int code) {
            listener.onClosed(code);
        }
    }

    private final Deque<Integer> statuses = new ArrayDeque<>();
    private final List<Connection> connections = new CopyOnWriteArrayList<>();
    private boolean failOpen;
    private final Deque<Integer> closeAfterResponse = new ArrayDeque<>();
    private @Nullable Runnable duringOpen;

    /** Answers the next connect messages with these statuses; {@code 0} is OK, {@code 2} is INVALID_NONCE. */
    public FakeApnsConnector statuses(Integer... statuses) {
        this.statuses.addAll(List.of(statuses));
        return this;
    }

    /** The next connection reports a close with this code right after the connect response, back to back. */
    public FakeApnsConnector closeRightAfterResponse(int code) {
        closeAfterResponse.add(code);
        return this;
    }

    /** Runs the action while the next connection is opened, before {@link #open} returns it. */
    public FakeApnsConnector duringOpen(Runnable action) {
        duringOpen = action;
        return this;
    }

    public FakeApnsConnector failOpen() {
        failOpen = true;
        return this;
    }

    public List<Connection> connections() {
        return connections;
    }

    public Connection last() {
        return connections.get(connections.size() - 1);
    }

    @Override
    public ApnsConnection open(URI uri, ApnsConnection.Listener listener) throws IOException, InterruptedException {
        if (failOpen) {
            throw new IOException("unreachable");
        }
        Connection connection = new Connection(uri, listener);
        connections.add(connection);
        int status = statuses.isEmpty() ? 0 : statuses.poll();
        // like the real service (proto3), the default status OK is not sent
        MiniProtobuf.Writer response = new MiniProtobuf.Writer().string(1, PUSH_TOKEN);
        if (status != 0) {
            response.varint(2, status);
        }
        response.varint(3, 1_800_000_000L);
        listener.onFrame(new MiniProtobuf.Writer().message(1, response).toByteArray());
        Integer closeCode = closeAfterResponse.poll();
        if (closeCode != null) {
            listener.onClosed(closeCode);
        }
        Runnable action = duringOpen;
        duringOpen = null;
        if (action != null) {
            action.run();
        }
        return connection;
    }
}
