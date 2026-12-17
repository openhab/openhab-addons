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
package org.openhab.binding.pihole.internal.rest;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import java.net.ConnectException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import javax.net.ssl.SSLHandshakeException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.pihole.internal.PiHoleException;

import com.google.gson.Gson;

/**
 * Answers are modelled on those of real Pi-hole v6 servers.
 *
 * @author Erik De Boeck - Initial contribution
 */
@NonNullByDefault
public class JettyAdminServiceV6Test {
    private static final URI AUTH_URI = URI.create("http://192.168.1.2/api/auth");
    private static final String VALID_SESSION = """
            {"session":{"valid":true,"totp":false,"sid":"abc","csrf":"def","validity":1800,"message":"app-password correct"},"took":0.5}""";
    private static final String NO_LOGIN_NEEDED = """
            {"session":{"valid":true,"totp":false,"sid":null,"validity":-1,"message":"no password set"},"took":0.1}""";
    private static final String WRONG_TOKEN = """
            {"session":{"valid":false,"totp":false,"sid":null,"validity":-1,"message":"password incorrect"},"took":0.5}""";
    private static final String UNAUTHORIZED = """
            {"error":{"key":"unauthorized","message":"Unauthorized","hint":null},"took":0.1}""";

    private final HttpClient client = mock(HttpClient.class);
    private final Request authRequest = mock(Request.class, RETURNS_SELF);
    private final Request apiRequest = mock(Request.class, RETURNS_SELF);
    private final JettyAdminServiceV6 service = new JettyAdminServiceV6("token", URI.create("http://192.168.1.2"),
            client, new Gson(), Duration.ofMinutes(5));

    @BeforeEach
    public void setUp() {
        given(client.newRequest(any(URI.class))).willReturn(apiRequest);
        given(client.newRequest(AUTH_URI)).willReturn(authRequest);
        given(authRequest.getURI()).willReturn(AUTH_URI);
        given(apiRequest.getURI()).willReturn(URI.create("http://192.168.1.2/api/dns/blocking"));
    }

    @Test
    public void wrongTokenShowsPiHolesMessage() throws Exception {
        var answer = response(401, "application/json", WRONG_TOKEN, authRequest);
        given(authRequest.send()).willReturn(answer);

        assertStatus("@text/handler.comm.unauthorized", "password incorrect");
    }

    @Test
    public void htmlErrorPageMeansNotPiHole() throws Exception {
        var answer = response(404, "text/html", "<html><body>Not Found</body></html>", authRequest);
        given(authRequest.send()).willReturn(answer);

        assertStatus("@text/handler.comm.notPihole", "http://192.168.1.2");
    }

    @Test
    public void htmlPageWithStatus200MeansNotPiHole() throws Exception {
        var answer = response(200, "text/html", "<!DOCTYPE html><html></html>", authRequest);
        given(authRequest.send()).willReturn(answer);

        assertStatus("@text/handler.comm.notPihole", "http://192.168.1.2");
    }

    @Test
    public void untrustedCertificate() throws Exception {
        given(authRequest.send())
                .willThrow(new ExecutionException(new SSLHandshakeException("PKIX path building failed")));

        assertStatus("@text/handler.comm.untrustedCertificate", "http://192.168.1.2");
    }

    @Test
    public void refusedConnection() throws Exception {
        given(authRequest.send()).willThrow(new ExecutionException(new ConnectException("Connection refused")));

        assertStatus("@text/handler.comm.refused", "http://192.168.1.2");
    }

    @Test
    public void noLoginNeededLogsInOnceAndSendsNoSid() throws Exception {
        var authAnswer = response(200, "application/json", NO_LOGIN_NEEDED, authRequest);
        given(authRequest.send()).willReturn(authAnswer);
        var apiAnswer = response(200, "application/json", "{}", apiRequest);
        given(apiRequest.send()).willReturn(apiAnswer);

        service.enableBlocking();
        service.enableBlocking();

        verify(authRequest, times(1)).send();
        assertThat(sentHeaders(apiRequest)).hasSize(2)
                .allSatisfy(fields -> assertThat(fields.contains("sid")).isFalse());
    }

    @Test
    public void rejectedSessionLogsInAgainOnce() throws Exception {
        var authAnswer = response(200, "application/json", VALID_SESSION, authRequest);
        given(authRequest.send()).willReturn(authAnswer);
        var ok = response(200, "application/json", "{}", apiRequest);
        var unauthorized = response(401, "application/json", UNAUTHORIZED, apiRequest);
        given(apiRequest.send()).willReturn(ok, unauthorized, ok);

        service.enableBlocking();
        service.enableBlocking();

        verify(authRequest, times(2)).send();
        verify(apiRequest, times(3)).send();
    }

    private void assertStatus(String textKey, String argument) {
        assertThatThrownBy(service::enableBlocking).isInstanceOfSatisfying(PiHoleException.class,
                e -> assertThat(e.statusDescription()).startsWith(textKey).contains(argument));
    }

    private static ContentResponse response(int status, String mediaType, String content, Request request) {
        ContentResponse response = mock(ContentResponse.class);
        given(response.getStatus()).willReturn(status);
        given(response.getMediaType()).willReturn(mediaType);
        given(response.getContentAsString()).willReturn(content);
        given(response.getRequest()).willReturn(request);
        return response;
    }

    @SuppressWarnings({ "unchecked", "null" }) // ArgumentCaptor has no null annotations
    private static List<HttpFields> sentHeaders(Request request) {
        ArgumentCaptor<Consumer<HttpFields.Mutable>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(request, atLeastOnce()).headers(captor.capture());
        return captor.getAllValues().stream().map(consumer -> {
            HttpFields.Mutable fields = HttpFields.build();
            consumer.accept(fields);
            return (HttpFields) fields;
        }).toList();
    }
}
