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
package org.openhab.binding.net.internal.transport;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import javax.net.ssl.SSLContext;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.config.TcpClientConfiguration;
import org.openhab.binding.net.internal.transport.FrameDecoder.FramingMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure-Java TCP / TLS client transport with automatic reconnection and configurable stream framing.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class TcpClientTransport {

    private final Logger logger = LoggerFactory.getLogger(TcpClientTransport.class);

    private final Object lifecycleLock = new Object();
    private final String threadName;
    private final TcpClientConfiguration config;
    private final ScheduledExecutorService scheduler;
    private final BiConsumer<byte[], @Nullable String> onFrame;
    private final Runnable onConnected;
    private final Consumer<String> onDisconnected;

    private volatile boolean running;
    private @Nullable Socket activeSocket;
    private @Nullable Thread readerThread;
    private @Nullable ScheduledFuture<?> reconnectFuture;

    public TcpClientTransport(String threadName, TcpClientConfiguration config, ScheduledExecutorService scheduler,
            BiConsumer<byte[], @Nullable String> onFrame, Runnable onConnected, Consumer<String> onDisconnected) {
        this.threadName = threadName;
        this.config = config;
        this.scheduler = scheduler;
        this.onFrame = onFrame;
        this.onConnected = onConnected;
        this.onDisconnected = onDisconnected;
    }

    public void start() {
        if (config.host.isBlank()) {
            throw new IllegalArgumentException("host must be configured");
        }
        // Validate framing config eagerly
        new FrameDecoder(config);

        synchronized (lifecycleLock) {
            this.running = true;
            scheduleConnectLocked(0);
        }
    }

    public void stop() {
        Socket socketToClose;
        Thread threadToJoin;
        synchronized (lifecycleLock) {
            running = false;
            ScheduledFuture<?> future = this.reconnectFuture;
            this.reconnectFuture = null;
            if (future != null) {
                future.cancel(true);
            }
            socketToClose = this.activeSocket;
            this.activeSocket = null;
            threadToJoin = this.readerThread;
            this.readerThread = null;
        }

        closeQuietly(socketToClose);

        if (threadToJoin != null && !threadToJoin.equals(Thread.currentThread())) {
            try {
                threadToJoin.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void scheduleConnectLocked(long delaySeconds) {
        if (!running) {
            return;
        }
        ScheduledFuture<?> prev = this.reconnectFuture;
        if (prev != null) {
            prev.cancel(false);
        }
        reconnectFuture = scheduler.schedule(this::connectAndRead, delaySeconds, TimeUnit.SECONDS);
    }

    private void connectAndRead() {
        if (!running) {
            return;
        }

        Socket socket;
        try {
            if (config.tls) {
                if (config.trustAllCertificates) {
                    logger.warn(
                            "TCP client '{}' has trustAllCertificates enabled; TLS certificate validation is disabled",
                            threadName);
                }
                SSLContext sslContext = TlsContextHelper.createClientContext(config.trustAllCertificates);
                socket = sslContext.getSocketFactory().createSocket();
            } else {
                socket = new Socket();
            }
            socket.setKeepAlive(config.keepAlive);

            // Register socket before connect() so stop() can close it immediately to abort a hanging connect
            synchronized (lifecycleLock) {
                if (!running) {
                    closeQuietly(socket);
                    return;
                }
                this.activeSocket = socket;
            }

            socket.connect(new InetSocketAddress(config.host.trim(), config.port), config.connectTimeout);
        } catch (IOException | GeneralSecurityException e) {
            boolean shouldNotify;
            synchronized (lifecycleLock) {
                if (this.activeSocket != null) {
                    closeQuietly(this.activeSocket);
                    this.activeSocket = null;
                }
                shouldNotify = running;
                if (shouldNotify) {
                    scheduleConnectLocked(Math.max(1, config.reconnectInterval));
                }
            }
            if (shouldNotify) {
                String msg = e.getMessage();
                String reason = msg != null ? msg : e.getClass().getSimpleName();
                logger.debug("TCP client failed to connect to {}:{}: {}", config.host, config.port, reason);
                onDisconnected.accept("Connection failed: " + reason);
            }
            return;
        }

        Thread thread;
        synchronized (lifecycleLock) {
            if (!running) {
                if (socket.equals(this.activeSocket)) {
                    this.activeSocket = null;
                }
                closeQuietly(socket);
                return;
            }
            thread = new Thread(() -> readLoop(socket), threadName + "-reader");
            thread.setDaemon(true);
            this.readerThread = thread;
        }

        onConnected.run();
        thread.start();
    }

    private void readLoop(Socket socket) {
        String remoteAddress = config.host.trim() + ":" + config.port;
        FrameDecoder decoder = new FrameDecoder(config);
        String disconnectReason = "Connection closed by remote host";

        try (Socket s = socket; InputStream in = s.getInputStream()) {
            if (decoder.getMode() == FramingMode.IDLE_TIMEOUT) {
                s.setSoTimeout(decoder.getIdleTimeoutMs());
            }
            byte[] buffer = new byte[4096];
            while (running && !s.isClosed()) {
                try {
                    int read = in.read(buffer);
                    if (read == -1) {
                        emitFrames(decoder.flush(), remoteAddress);
                        break;
                    }
                    emitFrames(decoder.feed(buffer, read), remoteAddress);
                } catch (SocketTimeoutException e) {
                    if (decoder.getMode() == FramingMode.IDLE_TIMEOUT) {
                        emitFrames(decoder.flush(), remoteAddress);
                    }
                }
            }
        } catch (IOException e) {
            String message = e.getMessage();
            disconnectReason = message != null ? message : e.getClass().getSimpleName();
            if (running) {
                logger.debug("TCP client read error from {}: {}", remoteAddress, disconnectReason);
            }
        } finally {
            boolean shouldReconnect;
            synchronized (lifecycleLock) {
                if (socket.equals(this.activeSocket)) {
                    this.activeSocket = null;
                }
                shouldReconnect = running;
                if (shouldReconnect) {
                    scheduleConnectLocked(Math.max(1, config.reconnectInterval));
                }
            }
            if (shouldReconnect) {
                onDisconnected.accept(disconnectReason);
            }
        }
    }

    private void closeQuietly(@Nullable Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException e) {
                logger.debug("Error closing TCP client socket: {}", e.getMessage());
            }
        }
    }

    private void emitFrames(List<byte[]> frames, String remoteAddress) {
        for (byte[] frame : frames) {
            onFrame.accept(frame, remoteAddress);
        }
    }
}
