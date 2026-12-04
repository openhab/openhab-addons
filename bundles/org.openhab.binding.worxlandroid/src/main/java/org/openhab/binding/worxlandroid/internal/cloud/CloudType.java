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
package org.openhab.binding.worxlandroid.internal.cloud;

import java.net.URI;
import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Supported Positec cloud brands and their OAuth2 / REST API endpoints.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public enum CloudType {
    WORX("worx", "WX", "Worx", "api.worxlandroid.com", "id.worx.com", "150da4d2-bb44-433b-9429-3773adc70a2a"),
    KRESS("kress", "KR", "Kress", "api.kress-robotik.com", "id.kress.com", "931d4bc4-3192-405a-be78-98e43486dc59"),
    LANDXCAPE("landxcape", "LX", "Landxcape", "api.landxcape-services.com", "id.landxcape-services.com",
            "dec998a9-066f-433b-987a-f5fc54d3af7c");

    private final String id;
    private final String brandPrefix;
    private final String vendorName;
    private final String apiHost;
    private final String authHost;
    private final String clientId;

    CloudType(String id, String brandPrefix, String vendorName, String apiHost, String authHost, String clientId) {
        this.id = id;
        this.brandPrefix = brandPrefix;
        this.vendorName = vendorName;
        this.apiHost = apiHost;
        this.authHost = authHost;
        this.clientId = clientId;
    }

    public String getId() {
        return id;
    }

    public String getBrandPrefix() {
        return brandPrefix;
    }

    public String getVendorName() {
        return vendorName;
    }

    public String getApiHost() {
        return apiHost;
    }

    public String getAuthHost() {
        return authHost;
    }

    public String getClientId() {
        return clientId;
    }

    public String getTokenUrl() {
        return "https://" + authHost + "/oauth/token";
    }

    public String getApiBaseUrl() {
        return "https://" + apiHost + "/api/v2";
    }

    public static CloudType fromId(@Nullable String id) {
        if (id == null || id.isBlank()) {
            return WORX;
        }
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        for (CloudType type : values()) {
            if (type.id.equals(normalized)) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unsupported Positec cloud type: " + id);
    }

    /**
     * Resolves an optional JVM system property URL override for local mock testing.
     * Only loopback hosts ({@code localhost}, {@code 127.0.0.1}, {@code ::1}) are permitted.
     */
    public static String resolveLoopbackOverride(String propertyName, String defaultUrl) {
        String override = System.getProperty(propertyName);
        if (override == null || override.isBlank()) {
            return defaultUrl;
        }
        String trimmed = override.trim();
        try {
            String host = URI.create(trimmed).getHost();
            if (host != null && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "::1".equals(host)
                    || "[::1]".equals(host))) {
                return trimmed;
            }
        } catch (IllegalArgumentException ignored) {
            // Invalid URI; ignore override
        }
        return defaultUrl;
    }
}
