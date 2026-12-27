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
package org.openhab.binding.verisure.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpCookie;
import org.eclipse.jetty.http.HttpCookieStore;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.VerisureSession.SwitchableCookieStore;
import org.openhab.core.storage.Storage;

/**
 * Tests that a previous session cannot change the cookies or the trust token of the current session.
 *
 * @author Jan Gustafsson - Initial contribution
 */
@NonNullByDefault
public class VerisureSessionOwnershipTest {

    private static final URI API = URI.create("https://mypages-api01.verisure.com");
    private static final String BRIDGE = "verisure:bridge:test";
    private static final String USER = "user@example.com";
    private static final String OTHER_USER = "other@example.com";

    private final Storage<String> storage = new MapStorage();

    @Test
    public void cookiesAreKeptForTheSameUserOnly() {
        SwitchableCookieStore store = new SwitchableCookieStore();
        claim(store, "session1", USER);
        store.add(API, HttpCookie.from("vs-access", "token"));

        claim(store, "session2", USER);
        assertEquals(1, store.all().size());

        claim(store, "session3", OTHER_USER);
        assertTrue(store.all().isEmpty());
    }

    @Test
    public void previousSessionCannotRestoreItsCookies() {
        SwitchableCookieStore store = new SwitchableCookieStore();
        claim(store, "session1", USER);
        store.add(API, HttpCookie.from("vs-access", "token"));
        HttpCookieStore cookiesOfSession1 = store.getDelegate();
        store.setTemporary("session1", new HttpCookieStore.Empty());
        assertTrue(store.all().isEmpty());

        claim(store, "session2", OTHER_USER);
        store.add(API, HttpCookie.from("vs-access", "other"));
        store.setTemporary("session1", null);
        store.setDelegate("session1", cookiesOfSession1);
        store.release("session1");

        List<HttpCookie> cookies = store.all();
        assertEquals(1, cookies.size());
        assertEquals("other", cookies.get(0).getValue());

        store.release("session2");
        assertTrue(store.all().isEmpty());
    }

    @Test
    public void trustTokenOfAnotherUserIsRemoved() {
        session().saveTrustToken(USER, "vs-trust-1", "secret");
        assertNotNull(session().loadTrustToken(USER));

        assertNull(session().loadTrustToken(OTHER_USER));
        assertNull(storage.get(BRIDGE));
    }

    @Test
    public void disposedSessionCannotChangeTheTrustToken() {
        VerisureSession previous = session();
        previous.dispose();
        previous.saveTrustToken(USER, "vs-trust-1", "secret");
        assertNull(storage.get(BRIDGE));

        session().saveTrustToken(OTHER_USER, "vs-trust-2", "secret");
        assertNull(previous.loadTrustToken(USER));
        assertNotNull(session().loadTrustToken(OTHER_USER));
    }

    @Test
    public void previousSessionCannotChangeTheCookies() {
        SwitchableCookieStore store = new SwitchableCookieStore();
        claim(store, "session1", USER);
        HttpCookieStore cookiesOfSession1 = store.of("session1");
        assertTrue(cookiesOfSession1.add(API, HttpCookie.from("vs-access", "token")));

        claim(store, "session2", USER);
        assertTrue(cookiesOfSession1.all().isEmpty());
        assertTrue(cookiesOfSession1.match(API).isEmpty());
        assertFalse(cookiesOfSession1.add(API, HttpCookie.from("username", USER)));
        assertFalse(cookiesOfSession1.clear());
        assertEquals(1, store.of("session2").all().size());
    }

    @Test
    public void disposedSessionCannotClaimTheCookieStore() {
        SwitchableCookieStore store = new SwitchableCookieStore();
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.getHttpCookieStore()).thenReturn(store);
        VerisureSession previous = new VerisureSession(httpClient, new VerisureMfaState(), storage, BRIDGE);
        previous.dispose();
        claim(store, "session2", OTHER_USER);
        store.add(API, HttpCookie.from("vs-access", "other"));

        assertFalse(previous.initialize("auth", null, USER, "password", null));
        assertEquals(1, store.of("session2").all().size());
    }

    @Test
    public void nextSessionWaitsForTheRequestsOfThePreviousSession() throws Exception {
        SwitchableCookieStore store = new SwitchableCookieStore();
        claim(store, "session1", USER);
        assertTrue(store.begin("session1"));
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> next = executor.submit(() -> store.claim("session2", USER, () -> false));
            assertThrows(TimeoutException.class, () -> next.get(200, TimeUnit.MILLISECONDS));

            store.end();
            assertTrue(next.get(10, TimeUnit.SECONDS));
            assertFalse(store.begin("session1"));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void disposeAbortsTheRequestsOfTheSession() throws Exception {
        CountDownLatch requestReceived = new CountDownLatch(1);
        CountDownLatch sessionDisposed = new CountDownLatch(1);
        CountDownLatch responseSent = new CountDownLatch(1);
        SwitchableCookieStore store = new SwitchableCookieStore();
        HttpClient httpClient = new HttpClient();
        httpClient.setHttpCookieStore(store);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try (ServerSocket server = new ServerSocket(0)) {
            String url = "http://localhost:" + server.getLocalPort();
            executor.submit(() -> {
                // The redirected request is answered with a cookie when the session is disposed
                try (Socket redirect = server.accept()) {
                    readRequest(redirect);
                    write(redirect, "HTTP/1.1 302 Found\r\nLocation: " + url
                            + "/next\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                }
                try (Socket late = server.accept()) {
                    readRequest(late);
                    requestReceived.countDown();
                    sessionDisposed.await(10, TimeUnit.SECONDS);
                    write(late, "HTTP/1.1 200 OK\r\nSet-Cookie: vs-access=late; Path=/\r\nContent-Length: 0\r\n\r\n");
                } catch (IOException e) {
                    // The request is aborted
                } finally {
                    responseSent.countDown();
                }
                return null;
            });
            httpClient.start();
            VerisureSession previous = new VerisureSession(httpClient, new VerisureMfaState(), storage, BRIDGE);
            claim(store, previous, USER);
            Future<?> request = executor.submit(() -> previous.send(httpClient.newRequest(url)));
            assertTrue(requestReceived.await(10, TimeUnit.SECONDS));

            previous.dispose();
            claim(store, "session2", USER);
            sessionDisposed.countDown();

            assertTrue(responseSent.await(10, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class, () -> request.get(10, TimeUnit.SECONDS));
            assertThrows(ExecutionException.class, () -> previous.send(httpClient.newRequest(url)));
            assertTrue(store.all().isEmpty());
        } finally {
            executor.shutdownNow();
            httpClient.stop();
        }
    }

    private static void claim(SwitchableCookieStore store, Object owner, String userName) {
        try {
            assertTrue(store.claim(owner, userName, () -> false));
        } catch (InterruptedException e) {
            fail(e);
        }
    }

    private static void readRequest(Socket socket) throws IOException {
        InputStream in = socket.getInputStream();
        StringBuilder request = new StringBuilder();
        for (int c = in.read(); c >= 0 && !request.toString().endsWith("\r\n\r\n"); c = in.read()) {
            request.append((char) c);
            if (request.toString().endsWith("\r\n\r\n")) {
                return;
            }
        }
    }

    private static void write(Socket socket, String response) throws IOException {
        socket.getOutputStream().write(response.getBytes(StandardCharsets.ISO_8859_1));
        socket.getOutputStream().flush();
    }

    private VerisureSession session() {
        return new VerisureSession(mock(HttpClient.class), new VerisureMfaState(), storage, BRIDGE);
    }

    private static class MapStorage implements Storage<String> {
        private final Map<String, @Nullable String> values = new HashMap<>();

        @Override
        public @Nullable String put(String key, @Nullable String value) {
            return values.put(key, value);
        }

        @Override
        public @Nullable String remove(String key) {
            return values.remove(key);
        }

        @Override
        public boolean containsKey(String key) {
            return values.containsKey(key);
        }

        @Override
        public @Nullable String get(String key) {
            return values.get(key);
        }

        @Override
        public Collection<String> getKeys() {
            return values.keySet();
        }

        @Override
        public Collection<@Nullable String> getValues() {
            return values.values();
        }
    }
}
