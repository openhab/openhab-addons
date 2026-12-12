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
package org.openhab.binding.icloud.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.binding.icloud.internal.utilities.Pair;

/**
 * Builds the headers Apple's sign-in widget sends with every request to {@code idmsa.apple.com}: the OAuth headers,
 * the browser identity and the current session values.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class IdmsaHeaders {

    static final String IDMSA_HOST = "idmsa.apple.com";
    static final String IDMSA_ORIGIN = "https://" + IDMSA_HOST;
    public static final String WIDGET_KEY = "d39ba9916b7251055b22c7f910e2ea796ee65e98b2ddecea8f5dde8d9d1a815d";
    public static final String HOME_ENDPOINT = "https://www.icloud.com";
    static final String ACCEPT_JSON = "application/json, text/javascript, */*; q=0.01";

    // One browser identity for all requests. To be refreshed when Apple starts to reject it.
    private static final String USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/157.0.0.0 Safari/537.36";
    private static final String LANGUAGE_TAG = "en-US";
    private static final String FINGERPRINT_VERSION = "1.1";

    private IdmsaHeaders() {
    }

    /**
     * Builds the headers for one request to idmsa.
     *
     * @param clientId client ID of the account, used as frame ID and OAuth state
     * @param appId {@code appleOAuth.requestor.id} of the current sign-in, if known
     * @param scnt current {@code scnt}
     * @param sessionId current {@code X-Apple-ID-Session-Id}
     * @param authAttributes current {@code X-Apple-Auth-Attributes}
     * @param zone time zone used for the {@code Z} value of the client info
     * @param now time of the request
     * @return the headers
     */
    static List<Pair<String, String>> build(String clientId, @Nullable String appId, @Nullable String scnt,
            @Nullable String sessionId, @Nullable String authAttributes, ZoneId zone, Instant now) {
        List<Pair<String, String>> headers = new ArrayList<>();
        headers.add(Pair.of("X-Apple-OAuth-Client-Id", WIDGET_KEY));
        headers.add(Pair.of("X-Apple-Widget-Key", WIDGET_KEY));
        headers.add(Pair.of("X-Apple-OAuth-Client-Type", "firstPartyAuth"));
        headers.add(Pair.of("X-Apple-OAuth-Redirect-URI", HOME_ENDPOINT));
        headers.add(Pair.of("X-Apple-OAuth-Require-Grant-Code", "true"));
        headers.add(Pair.of("X-Apple-OAuth-Response-Mode", "web_message"));
        headers.add(Pair.of("X-Apple-OAuth-Response-Type", "code"));
        headers.add(Pair.of("X-Apple-OAuth-State", clientId));
        headers.add(Pair.of("X-Apple-Frame-Id", clientId));
        if (appId != null && !appId.isEmpty()) {
            headers.add(Pair.of("X-Apple-App-Id", appId));
        }
        headers.add(Pair.of("X-Apple-I-FD-Client-Info", clientInfo(zone, now)));
        headers.add(Pair.of("User-Agent", USER_AGENT));
        addIfPresent(headers, "scnt", scnt);
        addIfPresent(headers, "X-Apple-ID-Session-Id", sessionId);
        addIfPresent(headers, "X-Apple-Auth-Attributes", authAttributes);
        headers.add(Pair.of("X-Requested-With", "XMLHttpRequest"));
        headers.add(Pair.of("Content-Type", "application/json"));
        headers.add(Pair.of("Accept", ACCEPT_JSON));
        headers.add(Pair.of("Origin", IDMSA_ORIGIN));
        headers.add(Pair.of("Referer", IDMSA_ORIGIN + "/"));
        return headers;
    }

    private static void addIfPresent(List<Pair<String, String>> headers, String name, @Nullable String value) {
        if (value != null && !value.isEmpty()) {
            headers.add(Pair.of(name, value));
        }
    }

    private static String clientInfo(ZoneId zone, Instant now) {
        int offsetSeconds = zone.getRules().getOffset(now).getTotalSeconds();
        int minutes = Math.abs(offsetSeconds) / 60;
        String offset = String.format("GMT%s%02d:%02d", offsetSeconds < 0 ? "-" : "+", minutes / 60, minutes % 60);
        Map<String, String> info = new LinkedHashMap<>();
        info.put("U", USER_AGENT);
        info.put("L", LANGUAGE_TAG);
        info.put("Z", offset);
        info.put("V", FINGERPRINT_VERSION);
        return String.valueOf(JsonUtils.toJson(info));
    }
}
