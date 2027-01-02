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
package org.openhab.io.unifiedpush.internal.crypto;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.JsonObject;

/**
 * Creates the {@code Authorization} header for WebPush requests as specified by RFC 8292 (VAPID):
 * {@code vapid t=<JWT>, k=<public key>}. The JWT is signed with ES256 and cached per audience and subject until
 * shortly before it expires.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class VapidAuthorization {

    /** RFC 8292 section 2: the expiry must not be more than 24 hours in the future. */
    static final Duration TOKEN_VALIDITY = Duration.ofHours(12);
    static final Duration RENEW_BEFORE_EXPIRY = Duration.ofHours(1);

    private static final String JWT_HEADER = EcKeys
            .base64Url("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));

    private final KeyPair keyPair;
    private final String publicKey;
    private final Clock clock;
    private final Map<String, CachedToken> cache = new ConcurrentHashMap<>();

    public VapidAuthorization(KeyPair keyPair) {
        this(keyPair, Clock.systemUTC());
    }

    VapidAuthorization(KeyPair keyPair, Clock clock) {
        this.keyPair = keyPair;
        this.publicKey = EcKeys.base64Url(EcKeys.encodePublicKey((ECPublicKey) keyPair.getPublic()));
        this.clock = clock;
    }

    /**
     * @return the VAPID public key as base64url encoded uncompressed point, as served to clients
     */
    public String getPublicKey() {
        return publicKey;
    }

    /**
     * Returns the value of the {@code Authorization} header for a request to the given push endpoint.
     *
     * @param endpoint the push endpoint URL
     * @param subject contact for the push service operator, a {@code mailto:} or {@code https:} URL
     * @throws IllegalArgumentException if the endpoint is not an absolute http(s) URL
     */
    public String getAuthorizationHeader(URI endpoint, String subject) throws GeneralSecurityException {
        String audience = origin(endpoint);
        Instant now = clock.instant();
        String cacheKey = audience + ' ' + subject;
        CachedToken cached = cache.get(cacheKey);
        if (cached != null && now.isBefore(cached.expiresAt().minus(RENEW_BEFORE_EXPIRY))) {
            return cached.header();
        }
        cache.values().removeIf(token -> !now.isBefore(token.expiresAt()));

        Instant expiresAt = now.plus(TOKEN_VALIDITY);
        JsonObject claims = new JsonObject();
        claims.addProperty("aud", audience);
        claims.addProperty("exp", expiresAt.getEpochSecond());
        claims.addProperty("sub", subject);
        String signingInput = JWT_HEADER + '.' + EcKeys.base64Url(claims.toString().getBytes(StandardCharsets.UTF_8));

        // JWS (RFC 7518 section 3.4) needs the raw R || S signature, which is the IEEE P1363 format
        Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
        signature.initSign(keyPair.getPrivate());
        signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        String jwt = signingInput + '.' + EcKeys.base64Url(signature.sign());

        String header = "vapid t=" + jwt + ", k=" + publicKey;
        cache.put(cacheKey, new CachedToken(header, expiresAt));
        return header;
    }

    /**
     * Serializes the origin of a URL (scheme, host and non-default port), which is the JWT audience
     * (RFC 8292 section 2).
     */
    static String origin(URI endpoint) {
        String scheme = endpoint.getScheme();
        String host = endpoint.getHost();
        if (scheme == null || host == null) {
            throw new IllegalArgumentException("Endpoint is not an absolute URL");
        }
        scheme = scheme.toLowerCase(Locale.ROOT);
        int defaultPort = switch (scheme) {
            case "https" -> 443;
            case "http" -> 80;
            default -> throw new IllegalArgumentException("Unsupported endpoint scheme: " + scheme);
        };
        int port = endpoint.getPort();
        String origin = scheme + "://" + host.toLowerCase(Locale.ROOT);
        return port == -1 || port == defaultPort ? origin : origin + ':' + port;
    }

    private record CachedToken(String header, Instant expiresAt) {
    }
}
