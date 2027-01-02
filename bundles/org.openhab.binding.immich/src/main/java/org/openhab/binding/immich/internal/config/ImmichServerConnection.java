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
package org.openhab.binding.immich.internal.config;

import static org.openhab.binding.immich.internal.ImmichBindingConstants.DEFAULT_SERVER_PORT;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.immich.internal.api.ImmichApiClient;

/**
 * Resolved Immich server host, port, and scheme.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public record ImmichServerConnection(String host, int port, boolean useHttps) {

    public static Optional<ImmichServerConnection> from(ImmichServerConfiguration config) {
        int fallbackPort = config.port > 0 ? config.port : DEFAULT_SERVER_PORT;
        if (!config.host.isBlank()) {
            return parse(config.host, fallbackPort, config.useHttps);
        }
        if (!config.url.isBlank()) {
            return parse(config.url, fallbackPort, config.useHttps);
        }
        return Optional.empty();
    }

    public static Optional<ImmichServerConnection> parse(String hostOrUrl, int fallbackPort, boolean fallbackHttps) {
        String value = ImmichApiClient.trimTrailingSlash(hostOrUrl);
        if (value.isBlank()) {
            return Optional.empty();
        }

        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return parseUri(value, fallbackPort, fallbackHttps);
        }
        if (value.contains("/")) {
            return parseUri((fallbackHttps ? "https://" : "http://") + value, fallbackPort, fallbackHttps);
        }
        return parseHostPort(value, fallbackPort, fallbackHttps);
    }

    public String baseUrl() {
        return (useHttps ? "https://" : "http://") + host + ":" + port;
    }

    private static Optional<ImmichServerConnection> parseUri(String value, int fallbackPort, boolean fallbackHttps) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost();
            if (host == null || host.isBlank()) {
                return Optional.empty();
            }
            boolean useHttps = "https".equalsIgnoreCase(uri.getScheme()) || fallbackHttps;
            int port = uri.getPort();
            if (port <= 0) {
                port = fallbackPort > 0 ? fallbackPort : defaultPort(useHttps);
            }
            return Optional.of(new ImmichServerConnection(host, port, useHttps));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Optional<ImmichServerConnection> parseHostPort(String value, int fallbackPort,
            boolean fallbackHttps) {
        int separator = value.lastIndexOf(':');
        if (separator > 0 && value.indexOf(':') == separator && !value.startsWith("[")) {
            String host = value.substring(0, separator).trim();
            String portText = value.substring(separator + 1).trim();
            if (!host.isBlank() && !portText.isBlank()) {
                try {
                    int port = Integer.parseInt(portText);
                    if (port > 0 && port <= 65535) {
                        return Optional.of(new ImmichServerConnection(host, port, fallbackHttps));
                    }
                } catch (NumberFormatException e) {
                    return Optional.empty();
                }
            }
        }
        if (value.startsWith("[") && value.contains("]")) {
            return parseBracketedHost(value, fallbackPort, fallbackHttps);
        }
        int port = fallbackPort > 0 ? fallbackPort : defaultPort(fallbackHttps);
        return Optional.of(new ImmichServerConnection(value, port, fallbackHttps));
    }

    private static Optional<ImmichServerConnection> parseBracketedHost(String value, int fallbackPort,
            boolean fallbackHttps) {
        int close = value.indexOf(']');
        String host = value.substring(1, close);
        if (host.isBlank()) {
            return Optional.empty();
        }
        int port = fallbackPort > 0 ? fallbackPort : defaultPort(fallbackHttps);
        if (close + 1 < value.length() && value.charAt(close + 1) == ':') {
            try {
                port = Integer.parseInt(value.substring(close + 2));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }
        if (port <= 0 || port > 65535) {
            return Optional.empty();
        }
        return Optional.of(new ImmichServerConnection(host, port, fallbackHttps));
    }

    private static int defaultPort(boolean useHttps) {
        return useHttps ? 443 : DEFAULT_SERVER_PORT;
    }
}
