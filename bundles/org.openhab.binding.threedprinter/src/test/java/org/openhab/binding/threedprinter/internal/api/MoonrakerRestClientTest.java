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
package org.openhab.binding.threedprinter.internal.api;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.HttpResponseException;
import org.eclipse.jetty.client.Request;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.threedprinter.internal.api.MoonrakerRestClient.Failure;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.ConnectionConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.TrustedConfiguration;

import com.google.gson.JsonObject;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class MoonrakerRestClientTest {
    private final HttpClient client = mock(HttpClient.class);
    private final Request request = mock(Request.class, RETURNS_SELF);
    private final ContentResponse response = mock(ContentResponse.class);
    private final MoonrakerRestClient rest = new MoonrakerRestClient(client,
            new ConnectionConfiguration(URI.create("https://printer:8443/moonraker"), Duration.ofSeconds(10)));

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"klippy_connected\":\"true\",\"klippy_state\":\"ready\"}", "{\"objects\":[42]}",
            "{\"eventtime\":\"2\",\"status\":{}}", "{\"eventtime\":2,\"status\":null}" })
    void rejectsMalformedMandatoryResponses(String result) throws Exception {
        var api = apiReturning(result);
        assertThrows(Failure.class, api::serverInfo);
        assertThrows(Failure.class, api::objects);
        assertThrows(Failure.class, () -> api.query(Map.of("toolhead", "position")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "null", "false", "{}", "\"OK\"", "0" })
    void rejectsInvalidAcknowledgementsWithoutReplaying(String result) throws Exception {
        var api = apiReturning(result);
        assertThrows(Failure.class, () -> api.start("cube.gcode"));
        assertThrows(Failure.class, () -> api.printControl("cancel"));
        assertThrows(Failure.class, () -> api.gcode("M220 S100"));
        verify(request, times(3)).send();
    }

    @ParameterizedTest
    @ValueSource(strings = { "https://other:8443/moonraker/server/files/camera/frame.gif",
            "http://printer:8443/moonraker/server/files/camera/frame.gif",
            "https://printer:8444/moonraker/server/files/camera/frame.gif",
            "https://user@printer:8443/moonraker/server/files/camera/frame.gif",
            "https://printer:8443/server/files/camera/frame.gif",
            "https://printer:8443/moonraker/server/files/../../camera/frame.gif",
            "https://printer:8443/moonraker/server/files/%2e%2e%2fcamera/frame.gif" })
    void limitsSnapshotCredentialsToMoonrakerFiles(String url) {
        assertFalse(rest.isMoonrakerFile(URI.create(url)));
    }

    @ParameterizedTest
    @CsvSource({ "https://printer, https://PRINTER:443", "https://printer:443, https://printer",
            "http://printer, http://printer:80", "http://printer:80, http://printer" })
    void acceptsExplicitAndImplicitDefaultPortsForMoonrakerFiles(String origin, String snapshotOrigin) {
        try (var defaultPortRest = new MoonrakerRestClient(client,
                new ConnectionConfiguration(URI.create(origin + "/moonraker"), Duration.ofSeconds(10)))) {
            assertTrue(defaultPortRest
                    .isMoonrakerFile(URI.create(snapshotOrigin + "/moonraker/server/files/camera/frame.gif")));
        }
    }

    private MoonrakerApi apiReturning(String result) throws Exception {
        when(client.newRequest(any(URI.class))).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"result\":" + result + "}");
        return new MoonrakerApi(rest, new AuthenticationService(rest, new TrustedConfiguration(), Clock.systemUTC()));
    }

    @Test
    void preservesHttpStatusWhenJettyRejectsAResponseWithoutAnAuthenticationChallenge() throws Exception {
        when(client.newRequest(any(URI.class))).thenReturn(request);
        when(response.getStatus()).thenReturn(401);
        when(request.send())
                .thenThrow(new ExecutionException(new HttpResponseException("Missing challenge", response)));
        assertEquals(401,
                assertThrows(Failure.class, () -> rest.request("/server/info", Map.of(), null, Map.of())).status());
    }

    @Test
    void buildsEncodedGetAndParsesResult() throws Exception {
        when(client.newRequest(any(URI.class))).thenReturn(request);
        when(request.send()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.getContentAsString()).thenReturn("{\"result\":{\"size\":123}}");
        assertEquals(123,
                rest.request("/server/files/metadata", Map.of("filename", "test/fün + #.gcode"), null, Map.of())
                        .getAsJsonObject().get("size").getAsInt());
        verify(client).newRequest(URI.create(
                "https://printer:8443/moonraker/server/files/metadata?filename=test%2Ff%C3%BCn%20%2B%20%23.gcode"));
        verify(request).method("GET");
        verify(request).followRedirects(false);
        verify(request).timeout(10000, TimeUnit.MILLISECONDS);
    }

    @Test
    void postsJsonAndHandlesHttpErrorsTimeoutsAndMalformedResponses() throws Exception {
        when(client.newRequest(any(URI.class))).thenReturn(request);
        when(request.send()).thenReturn(response, response).thenThrow(new TimeoutException());
        when(response.getStatus()).thenReturn(401, 200);
        when(response.getContentAsString()).thenReturn("broken response");
        assertEquals(401, assertThrows(Failure.class,
                () -> rest.request("/printer/gcode/script", Map.of(), new JsonObject(), Map.of())).status());
        verify(request).method("POST");
        verify(request).body(any());
        assertThrows(Failure.class, () -> rest.request("/server/info", Map.of(), null, Map.of()));
        assertThrows(Failure.class, () -> rest.request("/server/info", Map.of(), null, Map.of()));
    }
}
