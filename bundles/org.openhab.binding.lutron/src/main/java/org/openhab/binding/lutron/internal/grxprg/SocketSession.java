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
package org.openhab.binding.lutron.internal.grxprg;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Represents a restartable socket connection to the underlying telnet session with a GRX-PRG/GRX-CI-PRG. Commands can
 * be sent via {@link #sendCommand(String)} and responses will be received on the {@link SocketSessionCallback}
 *
 * @author Tim Roberts - Initial contribution
 * @author Peter J Wojciechowski - Keep the responses and worker threads of each connection apart
 */
public class SocketSession {
    /**
     * How long {@link #disconnect()} waits for each worker thread to finish
     */
    private static final long WORKER_STOP_TIMEOUT_MS = 5_000;

    /**
     * How long {@link #connect()} waits for the host to accept the connection
     */
    private static final int CONNECT_TIMEOUT_MS = 10_000;

    private final Logger logger = LoggerFactory.getLogger(SocketSession.class);

    /**
     * The uid of the calling thing
     */
    private final String uid;
    /**
     * The host/ip address to connect to
     */
    private final String host;

    /**
     * The port to connect to
     */
    private final int port;

    /**
     * The current connection. Null if not connected. The session is connected and disconnected from different threads,
     * so a connection is only ever replaced as a whole. Guarded by {@link #stateLock}.
     */
    private Connection connection;

    /**
     * Guards {@link #connection} and changes of {@link #callback}, so that a connection is deactivated and removed
     * together with its callback. Never held while waiting for a worker or calling the callback.
     */
    private final Object stateLock = new Object();

    /**
     * The {@link SocketSessionCallback} that the {@link Dispatcher} will call
     */
    private AtomicReference<SocketSessionCallback> callback = new AtomicReference<>(null);

    /**
     * Creates the socket session from the given host and port
     *
     * @param uid the thing uid of the calling thing
     * @param host a non-null, non-empty host/ip address
     * @param port the port number between 1 and 65535
     */
    public SocketSession(String uid, String host, int port) {
        if (host == null || host.trim().length() == 0) {
            throw new IllegalArgumentException("Host cannot be null or empty");
        }

        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 1 and 65535");
        }
        this.uid = uid;
        this.host = host;
        this.port = port;
    }

    /**
     * Sets the {@link SocketSessionCallback} to use when calling back the
     * responses that have been received.
     *
     * @param callback a non-null {@link SocketSessionCallback} to use
     */
    public void setCallback(SocketSessionCallback callback) {
        if (callback == null) {
            throw new IllegalArgumentException("callback cannot be null");
        }
        synchronized (stateLock) {
            this.callback.set(callback);
        }
    }

    /**
     * Replaces the {@link SocketSessionCallback} only if the given one is still in use, so that a callback is never set
     * for a session that has been disconnected in the meantime.
     *
     * @param expected the callback to replace
     * @param callback the {@link SocketSessionCallback} to use from now on, or null for none
     */
    void replaceCallback(SocketSessionCallback expected, SocketSessionCallback callback) {
        synchronized (stateLock) {
            this.callback.compareAndSet(expected, callback);
        }
    }

    /**
     * Returns whether the given callback is in use. It no longer is once the session has been disconnected.
     */
    boolean isCurrentCallback(SocketSessionCallback callback) {
        return Objects.equals(this.callback.get(), callback);
    }

    /**
     * Returns the callback for a response that has been taken from the queue. Package-private only so that unit tests
     * can hold up the dispatcher at this point.
     */
    SocketSessionCallback callbackForResponse() {
        return callback.get();
    }

    /**
     * Will attempt to connect to the {@link #host} on port {@link #port}. If we are current connected, will
     * {@link #disconnect()} first. Once connected, the {@link Dispatcher} and {@link ResponseReader} threads will be
     * started.
     *
     * @throws java.io.IOException if an exception occurs during the connection attempt
     */
    public void connect() throws IOException {
        disconnect();

        logger.debug("Connecting to {}:{}", host, port);
        final Socket client = new Socket();
        final Connection newConnection;
        try {
            client.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            client.setKeepAlive(true);
            client.setSoTimeout(1000); // allow reader to check to see if it should stop every 1 second
            newConnection = new Connection(client);
        } catch (IOException e) {
            client.close();
            throw e;
        }

        final Connection previous;
        synchronized (stateLock) {
            previous = connection;
            connection = newConnection;
            if (previous != null) {
                // Another connection attempt got here first, and its callback is not for the new connection
                previous.deactivate();
                callback.set(null);
            }
        }
        newConnection.start();
        if (previous != null) {
            previous.close();
        }
    }

    /**
     * Disconnects from the {@link #host} if we are {@link #isConnected()}. The socket will be closed, the worker
     * threads will be stopped and the {@link #callback} will be nulled.
     *
     * @throws java.io.IOException if an exception occurs during the disconnect attempt
     */
    public void disconnect() throws IOException {
        final Connection current;
        synchronized (stateLock) {
            current = connection;
            if (current == null) {
                return;
            }
            connection = null;
            current.deactivate();
            callback.set(null);
        }
        logger.debug("Disconnecting from {}:{}", host, port);
        current.close();
    }

    /**
     * Returns true if we are connected
     *
     * @return true if connected, false otherwise
     */
    public boolean isConnected() {
        return getConnection() != null;
    }

    /**
     * Checks that the host has not ended the current connection. The {@link #callback} learns of that only once it has
     * received the responses that arrived before it.
     *
     * @throws java.io.IOException the exception that ended the connection
     */
    void checkConnection() throws IOException {
        final Connection current = getConnection();
        final IOException failure = current == null ? null : current.failure.get();
        if (failure != null) {
            throw failure;
        }
    }

    private Connection getConnection() {
        synchronized (stateLock) {
            return connection;
        }
    }

    /**
     * Sends the specified command to the underlying socket
     *
     * @param command a non-null, non-empty command
     * @throws java.io.IOException an exception that occurred while sending
     */
    public synchronized void sendCommand(String command) throws IOException {
        if (command == null) {
            throw new IllegalArgumentException("command cannot be null");
        }

        final Connection current = getConnection();
        if (current == null) {
            throw new IOException("Cannot send message - disconnected");
        }

        logger.debug("Sending Command: '{}'", command);
        current.writer.println(command + "\n"); // as pre spec - each command must have a newline
        current.writer.flush();
    }

    /**
     * A single connection to the host with its worker threads and the responses it received. Nothing in it is shared
     * with an earlier or later connection.
     */
    private class Connection {
        private final Socket client;
        private final PrintStream writer;
        private final BlockingQueue<Object> responses = new ArrayBlockingQueue<>(50);
        private final AtomicBoolean active = new AtomicBoolean(true);
        private final AtomicReference<IOException> failure = new AtomicReference<>();
        private final Thread readerThread;
        private final Thread dispatcherThread;

        Connection(Socket client) throws IOException {
            this.client = client;
            writer = new PrintStream(client.getOutputStream());
            final BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream()));
            readerThread = new Thread(new ResponseReader(active, reader, responses, failure),
                    "OH-binding-" + uid + "-responseReader");
            dispatcherThread = new Thread(new Dispatcher(active, responses), "OH-binding-" + uid + "-dispatcher");
        }

        void start() {
            readerThread.start();
            dispatcherThread.start();
        }

        /**
         * Makes the worker threads stop and drop what they still hold. A worker that has not started yet stops as soon
         * as it does.
         */
        void deactivate() {
            active.set(false);
        }

        /**
         * Closes the socket and waits for the worker threads to stop. Requires {@link #deactivate()} before it, so that
         * the reader does not report the close as a failure.
         */
        void close() throws IOException {
            try {
                client.close();
            } finally {
                stopWorker(readerThread);
                stopWorker(dispatcherThread);
            }
        }

        /**
         * Interrupts a worker thread and waits a bounded time for it to finish. A worker that disconnects its own
         * session, for example from a callback, is not waited for.
         */
        private void stopWorker(Thread worker) {
            if (worker.equals(Thread.currentThread())) {
                return;
            }
            worker.interrupt();
            try {
                worker.join(WORKER_STOP_TIMEOUT_MS);
                if (worker.isAlive()) {
                    logger.debug("Worker thread {} did not stop in time", worker.getName());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * This is the runnable that will read from the socket and add messages to the responses queue (to be processed by
     * the dispatcher)
     *
     * @author Tim Roberts
     *
     */
    private class ResponseReader implements Runnable {
        private final AtomicBoolean active;
        private final BufferedReader in;
        private final BlockingQueue<Object> responsesQueue;
        private final AtomicReference<IOException> failure;

        ResponseReader(AtomicBoolean active, BufferedReader in, BlockingQueue<Object> responsesQueue,
                AtomicReference<IOException> failure) {
            this.active = active;
            this.in = in;
            this.responsesQueue = responsesQueue;
            this.failure = failure;
        }

        /**
         * Runs the logic to read characters until {@link #active} is false. A response is considered a set of
         * characters that end with a carriage return/linefeed or with "login: ".
         */
        @Override
        public void run() {
            final StringBuilder sb = new StringBuilder(100);
            int c;

            while (active.get()) {
                try {
                    c = in.read();
                    if (c == -1) {
                        if (active.get()) {
                            fail(new IOException("server closed connection"));
                        }
                        break;
                    }
                    final char ch = (char) c;
                    sb.append(ch);
                    if (ch == '\n' || ch == ' ') {
                        final String str = sb.toString();
                        if (str.endsWith("\r\n") || str.endsWith("login: ")) {
                            sb.setLength(0);
                            final String response = str.substring(0, str.length() - 2);
                            logger.debug("Received response: {}", response);
                            responsesQueue.put(response);
                        }
                    }
                } catch (SocketTimeoutException e) {
                    // do nothing - we expect this (setSOTimeout) to check whether we should stop
                } catch (InterruptedException e) {
                    break; // stopping
                } catch (IOException e) {
                    if (active.get()) {
                        try {
                            fail(e);
                        } catch (InterruptedException e1) {
                            // stopping
                        }
                    }
                    break;
                }
            }
        }

        private void fail(IOException e) throws InterruptedException {
            failure.set(e); // before queuing it, which can take until earlier responses have been dispatched
            responsesQueue.put(e);
        }
    }

    /**
     * The dispatcher runnable is responsible for reading the response queue and dispatching it to the current callable.
     * Since the dispatcher is ONLY started when a callable is set, responses may pile up in the queue and be dispatched
     * when a callable is set. Unlike the socket reader, this can be assigned to another thread (no state outside of
     * the class).
     *
     * @author Tim Roberts
     */
    private class Dispatcher implements Runnable {
        private final AtomicBoolean active;
        private final BlockingQueue<Object> responsesQueue;

        Dispatcher(AtomicBoolean active, BlockingQueue<Object> responsesQueue) {
            this.active = active;
            this.responsesQueue = responsesQueue;
        }

        /**
         * Runs the logic to dispatch any responses to the current callback until {@link #active} is false.
         */
        @Override
        public void run() {
            while (active.get()) {
                try {
                    // if callback is null, we don't want to start dispatching yet.
                    if (callback.get() == null) {
                        Thread.sleep(250);
                        continue;
                    }

                    final Object response = responsesQueue.poll(1, TimeUnit.SECONDS);
                    if (response == null) {
                        continue;
                    }

                    // The callback may have been replaced while waiting, for example when a login completes, so
                    // deliver to the current one rather than to the one that was set when the wait began. It belongs to
                    // this connection only if the connection is still active after reading it, because a new
                    // connection gets its callback after this one was deactivated.
                    final SocketSessionCallback current = callbackForResponse();
                    if (current == null || !active.get()) {
                        logger.debug("Dropping response received after disconnect: {}", response);
                    } else if (response instanceof String str) {
                        try {
                            logger.debug("Dispatching response: {}", response);
                            current.responseReceived(str);
                        } catch (Exception e) {
                            logger.warn("Exception occurred processing the response '{}': ", response, e);
                        }
                    } else if (response instanceof Exception exception) {
                        logger.debug("Dispatching exception: {}", response);
                        current.responseException(exception);
                    } else {
                        logger.error("Unknown response class: {}", response);
                    }
                } catch (InterruptedException e) {
                    break; // stopping
                }
            }
        }
    }
}
