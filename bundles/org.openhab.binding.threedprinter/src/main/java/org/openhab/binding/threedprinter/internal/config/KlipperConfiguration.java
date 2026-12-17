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
package org.openhab.binding.threedprinter.internal.config;

import java.io.Serial;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Maps openHAB's flat Thing configuration into validated configuration groups.
 *
 * @author Scott Hanson - Initial Klipper support
 * @author Martin Grześlowski - Moonraker WebSocket support and extended Klipper integration
 */
@NonNullByDefault
public class KlipperConfiguration {
    public @Nullable String url;
    public @Nullable String hostname;
    public int port = 7125;
    public int timeout = 10;
    public @Nullable String apiKey;
    public @Nullable String jwt;
    public @Nullable String refreshToken;
    public @Nullable String username;
    public @Nullable String password;
    public int refreshInterval = 30;
    public int reconnectInterval = 10;
    public int reconnectMaxInterval = 300;
    public int maxPendingCommands = 32;

    public record ConnectionConfiguration(URI url, Duration timeout) {
        public URI endpoint(String path) {
            return URI.create(url.toASCIIString() + path);
        }

        public URI webSocketUrl() {
            String http = endpoint("/websocket").toASCIIString();
            return URI.create((url.getScheme().equals("https") ? "wss" : "ws") + http.substring(http.indexOf(':')));
        }
    }

    public sealed interface AuthenticationConfiguration
            permits TrustedConfiguration, ApiKeyConfiguration, JwtConfiguration, CredentialsConfiguration {
    }

    public record TrustedConfiguration() implements AuthenticationConfiguration {
    }

    public record ApiKeyConfiguration(String apiKey) implements AuthenticationConfiguration {
        @Override
        public String toString() {
            return "ApiKeyConfiguration";
        }
    }

    public record JwtConfiguration(String jwt, @Nullable String refreshToken) implements AuthenticationConfiguration {
        @Override
        public String toString() {
            return "JwtConfiguration";
        }
    }

    public record CredentialsConfiguration(String username, String password) implements AuthenticationConfiguration {
        @Override
        public String toString() {
            return "CredentialsConfiguration";
        }
    }

    public record SynchronizationConfiguration(Duration refreshInterval, Duration reconnectInterval,
            Duration reconnectMaxInterval) {
    }

    public record CommandConfiguration(int maxPendingCommands) {
    }

    public record Groups(ConnectionConfiguration connection, AuthenticationConfiguration authentication,
            SynchronizationConfiguration synchronization, CommandConfiguration commands) {
    }

    public static final class InvalidConfiguration extends IllegalArgumentException {
        @Serial
        private static final long serialVersionUID = 1L;

        InvalidConfiguration(String statusMessage) {
            super(statusMessage);
        }
    }

    public Groups validate() {
        String configuredUrl = nonBlank(url);
        URI endpoint = configuredUrl == null ? legacyEndpoint() : parseUrl(configuredUrl);
        if (timeout <= 0 || refreshInterval <= 0 || reconnectInterval <= 0
                || reconnectMaxInterval < reconnectInterval) {
            throw new InvalidConfiguration("@text/offline.configuration.intervals");
        }
        if (maxPendingCommands < 1) {
            throw new InvalidConfiguration("@text/offline.configuration.maxPendingCommands");
        }
        return new Groups(new ConnectionConfiguration(endpoint, Duration.ofSeconds(timeout)), authentication(),
                new SynchronizationConfiguration(Duration.ofSeconds(refreshInterval),
                        Duration.ofSeconds(reconnectInterval), Duration.ofSeconds(reconnectMaxInterval)),
                new CommandConfiguration(maxPendingCommands));
    }

    private URI legacyEndpoint() {
        String address = nonBlank(hostname);
        if (address != null && port >= 1 && port <= 65535) {
            try {
                return new URI("http", null, address.strip(), port, null, null, null);
            } catch (URISyntaxException ignored) {
                // URI syntax errors may contain the original input.
            }
        }
        throw new InvalidConfiguration("@text/offline.configuration.url");
    }

    private static URI parseUrl(@Nullable String url) {
        if (url != null) {
            try {
                URI parsed = URI.create(url.strip());
                String rawScheme = parsed.getScheme();
                String scheme = rawScheme == null ? "" : rawScheme.toLowerCase(Locale.ROOT);
                if (("http".equals(scheme) || "https".equals(scheme)) && parsed.getHost() != null
                        && parsed.getRawUserInfo() == null && parsed.getRawQuery() == null
                        && parsed.getRawFragment() == null && parsed.getPort() != 0 && parsed.getPort() <= 65535) {
                    return URI.create(scheme + ":" + parsed.getRawSchemeSpecificPart().replaceAll("/+$", ""));
                }
            } catch (IllegalArgumentException ignored) {
                // URI syntax errors may contain the original input.
            }
        }
        throw new InvalidConfiguration("@text/offline.configuration.url");
    }

    private AuthenticationConfiguration authentication() {
        String key = nonBlank(apiKey);
        String access = nonBlank(jwt);
        String refresh = nonBlank(refreshToken);
        String user = nonBlank(username);
        String secret = nonBlank(password);
        int modes = (key == null ? 0 : 1) + (access == null && refresh == null ? 0 : 1)
                + (user == null && secret == null ? 0 : 1);
        if (modes > 1 || (access == null && refresh != null)) {
            throw new InvalidConfiguration("@text/offline.configuration.authentication");
        }
        if (key != null) {
            return new ApiKeyConfiguration(key);
        }
        if (access != null) {
            return new JwtConfiguration(access, refresh);
        }
        if (user == null && secret == null) {
            return new TrustedConfiguration();
        }
        if (user == null || secret == null) {
            throw new InvalidConfiguration("@text/offline.configuration.authentication");
        }
        return new CredentialsConfiguration(user, secret);
    }

    private static @Nullable String nonBlank(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
