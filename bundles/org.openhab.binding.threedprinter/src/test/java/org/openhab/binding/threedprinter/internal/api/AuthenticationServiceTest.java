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

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.openhab.binding.threedprinter.internal.api.MoonrakerRestClient.Failure;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.ApiKeyConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.CredentialsConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.JwtConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.TrustedConfiguration;

import com.google.gson.JsonObject;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class AuthenticationServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(100), ZoneOffset.UTC);

    @Test
    void suppliesApiKeyAndTrustedHeaders() {
        var rest = mock(MoonrakerRestClient.class);
        assertEquals(Map.of("X-Api-Key", "key"),
                new AuthenticationService(rest, new ApiKeyConfiguration("key"), CLOCK).headers());
        assertTrue(new AuthenticationService(rest, new TrustedConfiguration(), CLOCK).headers().isEmpty());
        verifyNoInteractions(rest);
    }

    @Test
    void renewsExpiredConfiguredToken() {
        var rest = mock(MoonrakerRestClient.class);
        when(rest.request(eq("/access/refresh_jwt"), eq(Map.of()), any(JsonObject.class), eq(Map.of())))
                .thenAnswer(call -> {
                    JsonObject body = call.getArgument(2);
                    assertEquals("refresh", body.get("refresh_token").getAsString());
                    return tokens("renewed", null);
                });
        String payload = Base64.getUrlEncoder().encodeToString("{\"exp\":90}".getBytes(StandardCharsets.UTF_8));
        var service = new AuthenticationService(rest, new JwtConfiguration("head." + payload + ".signature", "refresh"),
                CLOCK);
        assertEquals("Bearer renewed", service.headers().get("Authorization"));
    }

    @Test
    void reauthenticatesWhenRefreshTokenIsRejected() {
        var rest = mock(MoonrakerRestClient.class);
        when(rest.request(eq("/access/login"), eq(Map.of()), any(JsonObject.class), eq(Map.of())))
                .thenReturn(tokens("first", "expired"), tokens("second", "refresh"));
        when(rest.request(eq("/access/refresh_jwt"), eq(Map.of()), any(JsonObject.class), eq(Map.of())))
                .thenThrow(new Failure(401, "Rejected"));
        var service = new AuthenticationService(rest, new CredentialsConfiguration("user", "password"), CLOCK);
        var previous = service.headers();
        assertEquals("Bearer first", previous.get("Authorization"));
        service.rejected(previous);
        assertEquals("Bearer second", service.headers().get("Authorization"));
        verify(rest, times(2)).request(eq("/access/login"), eq(Map.of()), any(JsonObject.class), eq(Map.of()));
    }

    @Test
    void rejectsInvalidCredentialsAndDoesNotReplayFailedCommands() {
        var rest = mock(MoonrakerRestClient.class);
        var invalid = new AuthenticationService(rest, new CredentialsConfiguration("user", "invalid"), CLOCK);
        when(rest.request(eq("/access/login"), eq(Map.of()), any(JsonObject.class), eq(Map.of())))
                .thenThrow(new Failure(401, "Rejected"));
        assertEquals(401, assertThrows(Failure.class, invalid::headers).status());

        var trusted = new AuthenticationService(rest, new TrustedConfiguration(), CLOCK);
        when(rest.request(eq("/printer/print/pause"), eq(Map.of()), any(JsonObject.class), eq(Map.of())))
                .thenThrow(new Failure(0, "Connection lost"));
        assertThrows(Failure.class, () -> new MoonrakerApi(rest, trusted).printControl("pause"));
        verify(rest, times(1)).request(eq("/printer/print/pause"), eq(Map.of()), any(JsonObject.class), eq(Map.of()));
    }

    private static JsonObject tokens(String access, String refresh) {
        var response = new JsonObject();
        response.addProperty("token", access);
        if (refresh != null) {
            response.addProperty("refresh_token", refresh);
        }
        return response;
    }
}
