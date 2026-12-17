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
package org.openhab.binding.icloud.internal.auth.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Version;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * {@link ApnsConnector} on the WebSocket client of the JDK. Every connection has its own {@link HttpClient} with its
 * default executor: the callbacks must not depend on the threads of the openHAB scheduler, which can be blocked while
 * they wait for the pushes that these callbacks deliver.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public class JdkApnsConnector implements ApnsConnector {

    /** Longest frame that is assembled, protects the heap from an unexpected peer. */
    static final int MAX_FRAME_BYTES = 64 * 1024;

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final int CLOSE_TOO_BIG = 1009;

    @Override
    public ApnsConnection open(URI uri, ApnsConnection.Listener listener) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder().version(Version.HTTP_1_1).connectTimeout(CONNECT_TIMEOUT).build();
        Connection connection = new Connection(client);
        try {
            WebSocket socket = client.newWebSocketBuilder().connectTimeout(CONNECT_TIMEOUT)
                    .buildAsync(uri, new FrameListener(listener, connection))
                    .get(2 * CONNECT_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            connection.socket = socket;
            return connection;
        } catch (ExecutionException | TimeoutException e) {
            connection.close();
            throw new IOException("WebSocket connection failed", e);
        } catch (InterruptedException e) {
            connection.close();
            throw e;
        }
    }

    private static final class Connection implements ApnsConnection {
        private final HttpClient client;
        private final AtomicBoolean closed = new AtomicBoolean();
        private final Object sendLock = new Object();
        private CompletableFuture<?> lastSend = CompletableFuture.completedFuture(null);
        volatile @Nullable WebSocket socket;

        Connection(HttpClient client) {
            this.client = client;
        }

        @Override
        public void sendBinary(byte[] frame) {
            WebSocket local = socket;
            if (local == null || closed.get()) {
                return;
            }
            // The JDK rejects a send while the previous one is not complete, so the sends are chained.
            synchronized (sendLock) {
                lastSend = lastSend.handle((r, e) -> null)
                        .thenCompose(ignored -> local.sendBinary(ByteBuffer.wrap(frame), true));
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            WebSocket local = socket;
            if (local != null) {
                local.abort();
            }
            client.shutdownNow();
        }
    }

    @NonNullByDefault({})
    private static final class FrameListener implements WebSocket.Listener {
        private final ApnsConnection.Listener listener;
        private final Connection connection;
        private final ByteArrayOutputStream assembled = new ByteArrayOutputStream();
        private boolean oversized;

        FrameListener(ApnsConnection.Listener listener, Connection connection) {
            this.listener = listener;
            this.connection = connection;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public @Nullable CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
            if (!oversized) {
                if (assembled.size() + data.remaining() > MAX_FRAME_BYTES) {
                    oversized = true;
                    assembled.reset();
                    webSocket.sendClose(CLOSE_TOO_BIG, "frame too big");
                    listener.onError(new IOException("Frame exceeds " + MAX_FRAME_BYTES + " bytes"));
                } else {
                    byte[] part = new byte[data.remaining()];
                    data.get(part);
                    assembled.writeBytes(part);
                    if (last) {
                        byte[] frame = assembled.toByteArray();
                        assembled.reset();
                        listener.onFrame(frame);
                    }
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public @Nullable CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            webSocket.request(1);
            return null;
        }

        @Override
        public @Nullable CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            listener.onClosed(statusCode);
            connection.close();
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            listener.onError(error);
            connection.close();
        }
    }
}
