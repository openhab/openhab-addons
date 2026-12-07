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
package org.openhab.binding.verisure.internal.api;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpCookieStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.GraphQLResult;
import org.openhab.binding.verisure.internal.api.VerisureApiClient.ImagePayload;
import org.openhab.binding.verisure.internal.api.VerisureCookieStoreTest.InMemoryStorage;
import org.openhab.binding.verisure.internal.api.exception.VerisureAuthException;
import org.openhab.binding.verisure.internal.api.exception.VerisureRateLimitException;

import com.sun.net.httpserver.HttpServer;

/**
 * Unit tests for {@link VerisureApiClient}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
class VerisureApiClientTest {

    private HttpClient httpClient = new HttpClient();
    private HttpServer server1 = createClosedPlaceholder();
    private HttpServer server2 = createClosedPlaceholder();

    private static HttpServer createClosedPlaceholder() {
        try {
            return HttpServer.create();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        httpClient = new HttpClient();
        httpClient.setHttpCookieStore(new HttpCookieStore.Empty());
        httpClient.start();
        server1 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server2 = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    @AfterEach
    void tearDown() throws Exception {
        server1.stop(0);
        server2.stop(0);
        httpClient.stop();
    }

    @Test
    void resolvesLoopbackOverrideOnly() {
        System.setProperty("verisure.testOverride", "http://127.0.0.1:8081/");
        assertEquals("http://127.0.0.1:8081", VerisureApiClient.resolveLoopbackOverride("verisure.testOverride",
                "https://automation01.verisure.com"));

        System.setProperty("verisure.testOverride", "https://evil.example.com");
        assertEquals("https://automation01.verisure.com", VerisureApiClient
                .resolveLoopbackOverride("verisure.testOverride", "https://automation01.verisure.com"));
        System.clearProperty("verisure.testOverride");
    }

    @Test
    void failsOverToServer02OnMaintenanceErrorAndPreservesPartialBatchResults() throws Exception {
        server1.createContext("/graphql", exchange -> {
            byte[] body = "{\"errorCode\":\"SYS_00004\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server2.createContext("/graphql", exchange -> {
            String resp = """
                    [
                      {"data":{"installation":{"armState":{"statusType":"DISARMED"}}}},
                      {"errors":[{"message":"Field not found","data":{"errorCode":"GRAPHQL_VALIDATION_FAILED"}}]}
                    ]
                    """;
            byte[] body = resp.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server1.start();
        server2.start();

        String url1 = "http://127.0.0.1:" + server1.getAddress().getPort();
        String url2 = "http://127.0.0.1:" + server2.getAddress().getPort();

        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        cookieStore.setCookie("vs-access", "tok");
        VerisureApiClient client = new VerisureApiClient(httpClient, cookieStore, List.of(url1, url2));

        List<GraphQLResult> results = client
                .executeGraphQL(List.of(VerisureGraphQL.armState("12345"), VerisureGraphQL.vacationMode("12345")));

        assertEquals(2, results.size());
        assertFalse(results.get(0).hasError());
        assertNotNull(results.get(0).data());
        assertTrue(results.get(1).hasError());
        assertEquals("GRAPHQL_VALIDATION_FAILED", results.get(1).errorCode());
        assertEquals(url2, client.getActiveServer());
    }

    @Test
    void throwsRateLimitExceptionWithRetryAfterOnHttp429() throws Exception {
        server1.createContext("/graphql", exchange -> {
            exchange.getResponseHeaders().add("Retry-After", "45");
            byte[] body = "{\"errorCode\":\"AUT_00021\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(429, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server1.start();
        String url1 = "http://127.0.0.1:" + server1.getAddress().getPort();

        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        VerisureApiClient client = new VerisureApiClient(httpClient, cookieStore, List.of(url1));

        VerisureRateLimitException ex = assertThrows(VerisureRateLimitException.class,
                () -> client.executeGraphQLSingle(VerisureGraphQL.armState("12345")));
        assertEquals(45L, ex.getRetryAfterSeconds());
        assertEquals("AUT_00021", ex.getErrorCode());
    }

    @Test
    void myPagesEndpointSendsMyPagesApplicationIdHeader() throws Exception {
        AtomicReference<String> receivedAppId = new AtomicReference<>("");
        server1.createContext("/graphql/mypages", exchange -> {
            String header = exchange.getRequestHeaders().getFirst("APPLICATION_ID");
            if (header != null) {
                receivedAppId.set(header);
            }
            byte[] body = "{\"data\":{\"installation\":{\"systemHealthAlerts\":[]}}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server1.start();
        String url1 = "http://127.0.0.1:" + server1.getAddress().getPort();

        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        VerisureApiClient client = new VerisureApiClient(httpClient, cookieStore, List.of(url1));

        GraphQLResult result = client.executeMyPagesGraphQL(VerisureGraphQL.systemHealth("12345"));
        assertFalse(result.hasError());
        assertEquals("MyPages_Login", receivedAppId.get());
    }

    @Test
    void redactSensitiveJsonMasksPinsTokensAndPasswords() {
        String payload = "[{\"operationName\":\"DoorLock\",\"variables\":{\"giid\":\"12345\",\"deviceLabel\":\"AB12\",\"code\":\"987654\",\"nested\":{\"pin\":\"1122\",\"stepUpToken\":\"tok-abc\",\"password\":\"s3cr3t\"}}}]";
        String redacted = VerisureApiClient.redactSensitiveJson(payload);

        assertFalse(redacted.contains("987654"));
        assertFalse(redacted.contains("1122"));
        assertFalse(redacted.contains("tok-abc"));
        assertFalse(redacted.contains("s3cr3t"));
        assertTrue(redacted.contains("\"DoorLock\""));
        assertTrue(redacted.contains("\"giid\":\"12345\""));
        assertTrue(redacted.contains("\"code\":\"***\""));
        assertTrue(redacted.contains("\"pin\":\"***\""));
        assertTrue(redacted.contains("\"stepUpToken\":\"***\""));
        assertTrue(redacted.contains("\"password\":\"***\""));
    }

    @Test
    void redactSensitiveJsonHandlesNonJsonSafely() {
        String redacted = VerisureApiClient.redactSensitiveJson("<html>not json secret=1234</html>");
        assertFalse(redacted.contains("1234"));
        assertTrue(redacted.startsWith("[non-JSON payload,"));
    }

    @Test
    void isVerisureImageUrlOnlyMatchesHttpsVerisureHosts() {
        assertTrue(VerisureApiClient.isVerisureImageUrl("https://m-api02.verisure.com/media/123.jpg"));
        assertTrue(VerisureApiClient.isVerisureImageUrl("https://verisure.com/media/123.jpg"));
        assertFalse(VerisureApiClient.isVerisureImageUrl("http://m-api02.verisure.com/media/123.jpg"));
        assertFalse(VerisureApiClient.isVerisureImageUrl("https://verisure.com.evil.example/media/123.jpg"));
        assertFalse(VerisureApiClient
                .isVerisureImageUrl("https://verisure-z1-prod.s3.amazonaws.com/image.jpeg?Signature=x"));
    }

    @Test
    void downloadImageSendsCookiesToLoopbackMockAndRejectsUnauthorized() throws Exception {
        byte[] fakeJpeg = new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9 };
        AtomicReference<String> receivedCookie = new AtomicReference<>("");
        server1.createContext("/media/cam1.jpg", exchange -> {
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            receivedCookie.set(cookie != null ? cookie : "");
            if (cookie == null || !cookie.contains("vs-access=valid-token")) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "image/jpeg");
            exchange.sendResponseHeaders(200, fakeJpeg.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(fakeJpeg);
            }
        });
        server1.start();
        String url1 = "http://127.0.0.1:" + server1.getAddress().getPort();

        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        VerisureApiClient client = new VerisureApiClient(httpClient, cookieStore, List.of(url1));

        assertThrows(VerisureAuthException.class, () -> client.downloadImage(url1 + "/media/cam1.jpg"));

        cookieStore.setCookie(VerisureCookieStore.COOKIE_VS_ACCESS, "valid-token");
        ImagePayload payload = client.downloadImage(url1 + "/media/cam1.jpg");
        assertEquals("image/jpeg", payload.contentType());
        assertEquals(fakeJpeg.length, payload.data().length);
        assertTrue(receivedCookie.get().contains("vs-access=valid-token"));
    }

    @Test
    void downloadImageDoesNotSendCookiesToNonLoopbackProductionClient() throws Exception {
        byte[] fakeJpeg = new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9 };
        AtomicReference<String> receivedCookie = new AtomicReference<>("");
        server1.createContext("/s3/image.jpg", exchange -> {
            String cookie = exchange.getRequestHeaders().getFirst("Cookie");
            receivedCookie.set(cookie != null ? cookie : "");
            exchange.getResponseHeaders().add("Content-Type", "image/jpeg");
            exchange.sendResponseHeaders(200, fakeJpeg.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(fakeJpeg);
            }
        });
        server1.start();
        String s3LikeUrl = "http://127.0.0.1:" + server1.getAddress().getPort() + "/s3/image.jpg";

        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        cookieStore.setCookie(VerisureCookieStore.COOKIE_VS_ACCESS, "secret-token");
        VerisureApiClient prodClient = new VerisureApiClient(httpClient, cookieStore,
                List.of("https://automation01.verisure.com"));

        ImagePayload payload = prodClient.downloadImage(s3LikeUrl);
        assertEquals("image/jpeg", payload.contentType());
        assertEquals("", receivedCookie.get());
    }

    @Test
    void stripQueryStringMasksPreSignedUrlParameters() {
        assertEquals("https://s3.amazonaws.com/bucket/img.jpg?***", VerisureApiClient
                .stripQueryString("https://s3.amazonaws.com/bucket/img.jpg?X-Amz-Signature=secret123"));
        assertEquals("https://m-api02.verisure.com/media/1.png",
                VerisureApiClient.stripQueryString("https://m-api02.verisure.com/media/1.png"));
    }

    @Test
    void postAuthLoginChecksStepUpTokenBeforeStaleAccessToken() throws Exception {
        server1.createContext("/auth/login", exchange -> {
            byte[] body = "{\"stepUpToken\":\"stepup-123\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server1.start();
        String url1 = "http://127.0.0.1:" + server1.getAddress().getPort();

        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        cookieStore.setCookie(VerisureCookieStore.COOKIE_VS_ACCESS, "stale-access");
        VerisureApiClient client = new VerisureApiClient(httpClient, cookieStore, List.of(url1));

        var result = client.postAuthLogin("user@example.com", "secret");
        assertFalse(result.authenticated());
        assertTrue(result.stepUpRequired());
        assertEquals("stepup-123", result.stepUpToken());
    }

    @Test
    void batchGraphQLIsolatesAut00002OnOptionalOperations() throws Exception {
        server1.createContext("/graphql", exchange -> {
            byte[] body = ("[{\"data\":{\"installation\":{\"armState\":{\"statusType\":\"DISARMED\"}}}},"
                    + "{\"errors\":[{\"message\":\"Forbidden\",\"data\":{\"errorCode\":\"AUT_00002\"}}]}]")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server1.start();
        String url1 = "http://127.0.0.1:" + server1.getAddress().getPort();

        VerisureCookieStore cookieStore = new VerisureCookieStore(new InMemoryStorage(), "verisure:bridge:1",
                "user@example.com");
        VerisureApiClient client = new VerisureApiClient(httpClient, cookieStore, List.of(url1));

        List<GraphQLResult> results = client
                .executeGraphQL(List.of(VerisureGraphQL.armState("12345"), VerisureGraphQL.mice("12345")));
        assertEquals(2, results.size());
        assertFalse(results.get(0).hasError());
        assertTrue(results.get(1).hasError());
        assertEquals("AUT_00002", results.get(1).errorCode());
    }
}
