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
package org.openhab.binding.icloud.internal;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Version;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.core.test.storage.VolatileStorage;

/**
 * Proves with a real socket that the request timeout of {@link ICloudSession} ends a stalled response.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class ICloudSessionTimeoutTest {

    @Test
    @Timeout(30)
    void whenServerAcceptsAndNeverAnswersThenRequestTimesOut() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread acceptor = new Thread(() -> {
                try {
                    Socket socket = server.accept();
                    release.await(20, TimeUnit.SECONDS);
                    socket.close();
                } catch (IOException | InterruptedException e) {
                    // test ended
                }
            }, "stalled-server");
            acceptor.setDaemon(true);
            acceptor.start();
            HttpClient client = HttpClient.newBuilder().version(Version.HTTP_1_1).build();
            ICloudSession session = new ICloudSession(new VolatileStorage<>(),
                    request -> client.send(request, BodyHandlers.ofString()), Duration.ofMillis(500));

            assertThrows(HttpTimeoutException.class, () -> session.exchange("GET",
                    "http://127.0.0.1:" + server.getLocalPort() + "/stalled", null, null));
        } finally {
            release.countDown();
        }
    }
}
