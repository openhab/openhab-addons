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

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.binding.nadavr.internal.NadException;

/**
 * Tests {@link NadIpConnector} closing while it connects.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadIpConnectorTest {

    private static final long WAIT_SECONDS = 5;

    @Test
    void closeBeforeTheConnectEndsLeavesNoConnection() throws Exception {
        assertCloseDuringConnectLeavesNoConnection(false, "nadavr-test-before");
    }

    @Test
    void closeAfterTheConnectEndsLeavesNoConnection() throws Exception {
        assertCloseDuringConnectLeavesNoConnection(true, "nadavr-test-after");
    }

    /**
     * Blocks the connect until close() has run, before or after the socket connects, as an uninterruptible connect on
     * the scheduler can.
     */
    private void assertCloseDuringConnectLeavesNoConnection(boolean connectFirst, String threadName) throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CountDownLatch connecting = new CountDownLatch(1);
            CountDownLatch closed = new CountDownLatch(1);
            NadIpConnector connector = new NadIpConnector(server.getInetAddress().getHostAddress(),
                    server.getLocalPort(), threadName) {
                @Override
                protected Socket createSocket() {
                    return new Socket() {
                        @Override
                        public void connect(@Nullable SocketAddress endpoint, int timeout) throws IOException {
                            if (connectFirst) {
                                super.connect(endpoint, timeout);
                            }
                            connecting.countDown();
                            try {
                                closed.await(WAIT_SECONDS, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            if (!connectFirst) {
                                super.connect(endpoint, timeout);
                            }
                        }
                    };
                }
            };

            CompletableFuture<Void> open = CompletableFuture.runAsync(() -> {
                try {
                    connector.open();
                } catch (NadException e) {
                    throw new CompletionException(e);
                }
            });
            assertThat(connecting.await(WAIT_SECONDS, TimeUnit.SECONDS), is(true));
            connector.close();
            closed.countDown();

            ExecutionException failure = assertThrows(ExecutionException.class,
                    () -> open.get(WAIT_SECONDS, TimeUnit.SECONDS));
            assertThat(failure.getCause(), instanceOf(NadException.class));
            assertThat(connector.isConnected(), is(false));
            assertThat(Thread.getAllStackTraces().keySet().stream().map(Thread::getName).toList(),
                    not(hasItem(threadName)));
        }
    }
}
