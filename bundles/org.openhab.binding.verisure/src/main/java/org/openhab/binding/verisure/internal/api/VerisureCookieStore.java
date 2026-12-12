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
package org.openhab.binding.verisure.internal.api;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.storage.Storage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

/**
 * Per-bridge cookie store for the Verisure API.
 * <p>
 * Maintains all active session cookies in memory and persists only long-lived trust/refresh cookies
 * ({@code vid}, {@code vs-refresh}, and {@code vs-trust*}) into openHAB's {@link Storage} so that
 * restarts do not require re-completing MFA. Cookie values are never written to logs.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureCookieStore {

    public static final String COOKIE_VID = "vid";
    public static final String COOKIE_VS_ACCESS = "vs-access";
    public static final String COOKIE_VS_REFRESH = "vs-refresh";
    public static final String COOKIE_VS_STEPUP = "vs-stepup";
    public static final String COOKIE_VS_TRUST_PREFIX = "vs-trust";

    private static final Type MAP_TYPE = new TypeToken<Map<String, String>>() {
    }.getType();

    private final Logger logger = LoggerFactory.getLogger(VerisureCookieStore.class);
    private final Gson gson = new Gson();
    private final Storage<String> storage;
    private final String bridgeUid;
    private final Map<String, String> cookies = new ConcurrentHashMap<>();

    private volatile String storageKey;

    public VerisureCookieStore(Storage<String> storage, String bridgeUid, String username) {
        this.storage = storage;
        this.bridgeUid = bridgeUid;
        this.storageKey = buildStorageKey(bridgeUid, username);
        loadFromStorage();
    }

    /**
     * Switches the active username for this bridge. If the username changed, clears in-memory
     * cookies and removes stale persisted entries for this bridge before loading any persisted
     * cookies for the new username.
     */
    public synchronized void switchUsername(String username) {
        String newKey = buildStorageKey(bridgeUid, username);
        if (!newKey.equals(storageKey)) {
            logger.debug("Bridge {} username changed; clearing cached cookies", bridgeUid);
            cookies.clear();
            storage.remove(storageKey);
            storageKey = newKey;
            loadFromStorage();
        }
    }

    public @Nullable String getCookie(String name) {
        return cookies.get(name);
    }

    public boolean hasCookie(String name) {
        String value = cookies.get(name);
        return value != null && !value.isBlank();
    }

    public boolean hasTrustCookie() {
        return cookies.entrySet().stream()
                .anyMatch(e -> e.getKey().startsWith(COOKIE_VS_TRUST_PREFIX) && !e.getValue().isBlank());
    }

    public boolean hasRefreshCredentials() {
        return hasCookie(COOKIE_VID) && hasCookie(COOKIE_VS_REFRESH);
    }

    public boolean hasAccessToken() {
        return hasCookie(COOKIE_VS_ACCESS);
    }

    public synchronized void setCookie(String name, String value) {
        if (name.isBlank()) {
            return;
        }
        if (value.isBlank()) {
            cookies.remove(name);
        } else {
            cookies.put(name, value);
        }
        if (isPersistable(name)) {
            saveToStorage();
        }
    }

    public synchronized void removeCookie(String name) {
        if (cookies.remove(name) != null && isPersistable(name)) {
            saveToStorage();
        }
    }

    /**
     * Parses HTTP {@code Set-Cookie} response header values and updates the store.
     */
    public synchronized void updateFromSetCookieHeaders(List<String> setCookieHeaders) {
        boolean persistChanged = false;
        List<String> updatedNames = new ArrayList<>();
        List<String> removedNames = new ArrayList<>();
        for (String header : setCookieHeaders) {
            String[] parts = header.split(";");
            if (parts.length == 0) {
                continue;
            }
            String pair = parts[0].trim();
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = pair.substring(0, eq).trim();
            String value = pair.substring(eq + 1).trim();
            if (name.isEmpty()) {
                continue;
            }
            boolean expired = false;
            for (int i = 1; i < parts.length; i++) {
                String attr = parts[i].trim();
                int attrEq = attr.indexOf('=');
                if (attrEq > 0 && "max-age".equalsIgnoreCase(attr.substring(0, attrEq).trim())) {
                    try {
                        if (Long.parseLong(attr.substring(attrEq + 1).trim()) <= 0) {
                            expired = true;
                        }
                    } catch (NumberFormatException ignored) {
                        // Ignore malformed Max-Age
                    }
                }
            }
            if (expired || value.isEmpty() || "\"\"".equals(value)) {
                cookies.remove(name);
                removedNames.add(name);
            } else {
                cookies.put(name, value);
                updatedNames.add(name);
            }
            if (isPersistable(name)) {
                persistChanged = true;
            }
        }
        if (!updatedNames.isEmpty() || !removedNames.isEmpty()) {
            logger.debug("Processed Set-Cookie for bridge {}: updated={}, removed={}", bridgeUid, updatedNames,
                    removedNames);
        }
        if (persistChanged) {
            saveToStorage();
        }
    }

    /**
     * Builds an HTTP {@code Cookie} request header containing all stored cookies, or {@code null} if empty.
     */
    public @Nullable String buildCookieHeader() {
        return buildCookieHeader(null);
    }

    /**
     * Builds an HTTP {@code Cookie} request header containing either all cookies (when {@code allowedNames} is
     * {@code null}) or only cookies whose names are in {@code allowedNames} (plus any {@code vs-trust*} cookies when
     * {@code COOKIE_VS_TRUST_PREFIX} is included).
     */
    public @Nullable String buildCookieHeader(@Nullable Set<String> allowedNames) {
        if (cookies.isEmpty()) {
            return null;
        }
        String header = matchingCookies(allowedNames).map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("; "));
        return header.isEmpty() ? null : header;
    }

    /**
     * Returns the names (never values) of cookies that would be sent for {@code allowedNames}, for safe debug logging.
     */
    public List<String> getCookieNames(@Nullable Set<String> allowedNames) {
        if (cookies.isEmpty()) {
            return List.of();
        }
        return matchingCookies(allowedNames).map(Map.Entry::getKey).sorted().toList();
    }

    private Stream<Map.Entry<String, String>> matchingCookies(@Nullable Set<String> allowedNames) {
        return cookies.entrySet().stream().filter(e -> !e.getValue().isBlank()).filter(e -> {
            if (allowedNames == null) {
                return true;
            }
            if (allowedNames.contains(e.getKey())) {
                return true;
            }
            return allowedNames.contains(COOKIE_VS_TRUST_PREFIX) && e.getKey().startsWith(COOKIE_VS_TRUST_PREFIX);
        });
    }

    /**
     * Clears transient session cookies ({@code vs-access}, {@code vs-stepup}) while keeping
     * persisted trust and refresh cookies intact.
     */
    public synchronized void clearTransientCookies() {
        boolean removedAccess = cookies.remove(COOKIE_VS_ACCESS) != null;
        boolean removedStepUp = cookies.remove(COOKIE_VS_STEPUP) != null;
        if (removedAccess || removedStepUp) {
            logger.debug("Cleared transient cookies for bridge {} (vs-access={}, vs-stepup={})", bridgeUid,
                    removedAccess, removedStepUp);
        }
    }

    /**
     * Clears all cookies both in memory and in persistent storage (used on explicit auth reset or bridge removal).
     */
    public synchronized void clearAll() {
        cookies.clear();
        clearAllForBridge(storage, bridgeUid);
        logger.debug("Cleared all cookies for bridge {}", bridgeUid);
    }

    /**
     * Removes all persisted cookie entries belonging to {@code bridgeUid}, regardless of username.
     */
    public static void clearAllForBridge(Storage<String> storage, String bridgeUid) {
        String prefix = bridgeUid + ":";
        for (String key : List.copyOf(storage.getKeys())) {
            if (key.startsWith(prefix)) {
                storage.remove(key);
            }
        }
    }

    public Map<String, String> getSnapshot() {
        return Collections.unmodifiableMap(new HashMap<>(cookies));
    }

    private static boolean isPersistable(String cookieName) {
        return COOKIE_VID.equals(cookieName) || COOKIE_VS_REFRESH.equals(cookieName)
                || cookieName.startsWith(COOKIE_VS_TRUST_PREFIX);
    }

    private synchronized void loadFromStorage() {
        String json = storage.get(storageKey);
        if (json == null || json.isBlank()) {
            logger.debug("No persisted cookies found for bridge {}", bridgeUid);
            return;
        }
        try {
            Map<String, String> persisted = gson.fromJson(json, MAP_TYPE);
            if (persisted != null) {
                persisted.forEach((k, v) -> {
                    if (!v.isBlank() && isPersistable(k)) {
                        cookies.put(k, v);
                    }
                });
                logger.debug("Loaded {} persisted cookie(s) for bridge {}: {}", cookies.size(), bridgeUid,
                        cookies.keySet().stream().sorted().toList());
            }
        } catch (JsonSyntaxException e) {
            logger.debug("Ignoring malformed persisted cookie store entry for bridge {}: {}", bridgeUid,
                    e.getMessage());
        }
    }

    private synchronized void saveToStorage() {
        Map<String, String> toPersist = new HashMap<>();
        cookies.forEach((k, v) -> {
            if (isPersistable(k) && !v.isBlank()) {
                toPersist.put(k, v);
            }
        });
        if (toPersist.isEmpty()) {
            storage.remove(storageKey);
            logger.debug("Removed empty persisted cookie entry for bridge {}", bridgeUid);
        } else {
            storage.put(storageKey, gson.toJson(toPersist));
            logger.debug("Persisted {} cookie(s) for bridge {}: {}", toPersist.size(), bridgeUid,
                    toPersist.keySet().stream().sorted().toList());
        }
    }

    static String buildStorageKey(String bridgeUid, String username) {
        String normalizedUser = username.trim().toLowerCase(Locale.ROOT);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalizedUser.getBytes(StandardCharsets.UTF_8));
            String hex = HexFormat.of().formatHex(hash);
            return bridgeUid + ":" + hex.substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            return bridgeUid + ":" + Integer.toHexString(normalizedUser.hashCode());
        }
    }
}
