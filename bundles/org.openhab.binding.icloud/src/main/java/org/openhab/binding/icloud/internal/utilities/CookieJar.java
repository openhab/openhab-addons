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
package org.openhab.binding.icloud.internal.utilities;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Cookie storage of the iCloud session. It keeps the cookie values exactly as Apple sent them and builds the
 * {@code Cookie} request header itself, so the cookies can be persisted and restored after a restart.
 * Matching follows RFC 6265 for domain, path and the {@code Secure} attribute. Public suffixes are not checked, all
 * hosts involved are Apple hosts.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public class CookieJar {

    private static final DateTimeFormatter[] EXPIRES_FORMATS = {
            DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("EEE, dd-MMM-yyyy HH:mm:ss zzz", Locale.ENGLISH),
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss zzz", Locale.ENGLISH) };

    private final Clock clock;
    private final List<StoredCookie> cookies = new ArrayList<>();

    public CookieJar() {
        this(Clock.systemUTC());
    }

    /**
     * Creates a jar with a given clock, used by tests to control expiry.
     *
     * @param clock clock used for expiry decisions
     */
    public CookieJar(Clock clock) {
        this.clock = clock;
    }

    /**
     * Stores the cookies of a response. A cookie with {@code Max-Age=0} or an expiry in the past removes the stored
     * cookie of the same name, domain and path.
     *
     * @param requestUri URI of the request that was answered
     * @param setCookieHeaders values of the {@code Set-Cookie} response headers
     */
    public synchronized void ingest(URI requestUri, List<String> setCookieHeaders) {
        for (String header : setCookieHeaders) {
            StoredCookie cookie = parse(requestUri, header);
            if (cookie == null) {
                continue;
            }
            cookies.removeIf(c -> sameIdentity(c, cookie));
            boolean expired = cookie.expiresEpochSeconds() != 0 && cookie.expiresEpochSeconds() <= nowSeconds();
            if (!expired) {
                cookies.add(cookie);
            }
        }
    }

    /**
     * Builds the {@code Cookie} header for a request.
     *
     * @param uri URI of the request
     * @return header value or {@code null} if no cookie applies
     */
    public synchronized @Nullable String cookieHeader(URI uri) {
        String host = hostOf(uri);
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        long now = nowSeconds();
        List<StoredCookie> matching = cookies.stream()
                .filter(c -> c.expiresEpochSeconds() == 0 || c.expiresEpochSeconds() > now)
                .filter(c -> domainMatches(c, host) && pathMatches(c.path(), path) && (!c.secure() || https))
                .sorted(Comparator.comparingInt((StoredCookie c) -> c.path().length()).reversed())
                .collect(Collectors.toList());
        if (matching.isEmpty()) {
            return null;
        }
        return matching.stream().map(c -> c.name() + "=" + c.value()).collect(Collectors.joining("; "));
    }

    /**
     * @return copy of all stored cookies
     */
    public synchronized List<StoredCookie> snapshot() {
        return List.copyOf(cookies);
    }

    /**
     * Replaces the content of the jar.
     *
     * @param stored cookies to load
     */
    public synchronized void load(List<StoredCookie> stored) {
        cookies.clear();
        cookies.addAll(stored);
    }

    /**
     * Removes all cookies with the given name.
     *
     * @param name cookie name
     */
    public synchronized void remove(String name) {
        cookies.removeIf(c -> c.name().equals(name));
    }

    /**
     * Removes all cookies.
     */
    public synchronized void clear() {
        cookies.clear();
    }

    private long nowSeconds() {
        return clock.instant().getEpochSecond();
    }

    private static boolean sameIdentity(StoredCookie a, StoredCookie b) {
        return a.name().equals(b.name()) && a.domain().equals(b.domain()) && a.path().equals(b.path());
    }

    private static String hostOf(URI uri) {
        String host = uri.getHost();
        return host == null ? "" : host.toLowerCase(Locale.ROOT);
    }

    private static boolean domainMatches(StoredCookie cookie, String host) {
        if (cookie.hostOnly()) {
            return host.equals(cookie.domain());
        }
        return host.equals(cookie.domain()) || host.endsWith("." + cookie.domain());
    }

    private static boolean pathMatches(String cookiePath, String requestPath) {
        if (requestPath.equals(cookiePath)) {
            return true;
        }
        if (!requestPath.startsWith(cookiePath)) {
            return false;
        }
        return cookiePath.endsWith("/") || requestPath.charAt(cookiePath.length()) == '/';
    }

    private @Nullable StoredCookie parse(URI requestUri, String header) {
        String[] parts = header.split(";");
        int eq = parts[0].indexOf('=');
        if (eq <= 0) {
            return null;
        }
        String name = parts[0].substring(0, eq).trim();
        String value = parts[0].substring(eq + 1).trim();
        String host = hostOf(requestUri);
        String domain = host;
        boolean hostOnly = true;
        String path = defaultPath(requestUri);
        long expires = 0;
        Long maxAge = null;
        boolean secure = false;
        boolean httpOnly = false;
        for (int i = 1; i < parts.length; i++) {
            String attribute = parts[i].trim();
            int attributeEq = attribute.indexOf('=');
            String key = (attributeEq < 0 ? attribute : attribute.substring(0, attributeEq)).trim()
                    .toLowerCase(Locale.ROOT);
            String attributeValue = attributeEq < 0 ? "" : attribute.substring(attributeEq + 1).trim();
            switch (key) {
                case "domain" -> {
                    String candidate = attributeValue.startsWith(".") ? attributeValue.substring(1) : attributeValue;
                    candidate = candidate.toLowerCase(Locale.ROOT);
                    if (!candidate.isEmpty()) {
                        if (!host.equals(candidate) && !host.endsWith("." + candidate)) {
                            return null; // a host cannot set cookies for a foreign domain
                        }
                        domain = candidate;
                        hostOnly = false;
                    }
                }
                case "path" -> {
                    if (attributeValue.startsWith("/")) {
                        path = attributeValue;
                    }
                }
                case "expires" -> expires = parseExpires(attributeValue);
                case "max-age" -> maxAge = parseMaxAge(attributeValue);
                case "secure" -> secure = true;
                case "httponly" -> httpOnly = true;
                default -> {
                    // other attributes (SameSite, Partitioned, ...) do not influence matching
                }
            }
        }
        if (maxAge != null) {
            // Max-Age wins over Expires. A value of zero or below expires the cookie right away.
            expires = maxAge <= 0 ? 1 : nowSeconds() + maxAge;
        }
        return new StoredCookie(name, value, domain, path, expires, secure, httpOnly, hostOnly);
    }

    private static String defaultPath(URI uri) {
        String path = uri.getRawPath();
        if (path == null || !path.startsWith("/")) {
            return "/";
        }
        int last = path.lastIndexOf('/');
        return last <= 0 ? "/" : path.substring(0, last);
    }

    private static @Nullable Long parseMaxAge(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** @return epoch seconds, {@code 0} (session cookie) if the date cannot be read */
    private static long parseExpires(String value) {
        for (DateTimeFormatter format : EXPIRES_FORMATS) {
            try {
                // A date at or before the epoch is mapped to 1 so that it is never taken for a session cookie.
                return Math.max(1, Instant.from(ZonedDateTime.parse(value, format)).getEpochSecond());
            } catch (DateTimeParseException e) {
                // try next format
            }
        }
        return 0;
    }
}
