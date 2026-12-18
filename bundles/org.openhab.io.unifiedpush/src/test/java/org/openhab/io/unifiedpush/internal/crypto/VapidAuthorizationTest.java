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

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link VapidAuthorization}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
class VapidAuthorizationTest {

    private static final Pattern HEADER = Pattern
            .compile("vapid t=([A-Za-z0-9_-]+)\\.([A-Za-z0-9_-]+)\\.([A-Za-z0-9_-]+), k=([A-Za-z0-9_-]+)");
    private static final URI ENDPOINT = URI.create("https://push.example.org/wpush/v2/gAAAAABc");
    private static final String SUBJECT = "mailto:admin@example.org";
    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    private final MutableClock clock = new MutableClock(NOW);
    private @NonNullByDefault({}) KeyPair keyPair;
    private @NonNullByDefault({}) VapidAuthorization authorization;

    @BeforeEach
    void setUp() throws GeneralSecurityException {
        keyPair = EcKeys.generateKeyPair();
        authorization = new VapidAuthorization(keyPair, clock);
    }

    @Test
    void headerContainsSignedJwtAndPublicKey() throws GeneralSecurityException {
        Matcher matcher = matchHeader(authorization.getAuthorizationHeader(ENDPOINT, SUBJECT));

        String expectedKey = EcKeys.base64Url(EcKeys.encodePublicKey((ECPublicKey) keyPair.getPublic()));
        assertEquals(expectedKey, matcher.group(4));
        assertEquals(expectedKey, authorization.getPublicKey());
        assertEquals(EcKeys.PUBLIC_KEY_LENGTH, EcKeys.fromBase64Url(matcher.group(4)).length);

        JsonObject header = decodeJson(matcher.group(1));
        assertEquals("ES256", header.get("alg").getAsString());
        assertEquals("JWT", header.get("typ").getAsString());

        JsonObject claims = decodeJson(matcher.group(2));
        assertEquals("https://push.example.org", claims.get("aud").getAsString());
        assertEquals(SUBJECT, claims.get("sub").getAsString());
        long exp = claims.get("exp").getAsLong();
        assertEquals(NOW.plus(VapidAuthorization.TOKEN_VALIDITY).getEpochSecond(), exp);
        assertTrue(exp <= NOW.plus(Duration.ofHours(24)).getEpochSecond(), "RFC 8292: at most 24 hours");

        byte[] signature = EcKeys.fromBase64Url(matcher.group(3));
        assertEquals(64, signature.length, "JWS ES256 signature is raw R || S");
        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(keyPair.getPublic());
        verifier.update((matcher.group(1) + '.' + matcher.group(2)).getBytes(StandardCharsets.US_ASCII));
        assertTrue(verifier.verify(signature));
    }

    @Test
    void tokenIsCachedPerOriginAndSubject() throws GeneralSecurityException {
        String first = authorization.getAuthorizationHeader(ENDPOINT, SUBJECT);

        assertEquals(first,
                authorization.getAuthorizationHeader(URI.create("https://push.example.org/other"), SUBJECT));
        assertNotEquals(first,
                authorization.getAuthorizationHeader(URI.create("https://other.example.org/x"), SUBJECT));
        assertNotEquals(first, authorization.getAuthorizationHeader(ENDPOINT, "https://www.openhab.org"));
    }

    @Test
    void tokenIsRenewedShortlyBeforeExpiry() throws GeneralSecurityException {
        String first = authorization.getAuthorizationHeader(ENDPOINT, SUBJECT);

        clock.advance(VapidAuthorization.TOKEN_VALIDITY.minus(VapidAuthorization.RENEW_BEFORE_EXPIRY).minusSeconds(1));
        assertEquals(first, authorization.getAuthorizationHeader(ENDPOINT, SUBJECT));

        clock.advance(Duration.ofSeconds(1));
        String renewed = authorization.getAuthorizationHeader(ENDPOINT, SUBJECT);
        assertNotEquals(first, renewed);
        assertEquals(clock.instant().plus(VapidAuthorization.TOKEN_VALIDITY).getEpochSecond(),
                decodeJson(matchHeader(renewed).group(2)).get("exp").getAsLong());
    }

    @ParameterizedTest
    @CsvSource({ "https://push.example.org/wpush/v2/abc,https://push.example.org",
            "https://Push.Example.ORG:443/abc,https://push.example.org",
            "https://ntfy.example.org:8443/up123?up=1,https://ntfy.example.org:8443",
            "http://192.168.1.10/up123,http://192.168.1.10", "http://localhost:8080/up,http://localhost:8080",
            "https://[2001:db8::1]:8443/up,https://[2001:db8::1]:8443" })
    void originIsSchemeHostAndNonDefaultPort(String endpoint, String expected) {
        assertEquals(expected, VapidAuthorization.origin(URI.create(endpoint)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "/relative/path", "ftp://push.example.org/x", "mailto:admin@example.org" })
    void invalidEndpointsAreRejected(String endpoint) {
        assertThrows(IllegalArgumentException.class,
                () -> authorization.getAuthorizationHeader(URI.create(endpoint), SUBJECT));
    }

    private static Matcher matchHeader(String header) {
        Matcher matcher = HEADER.matcher(header);
        assertTrue(matcher.matches(), header);
        return matcher;
    }

    private static JsonObject decodeJson(String base64Url) {
        return JsonParser.parseString(new String(EcKeys.fromBase64Url(base64Url), StandardCharsets.UTF_8))
                .getAsJsonObject();
    }

    private static class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(@NonNullByDefault({}) ZoneId zone) {
            return this;
        }
    }
}
