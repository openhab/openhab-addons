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
package org.openhab.binding.tplinksmarthome.internal.transport.aes;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.tplinksmarthome.internal.ConnectionClosedException;
import org.openhab.binding.tplinksmarthome.internal.klap.TPLinkCredentials;
import org.openhab.binding.tplinksmarthome.internal.transport.TransportAuthenticationException;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Tests {@link AesTransport} against a fake device that speaks the AES handshake and secure passthrough.
 *
 * @author Christopher Smith - Initial contribution
 */
class AesTransportTest {
    private static final TPLinkCredentials ACCOUNT = new TPLinkCredentials("user@example.com", "account-password");
    private static final TPLinkCredentials TAPO_DEFAULT = new TPLinkCredentials("test@tp-link.net", "test");
    private static final String REQUEST = "{\"method\":\"get_device_info\"}";
    private static final String RESPONSE = "{\"error_code\":0,\"result\":{\"device_on\":true}}";

    private final FakeDevice device = new FakeDevice();
    private final HttpClient httpClient = new HttpClient();
    private final AtomicReference<List<TPLinkCredentials>> credentials = new AtomicReference<>(
            List.of(ACCOUNT, TAPO_DEFAULT));
    private HttpServer server;
    private String host;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/app", exchange -> device.handle(exchange));
        server.start();
        httpClient.start();
        host = "127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() throws Exception {
        httpClient.stop();
        server.stop(0);
    }

    private AesTransport transport(int loginVersion) {
        return new AesTransport(httpClient, host, credentials::get, loginVersion);
    }

    @Test
    void logsInOnceAndExchangesPayloads() throws IOException {
        device.expected = new Expected(ACCOUNT, 2);
        AesTransport transport = transport(2);

        assertThat(transport.exchange(REQUEST), is(RESPONSE));
        assertThat(transport.exchange(REQUEST), is(RESPONSE));

        assertThat(device.handshakes.get(), is(1));
        assertThat(device.requests, is(List.of(REQUEST, REQUEST)));
        assertThat(device.lastCookie.get(), is("TP_SESSIONID=session1"));
    }

    @Test
    void sendsNothingAfterClose() throws IOException {
        device.expected = new Expected(ACCOUNT, 2);
        AesTransport transport = transport(2);
        transport.exchange(REQUEST);

        transport.close();

        assertThrows(ConnectionClosedException.class, () -> transport.exchange(REQUEST));
        assertThat(device.handshakes.get(), is(1));
        assertThat(device.requests, is(List.of(REQUEST)));
    }

    @Test
    void sendsNothingWhenClosedAfterTheClosedCheck() {
        device.expected = new Expected(ACCOUNT, 2);
        AesTransport transport = transport(2);
        // close() runs after the request passed the closed check, while send() queues it
        httpClient.getRequestListeners().addQueuedListener(request -> transport.close());

        assertThrows(ConnectionClosedException.class, () -> transport.exchange(REQUEST));
        assertThat(device.handshakes.get(), is(0));
        assertThat(device.requests.isEmpty(), is(true));
    }

    @Test
    void sendsPlainPasswordInLoginVersion1() throws IOException {
        device.expected = new Expected(ACCOUNT, 1);

        assertThat(transport(1).exchange(REQUEST), is(RESPONSE));
    }

    @Test
    void fallsBackToDefaultCredentialsWithANewHandshake() throws IOException {
        device.expected = new Expected(TAPO_DEFAULT, 2);

        assertThat(transport(2).exchange(REQUEST), is(RESPONSE));
        assertThat(device.handshakes.get(), is(2));
    }

    @Test
    void failsWithAuthenticationErrorWhenNoCandidateIsAccepted() {
        device.expected = new Expected(new TPLinkCredentials("other@example.com", "x"), 2);

        assertThrows(TransportAuthenticationException.class, () -> transport(2).exchange(REQUEST));
        assertThat(device.requests.isEmpty(), is(true));
    }

    @Test
    void failsWithoutContactingTheDeviceWhenThereAreNoCredentials() {
        credentials.set(List.of());

        assertThrows(TransportAuthenticationException.class, () -> transport(2).exchange(REQUEST));
        assertThat(device.handshakes.get(), is(0));
    }

    @Test
    void logsInAgainOnceWhenTheDeviceDropsTheSession() throws IOException {
        device.expected = new Expected(ACCOUNT, 2);
        AesTransport transport = transport(2);
        transport.exchange(REQUEST);
        device.expireSessions.set(1);

        assertThat(transport.exchange(REQUEST), is(RESPONSE));
        assertThat(device.handshakes.get(), is(2));
    }

    @Test
    void reportsACommunicationErrorWhenTheSessionKeepsBeingDropped() throws IOException {
        device.expected = new Expected(ACCOUNT, 2);
        AesTransport transport = transport(2);
        transport.exchange(REQUEST);
        device.expireSessions.set(5);

        IOException e = assertThrows(IOException.class, () -> transport.exchange(REQUEST));
        assertThat(e instanceof TransportAuthenticationException, is(false));
    }

    @Test
    void reportsAMalformedLoginReplyAsCommunicationError() {
        device.expected = new Expected(ACCOUNT, 2);
        device.malformedLogin = true;

        IOException e = assertThrows(IOException.class, () -> transport(2).exchange(REQUEST));
        assertThat(e instanceof TransportAuthenticationException, is(false));
    }

    private record Expected(TPLinkCredentials credentials, int loginVersion) {
    }

    /**
     * Minimal AES device that accepts one set of credentials.
     */
    private static class FakeDevice {
        final AtomicInteger handshakes = new AtomicInteger();
        final AtomicInteger expireSessions = new AtomicInteger();
        final List<String> requests = new CopyOnWriteArrayList<>();
        final AtomicReference<String> lastCookie = new AtomicReference<>();
        volatile Expected expected = new Expected(ACCOUNT, 2);
        volatile boolean malformedLogin;
        private SecretKeySpec key;
        private IvParameterSpec iv;
        private String token = "";

        synchronized void handle(HttpExchange exchange) throws IOException {
            JsonObject request = JsonParser
                    .parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                    .getAsJsonObject();
            JsonObject params = request.getAsJsonObject("params");
            try {
                switch (request.get("method").getAsString()) {
                    case "handshake" -> handshake(exchange, params.get("key").getAsString());
                    case "securePassthrough" -> {
                        String inner = crypt(Cipher.DECRYPT_MODE, params.get("request").getAsString());
                        JsonObject innerRequest = JsonParser.parseString(inner).getAsJsonObject();
                        if ("login_device".equals(innerRequest.get("method").getAsString())) {
                            login(exchange, innerRequest.getAsJsonObject("params"));
                        } else {
                            data(exchange, inner);
                        }
                    }
                    default -> respond(exchange, "{\"error_code\":-1}");
                }
            } catch (GeneralSecurityException e) {
                exchange.sendResponseHeaders(500, -1);
                exchange.close();
            }
        }

        private void handshake(HttpExchange exchange, String pem) throws IOException, GeneralSecurityException {
            int session = handshakes.incrementAndGet();
            byte[] keyAndIv = new byte[32];
            new SecureRandom().nextBytes(keyAndIv);
            key = new SecretKeySpec(Arrays.copyOfRange(keyAndIv, 0, 16), "AES");
            iv = new IvParameterSpec(Arrays.copyOfRange(keyAndIv, 16, 32));
            token = "";
            String base64 = pem.replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s", "");
            PublicKey publicKey = KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
            Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            rsa.init(Cipher.ENCRYPT_MODE, publicKey);
            exchange.getResponseHeaders().add("Set-Cookie", "TP_SESSIONID=session" + session + ";TIMEOUT=1440");
            respond(exchange, "{\"error_code\":0,\"result\":{\"key\":\""
                    + Base64.getEncoder().encodeToString(rsa.doFinal(keyAndIv)) + "\"}}");
        }

        private void login(HttpExchange exchange, JsonObject params) throws IOException, GeneralSecurityException {
            TPLinkCredentials accepted = expected.credentials();
            String password = expected.loginVersion() >= 2 ? base64(sha1Hex(accepted.password()))
                    : base64(accepted.password());
            String passwordField = expected.loginVersion() >= 2 ? "password2" : "password";
            if (!base64(sha1Hex(accepted.username())).equals(params.get("username").getAsString())
                    || !params.has(passwordField) || !password.equals(params.get(passwordField).getAsString())) {
                respond(exchange, "{\"error_code\":-1501}");
                return;
            }
            if (malformedLogin) {
                respond(exchange, encrypted("[]"));
                return;
            }
            token = "token" + handshakes.get();
            respond(exchange, encrypted("{\"error_code\":0,\"result\":{\"token\":\"" + token + "\"}}"));
        }

        private void data(HttpExchange exchange, String inner) throws IOException, GeneralSecurityException {
            String query = exchange.getRequestURI().getQuery();
            if (token.isEmpty() || !("token=" + token).equals(query)
                    || expireSessions.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                respond(exchange, "{\"error_code\":9999}");
                return;
            }
            lastCookie.set(exchange.getRequestHeaders().getFirst("Cookie"));
            requests.add(inner);
            respond(exchange, encrypted(RESPONSE));
        }

        private String encrypted(String json) throws GeneralSecurityException {
            return "{\"error_code\":0,\"result\":{\"response\":\"" + crypt(Cipher.ENCRYPT_MODE, json) + "\"}}";
        }

        private String crypt(int mode, String data) throws GeneralSecurityException {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(mode, key, iv);
            if (mode == Cipher.ENCRYPT_MODE) {
                return Base64.getEncoder().encodeToString(cipher.doFinal(data.getBytes(StandardCharsets.UTF_8)));
            }
            return new String(cipher.doFinal(Base64.getDecoder().decode(data)), StandardCharsets.UTF_8);
        }

        private static String sha1Hex(String value) throws GeneralSecurityException {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8)));
        }

        private static String base64(String value) {
            return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
        }

        private static void respond(HttpExchange exchange, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        }
    }
}
