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
package org.openhab.binding.nadavr.internal.connector;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nadavr.internal.NadException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link NadIpConnector} connects to a NAD receiver over TCP, directly or through a serial to Ethernet converter.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public class NadIpConnector extends NadConnector {

    private static final int CONNECT_TIMEOUT_MS = 5000;
    // Short, so that the reader thread notices an interrupt quickly
    private static final int READ_TIMEOUT_MS = 100;

    private final Logger logger = LoggerFactory.getLogger(NadIpConnector.class);

    private String address;
    private int port;

    private final Object socketLock = new Object();
    private @Nullable Socket clientSocket;

    public NadIpConnector(String address, Integer port, String msgReaderThreadName) {
        super(msgReaderThreadName);
        this.address = address;
        this.port = port;
    }

    // Tests replace the socket to control when the connect finishes
    protected Socket createSocket() {
        return new Socket();
    }

    @Override
    public void open() throws NadException {
        logger.debug("Opening IP connection on IP {} port {}", this.address, this.port);
        Socket socket = createSocket();
        // Known before connecting, so that close() can abort a connect that is still blocking
        synchronized (socketLock) {
            clientSocket = socket;
        }
        try {
            socket.connect(new InetSocketAddress(this.address, this.port), CONNECT_TIMEOUT_MS);
            // Lets a silently dropped connection fail on the next send instead of never
            socket.setKeepAlive(true);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            synchronized (socketLock) {
                // A connect can finish despite an interrupt, after close() gave up the socket
                if (!socket.equals(clientSocket)) {
                    throw new IOException("Connection closed while connecting");
                }
                dataOut = new DataOutputStream(socket.getOutputStream());
                dataIn = new DataInputStream(socket.getInputStream());
                Thread thread = new NadMsgReaderThread(this, msgReaderThreadName);
                // A blocking socket read needs its own thread; it must not keep the JVM alive
                thread.setDaemon(true);
                setMsgReaderThread(thread);
                thread.start();
                setConnected(true);
            }
            logger.debug("IP connection opened");
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            synchronized (socketLock) {
                if (socket.equals(clientSocket)) {
                    clientSocket = null;
                }
            }
            closeQuietly(socket);
            setConnected(false);
            throw new NadException("Opening IP connection failed", e);
        }
    }

    @Override
    public void close() {
        logger.debug("Closing IP connection");
        Socket socket;
        synchronized (socketLock) {
            socket = clientSocket;
            clientSocket = null;
            setConnected(false);
        }
        // Not under the lock: stopping the reader waits for it, and it may be closing the connection itself
        super.cleanup();
        if (socket != null) {
            closeQuietly(socket);
        }
        logger.debug("IP connection closed");
    }

    private void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            logger.debug("Closing the socket failed: {}", e.getMessage());
        }
    }

    @Override
    protected int readInput(byte[] dataBuffer) throws NadException, InterruptedIOException {
        InputStream dataIn = this.dataIn;
        if (dataIn == null) {
            throw new NadException("readInput failed: input stream is null");
        }
        try {
            return dataIn.read(dataBuffer);
        } catch (SocketTimeoutException e) {
            return 0;
        } catch (IOException e) {
            logger.debug("readInput failed: {}", e.getMessage());
            throw new NadException("readInput failed", e);
        }
    }

    @Override
    public String getConnectionName() {
        return address + ":" + port;
    }
}
