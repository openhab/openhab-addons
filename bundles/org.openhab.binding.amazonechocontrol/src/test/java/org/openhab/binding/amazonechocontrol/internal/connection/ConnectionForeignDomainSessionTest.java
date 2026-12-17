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
package org.openhab.binding.amazonechocontrol.internal.connection;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.BufferingResponseListener;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.Response;
import org.eclipse.jetty.client.Result;
import org.eclipse.jetty.http.HttpCookie;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.io.Content;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.openhab.binding.amazonechocontrol.internal.ConnectionException;

import com.google.gson.Gson;

/**
 * The {@link ConnectionForeignDomainSessionTest} checks that a session whose retail domain differs from the domain
 * of the API host - an amazon.de account talking to eu-api-alexa.amazon.com - keeps working: the API host's cookies
 * are refreshed on renewal, and a fresh login is not verified against the hosts of the stored session.
 *
 * @author Jens Erat - Initial contribution
 */
@NonNullByDefault
@Timeout(10)
public class ConnectionForeignDomainSessionTest {
    private static final String API_HOST = "eu-api-alexa.amazon.com";
    private static final String CUSTOMER_STATUS_PATH = "/api/customer-status";
    private static final String AT_MAIN = "at-main";
    private static final String EXCHANGE_TOKEN_URI = "www.amazon.com/ap/exchangetoken";
    private static final String RETAIL_EXCHANGE_TOKEN_URI = "www.amazon.de/ap/exchangetoken";

    private static final String REGISTERED_AS_APP = "{\"response\":{\"success\":{\"tokens\":{\"bearer\":"
            + "{\"access_token\":\"token\",\"refresh_token\":\"refresh\"}}}}}";
    private static final String USERS_ME = "{\"marketPlaceDomainName\":\"https://www.amazon.de\"}";
    private static final String ENDPOINTS = "{\"retailDomain\":\"amazon.de\",\"retailUrl\":\"https://www.amazon.de\","
            + "\"websiteApiUrl\":\"https://eu-api-alexa.amazon.com\"}";

    private final Map<String, Request> requestsByUri = new ConcurrentHashMap<>();
    private final Map<String, List<HttpCookie>> sentCookiesByUri = new ConcurrentHashMap<>();
    private final Map<String, String> requestBodies = new ConcurrentHashMap<>();
    private final Map<String, Integer> requestCounts = new ConcurrentHashMap<>();
    private final Set<String> failingUris = new HashSet<>();
    private long tokenExpiresIn = 3600;
    private @NonNullByDefault({}) Connection connection;

    @BeforeEach
    @SuppressWarnings("null")
    public void setUp() {
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.newRequest(any(URI.class))).thenAnswer(invocation -> {
            URI uri = invocation.getArgument(0);
            String key = hostAndPath(uri);
            Request request = requestsByUri.computeIfAbsent(key, k -> answeringRequest(uri));
            // the request mock is reused for a URI, but its cookies belong to the current request only
            sentCookiesByUri.get(key).clear();
            return request;
        });
        connection = new Connection(null, new Gson(), httpClient);
    }

    @AfterEach
    public void tearDown() {
        connection.logout(false);
    }

    @Test
    public void renewalRefreshesTheCookiesOfTheApiHost() throws ConnectionException {
        connection.getLoginData()
                .deserialize(storedSession("amazon.de", "https://www.amazon.de", "https://eu-api-alexa.amazon.com"));

        connection.renewTokens();

        assertThat(requestBodies, hasKey(EXCHANGE_TOKEN_URI));
        assertThat(requestBodies.get(EXCHANGE_TOKEN_URI), containsString("domain=.amazon.com"));
    }

    @Test
    public void renewalRefreshesTheRetailCookiesAsWell() throws ConnectionException {
        connection.getLoginData()
                .deserialize(storedSession("amazon.de", "https://www.amazon.de", "https://eu-api-alexa.amazon.com"));

        connection.renewTokens();

        assertThat(requestBodies, hasKey(RETAIL_EXCHANGE_TOKEN_URI));
        assertThat(requestBodies.get(RETAIL_EXCHANGE_TOKEN_URI), containsString("domain=.amazon.de"));
    }

    @Test
    public void aFailedRetailExchangeDoesNotEndTheRenewal() throws ConnectionException {
        failingUris.add(RETAIL_EXCHANGE_TOKEN_URI);
        connection.getLoginData()
                .deserialize(storedSession("amazon.de", "https://www.amazon.de", "https://eu-api-alexa.amazon.com"));

        connection.renewTokens();

        assertThat(requestBodies, hasKey(RETAIL_EXCHANGE_TOKEN_URI));
    }

    @Test
    public void aFailedRetailExchangeKeepsTheRenewalInterval() throws ConnectionException {
        failingUris.add(RETAIL_EXCHANGE_TOKEN_URI);
        // The defect only shows on the next renewal, so let the access token expire immediately to reach it.
        tokenExpiresIn = 0;
        connection.getLoginData()
                .deserialize(storedSession("amazon.de", "https://www.amazon.de", "https://eu-api-alexa.amazon.com"));

        connection.renewTokens();
        // The failed retail exchange must not cause the API host cookies to be exchanged again.
        connection.renewTokens();

        assertThat(requestCount(EXCHANGE_TOKEN_URI), is(1));
    }

    @Test
    public void aFailedVerificationKeepsTheRenewalDue() {
        failingUris.add(API_HOST + CUSTOMER_STATUS_PATH);
        tokenExpiresIn = 0;
        connection.getLoginData()
                .deserialize(storedSession("amazon.de", "https://www.amazon.de", "https://eu-api-alexa.amazon.com"));

        // Both renewals have to repeat the exchange: a failed verification must not postpone it.
        assertThrows(ConnectionException.class, connection::renewTokens);
        assertThrows(ConnectionException.class, connection::renewTokens);

        assertThat(requestCount(EXCHANGE_TOKEN_URI), is(2));
    }

    @Test
    public void aMarketplaceChangeExchangesAtTheNewRetailHost() throws ConnectionException {
        // the retail domain changed, but the stored retail URL still points to the previous marketplace
        connection.getLoginData()
                .deserialize(storedSession("amazon.fr", "https://www.amazon.de", "https://eu-api-alexa.amazon.com"));

        connection.renewTokens();

        assertThat(requestBodies, hasKey("www.amazon.fr/ap/exchangetoken"));
        assertThat(requestBodies.get("www.amazon.fr/ap/exchangetoken"), containsString("domain=.amazon.fr"));
    }

    @Test
    public void renewalOfAnAmazonComAccountExchangesOnce() throws ConnectionException {
        connection.getLoginData()
                .deserialize(storedSession("amazon.com", "https://www.amazon.com", "https://alexa.amazon.com"));

        connection.renewTokens();

        assertThat(requestBodies.keySet(), hasItem(EXCHANGE_TOKEN_URI));
        assertThat(requestBodies.keySet(), not(hasItem(RETAIL_EXCHANGE_TOKEN_URI)));
    }

    @Test
    public void loginAfterAForeignDomainSessionStartsAtTheSignInHost() throws ConnectionException {
        connection.getLoginData()
                .deserialize(storedSession("amazon.de", "https://www.amazon.de", "https://eu-api-alexa.amazon.com"));
        // the servlet starts a login by clearing the session, which keeps the stored retail domain
        connection.getLoginPage(Map.of());

        assertTrue(connection.registerConnectionAsApp(null, "access-token"));

        assertThat(requestBodies.get(EXCHANGE_TOKEN_URI), containsString("domain=.amazon.com"));
        assertThat(connection.getLoginData().getRetailDomain(), is("amazon.de"));
        assertThat(connection.getLoginData().getWebsiteApiUrl(), is("https://eu-api-alexa.amazon.com"));
    }

    @SuppressWarnings("null")
    private Request answeringRequest(URI uri) {
        Request request = mock(Request.class, RETURNS_SELF);
        when(request.getURI()).thenReturn(uri);
        List<HttpCookie> sentCookies = Objects
                .requireNonNull(sentCookiesByUri.computeIfAbsent(hostAndPath(uri), key -> new ArrayList<>()));
        doAnswer(invocation -> {
            sentCookies.add(invocation.getArgument(0));
            return request;
        }).when(request).cookie(any());
        doAnswer(invocation -> {
            requestBodies.put(hostAndPath(uri), asString(invocation.getArgument(0)));
            return request;
        }).when(request).body(any());
        doAnswer(invocation -> {
            requestCounts.merge(hostAndPath(uri), 1, Integer::sum);
            BufferingResponseListener listener = invocation.getArgument(0);
            Answer answer = answerFor(uri, sentCookies);
            Response response = response(request, answer.status());
            listener.onHeaders(response);
            // Jetty 12 only buffers content passed as a chunk
            listener.onContent(response,
                    Content.Chunk.from(ByteBuffer.wrap(answer.body().getBytes(StandardCharsets.UTF_8)), true), () -> {
                    });
            listener.onComplete(resultOf(response));
            return null;
        }).when(request).send(any(Response.CompleteListener.class));
        return request;
    }

    private Answer answerFor(URI uri, List<HttpCookie> sentCookies) {
        if (failingUris.contains(hostAndPath(uri))) {
            // a throttled request fails fast, a 400 would be retried three times with a two second delay each
            return new Answer(429, "{\"message\":\"Too Many Requests\"}");
        }
        if (API_HOST.equals(uri.getHost()) && CUSTOMER_STATUS_PATH.equals(uri.getPath())
                && sentCookies.stream().noneMatch(cookie -> AT_MAIN.equals(cookie.getName()))) {
            return new Answer(400, "{\"message\":\"Bad Request\"}");
        }
        return switch (hostAndPath(uri)) {
            case EXCHANGE_TOKEN_URI -> new Answer(200, exchangeResponse(".amazon.com", AT_MAIN));
            case RETAIL_EXCHANGE_TOKEN_URI -> new Answer(200, exchangeResponse(".amazon.de", "at-acbde"));
            case "www.amazon.fr/ap/exchangetoken" -> new Answer(200, exchangeResponse(".amazon.fr", "at-acbfr"));
            case "api.amazon.com/auth/token" -> new Answer(200, nextToken());
            case "api.amazon.com/auth/register" -> new Answer(200, REGISTERED_AS_APP);
            case "alexa.amazon.com/api/users/me" -> new Answer(200, USERS_ME);
            case "alexa.amazon.com/api/endpoints" -> new Answer(200, ENDPOINTS);
            default -> new Answer(200, "{}");
        };
    }

    private String nextToken() {
        return "{\"access_token\":\"token\",\"expires_in\":" + tokenExpiresIn + "}";
    }

    private int requestCount(String uri) {
        return requestCounts.getOrDefault(uri, 0);
    }

    private static String exchangeResponse(String cookieDomain, String cookieName) {
        return "{\"response\":{\"tokens\":{\"cookies\":{\"" + cookieDomain + "\":[{\"Name\":\"" + cookieName
                + "\",\"Value\":\"fresh\",\"Path\":\"/\",\"Secure\":\"true\",\"HttpOnly\":\"true\"}]}}}}";
    }

    @SuppressWarnings("null")
    private static Response response(Request request, int status) {
        HttpFields.Mutable headers = HttpFields.build();
        headers.add("Content-Type", "application/json");
        Response response = mock(Response.class);
        when(response.getRequest()).thenReturn(request);
        when(response.getStatus()).thenReturn(status);
        when(response.getHeaders()).thenReturn(headers);
        when(response.getReason()).thenReturn(status == 200 ? "OK" : "Bad Request");
        return response;
    }

    @SuppressWarnings("null")
    private static Result resultOf(Response response) {
        Result result = mock(Result.class);
        when(result.getResponse()).thenReturn(response);
        return result;
    }

    private static String asString(Request.Content content) {
        try {
            return Content.Source.asString(content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String hostAndPath(URI uri) {
        return uri.getHost() + uri.getPath();
    }

    private static String storedSession(String retailDomain, String retailUrl, String websiteApiUrl) {
        return String.join("\n", "8", "frc", "0123456789ABCDEF0123456789ABCDEF", "stored-device-id", "refresh-token",
                retailDomain, retailUrl, websiteApiUrl, "device-name", "customer-id", "1234567890", "0") + "\n";
    }

    private record Answer(int status, String body) {
    }
}
