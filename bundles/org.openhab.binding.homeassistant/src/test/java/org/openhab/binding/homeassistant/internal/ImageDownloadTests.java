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
package org.openhab.binding.homeassistant.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpHeader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.library.types.RawType;

/**
 * Tests the origin policy for MQTT image downloads.
 *
 * @author Cody Cutrer - Initial contribution
 */
@NonNullByDefault
class ImageDownloadTests {
    private static final URI INITIAL_URL = URI.create("https://camera.example/photo");
    private final HttpClientFactory clientFactory = mock(HttpClientFactory.class);
    private final HttpClient client = mock(HttpClient.class);

    @ParameterizedTest
    @ValueSource(strings = { "http://camera.example/photo", "https://camera.example:8443/photo",
            "https://camera.example.other/photo", "https://user@camera.example/photo", "file:///photo" })
    void rejectsUnlistedOriginBeforeMakingRequest(String url) {
        var imageDownload = new ImageDownload(clientFactory, List.of("https://camera.example"));
        assertNull(imageDownload.download(URI.create(url)));
        verifyNoInteractions(clientFactory);
    }

    @ParameterizedTest
    @ValueSource(strings = { "camera.example", "https://user@camera.example", "https://camera.example/photo",
            "https://camera.example?key=value", "https://camera.example#tag", "https://camera.example:65536" })
    void rejectsInvalidConfiguredOrigin(String origin) {
        assertThrows(IllegalArgumentException.class, () -> new ImageDownload(clientFactory, List.of(origin)));
    }

    @Test
    void permitsRelativeRedirectAndNormalizesDefaultPort() throws Exception {
        var imageDownload = new ImageDownload(clientFactory, List.of("https://CAMERA.example:443/"));
        when(clientFactory.getCommonHttpClient()).thenReturn(client);
        Request initial = respond(INITIAL_URL, redirectTo("/snapshot"));
        ContentResponse image = mock(ContentResponse.class);
        byte[] content = { 1, 2, 3 };
        when(image.getStatus()).thenReturn(200);
        when(image.getContent()).thenReturn(content);
        when(image.getMediaType()).thenReturn("image/png");
        Request redirected = respond(INITIAL_URL.resolve("/snapshot"), image);

        assertEquals(new RawType(content, "image/png"), imageDownload.download(INITIAL_URL));
        verify(initial).followRedirects(false);
        verify(redirected).followRedirects(false);
    }

    @Test
    void rejectsRedirectBeforeRequestingUnlistedHost() throws Exception {
        var imageDownload = new ImageDownload(clientFactory, List.of("https://camera.example"));
        when(clientFactory.getCommonHttpClient()).thenReturn(client);
        Request initial = respond(INITIAL_URL, redirectTo("//other.example/snapshot"));

        assertNull(imageDownload.download(INITIAL_URL));
        verify(initial).followRedirects(false);
        verify(client).newRequest(INITIAL_URL);
        verifyNoMoreInteractions(client);
    }

    private Request respond(URI url, ContentResponse response) throws Exception {
        Request request = mock(Request.class, RETURNS_SELF);
        when(client.newRequest(url)).thenReturn(request);
        when(request.send()).thenReturn(response);
        return request;
    }

    private static ContentResponse redirectTo(String location) {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(302);
        when(response.getHeaders()).thenReturn(HttpFields.build().put(HttpHeader.LOCATION, location));
        return response;
    }
}
