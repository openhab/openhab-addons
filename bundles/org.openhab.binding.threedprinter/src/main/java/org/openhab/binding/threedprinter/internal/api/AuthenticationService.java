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

import static org.openhab.binding.threedprinter.internal.api.dto.MoonrakerJson.*;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.threedprinter.internal.api.MoonrakerRestClient.Failure;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.ApiKeyConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.AuthenticationConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.CredentialsConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.JwtConfiguration;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Manages the authentication mode and the lifetime of Moonraker access tokens.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class AuthenticationService {
    private final Object authenticationLock = new Object();
    private final MoonrakerRestClient rest;
    private final AuthenticationConfiguration configuration;
    private final Clock clock;
    private @Nullable String token;
    private @Nullable String refreshToken;

    public AuthenticationService(MoonrakerRestClient rest, AuthenticationConfiguration configuration, Clock clock) {
        this.rest = rest;
        this.configuration = configuration;
        this.clock = clock;
        if (configuration instanceof JwtConfiguration jwt) {
            token = jwt.jwt();
            refreshToken = jwt.refreshToken();
        }
    }

    Map<String, String> headers() {
        synchronized (authenticationLock) {
            if (configuration instanceof ApiKeyConfiguration key) {
                return Map.of("X-Api-Key", key.apiKey());
            }
            String access = token;
            if (access != null && expiresSoon(access)) {
                renew();
                access = token;
            } else if (access == null && configuration instanceof CredentialsConfiguration credentials) {
                login(credentials);
                access = token;
            }
            return access == null ? Map.of() : Map.of("Authorization", "Bearer " + access);
        }
    }

    void rejected(Map<String, String> rejectedHeaders) {
        synchronized (authenticationLock) {
            if (!(configuration instanceof JwtConfiguration || configuration instanceof CredentialsConfiguration)) {
                throw new Failure(401, "Moonraker authentication failed");
            }
            String access = token;
            if (access != null && ("Bearer " + access).equals(rejectedHeaders.get("Authorization"))) {
                renew();
            }
        }
    }

    private void renew() {
        String refresh = refreshToken;
        if (refresh != null) {
            JsonObject body = new JsonObject();
            body.addProperty("refresh_token", refresh);
            try {
                updateTokens(object(rest.request("/access/refresh_jwt", Map.of(), body, Map.of())));
                return;
            } catch (Failure e) {
                if (!(configuration instanceof CredentialsConfiguration)
                        || (e.status() != 400 && e.status() != 401 && e.status() != 403)) {
                    throw e;
                }
            }
        }
        if (configuration instanceof CredentialsConfiguration credentials) {
            login(credentials);
        } else {
            throw new Failure(401, "Moonraker access token expired");
        }
    }

    private void login(CredentialsConfiguration credentials) {
        JsonObject body = new JsonObject();
        body.addProperty("username", credentials.username());
        body.addProperty("password", credentials.password());
        updateTokens(object(rest.request("/access/login", Map.of(), body, Map.of())));
    }

    private void updateTokens(JsonObject response) {
        String access = string(response, "token");
        if (access == null || access.isBlank()) {
            throw new Failure(401, "Moonraker returned no access token");
        }
        token = access;
        String refresh = string(response, "refresh_token");
        if (refresh != null && !refresh.isBlank()) {
            refreshToken = refresh;
        }
    }

    private boolean expiresSoon(String access) {
        String[] parts = access.split("\\.");
        if (parts.length != 3) {
            return false;
        }
        try {
            String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            Double expiration = number(object(JsonParser.parseString(payload)), "exp");
            return expiration != null && expiration <= clock.instant().getEpochSecond() + 15;
        } catch (IllegalArgumentException | JsonParseException e) {
            return false;
        }
    }
}
