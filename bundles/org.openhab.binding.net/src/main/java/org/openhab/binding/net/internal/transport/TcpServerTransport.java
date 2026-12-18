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
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;

import javax.net.ssl.SSLContext;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.net.internal.config.TcpServerConfiguration;
import org.openhab.binding.net.internal.transport.FrameDecoder.FramingMode;
import org.openhab.core.common.ThreadPoolManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pure-Java multi-client TCP / TLS server transport with configurable stream framing.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class TcpServerTransport {

    private static final int MAX_CLIENTS = 64;
    private static final String THREAD_POOL_NAME = "net-tcp-server";

    private final Logger logger = LoggerFactory.getLogger(TcpServerTransport.class);

    private final String threadName;
    private final TcpServerConfiguration config;
    private final BiConsumer<byte[], @Nullable String> onFrame;

    private final Set<Socket> activeClients = ConcurrentHashMap.newKeySet();
    private final ExecutorService clientExecutor = ThreadPoolManager.getPool(THREAD_POOL_NAME);
    private volatile boolean running;
    private @Nullable ServerSocket serverSocket;
    private @Nullable Thread acceptThread;

    public TcpServerTransport(String threadName, TcpServerConfiguration config,
            BiConsumer<byte[], @Nullable String> onFrame) {
        this.threadName = threadName;
        this.config = config;
        this.onFrame = onFrame;
    }

    public void start() throws IOException, GeneralSecurityException {
        // Validate framing config eagerly before opening the socket
        new FrameDecoder(config);

        String bindAddr = config.bindAddress;
        InetSocketAddress bindAddress = (bindAddr != null && !bindAddr.isBlank())
                ? new InetSocketAddress(InetAddress.getByName(bindAddr.trim()), config.port)
                : new InetSocketAddress(config.port);

        ServerSocket boundServer;
        if (config.tls) {
            SSLContext sslContext = TlsContextHelper.createServerContext(config.keystorePath, config.keystorePassword);
            boundServer = sslContext.getServerSocketFactory().createServerSocket();
        } else {
            boundServer = new ServerSocket();
        }
        try {
            boundServer.setReuseAddress(true);
            boundServer.bind(bindAddress);
        } catch (IOException | RuntimeException e) {
            try {
                boundServer.close();
            } catch (IOException ignored) {
                // ignore cleanup failure
            }
            throw e;
        }

        this.serverSocket = boundServer;
        this.running = true;

        Thread thread = new Thread(() -> acceptLoop(boundServer), threadName + "-accept");
        thread.setDaemon(true);
        this.acceptThread = thread;
        thread.start();
    }

    public int getLocalPort() {
        ServerSocket ss = this.serverSocket;
        return ss != null ? ss.getLocalPort() : -1;
    }

    public void stop() {
        running = false;
        ServerSocket ss = this.serverSocket;
        this.serverSocket = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException e) {
                logger.debug("Error closing TCP server socket: {}", e.getMessage());
            }
        }
        for (Socket client : activeClients) {
            try {
                client.close();
            } catch (IOException e) {
                logger.debug("Error closing TCP client socket: {}", e.getMessage());
            }
        }
        activeClients.clear();

        Thread thread = this.acceptThread;
        this.acceptThread = null;
        if (thread != null && !thread.equals(Thread.currentThread())) {
            try {
                thread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void acceptLoop(ServerSocket boundServer) {
        while (running && !boundServer.isClosed()) {
            try {
                Socket client = boundServer.accept();
                if (!running) {
                    client.close();
                    break;
                }
                if (activeClients.size() >= MAX_CLIENTS) {
                    logger.warn("TCP server '{}' rejected connection: max clients ({}) reached", threadName,
                            MAX_CLIENTS);
                    client.close();
                    continue;
                }
                activeClients.add(client);
                if (!clientExecutor.isShutdown()) {
                    clientExecutor.submit(() -> handleClient(client));
                } else {
                    client.close();
                    activeClients.remove(client);
                }
            } catch (IOException e) {
                if (running) {
                    logger.debug("TCP server accept error: {}", e.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket client) {
        InetAddress remoteInet = client.getInetAddress();
        String remoteAddress = remoteInet != null ? remoteInet.getHostAddress() : null;
        FrameDecoder decoder = new FrameDecoder(config);

        try (Socket socket = client; InputStream in = socket.getInputStream()) {
            if (decoder.getMode() == FramingMode.IDLE_TIMEOUT) {
                socket.setSoTimeout(decoder.getIdleTimeoutMs());
            }
            byte[] buffer = new byte[4096];
            while (running && !socket.isClosed()) {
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
            if (running) {
                logger.debug("TCP client '{}' disconnected: {}", remoteAddress, e.getMessage());
            }
        } finally {
            activeClients.remove(client);
        }
    }

    private void emitFrames(List<byte[]> frames, @Nullable String remoteAddress) {
        for (byte[] frame : frames) {
            onFrame.accept(frame, remoteAddress);
        }
    }
}
