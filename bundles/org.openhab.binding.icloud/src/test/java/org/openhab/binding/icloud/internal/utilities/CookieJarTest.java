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

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests {@link CookieJar}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class CookieJarTest {

    private static final URI SETUP = URI.create("https://setup.icloud.com/setup/ws/1/validate");
    private static final URI FMIP = URI.create("https://p12-fmipweb.icloud.com/fmipservice/client/web/refreshClient");

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-28T12:00:00Z"), ZoneOffset.UTC);
    private final CookieJar jar = new CookieJar(clock);

    @Test
    void whenQuotedAndUnquotedValuesThenSentVerbatim() {
        jar.ingest(SETUP, List.of("A=\"quoted\"; Domain=.icloud.com; Path=/; Secure; HttpOnly",
                "B=plain; Domain=icloud.com; Path=/"));

        assertEquals("A=\"quoted\"; B=plain", jar.cookieHeader(FMIP));
    }

    @Test
    void whenMaxAgeZeroThenCookieRemoved() {
        jar.ingest(SETUP, List.of("A=1; Domain=icloud.com; Path=/"));

        jar.ingest(SETUP, List.of("A=; Max-Age=0; Domain=icloud.com; Path=/"));

        assertNull(jar.cookieHeader(SETUP));
    }

    @Test
    void whenExpiresInThePastThenCookieIgnoredAndInTheFutureKept() {
        jar.ingest(SETUP, List.of("Old=1; Expires=Fri, 01 Jan 2021 00:00:00 GMT; Domain=icloud.com; Path=/",
                "New=2; Expires=Fri, 01 Jan 2027 00:00:00 GMT; Domain=icloud.com; Path=/"));

        assertEquals("New=2", jar.cookieHeader(SETUP));
        assertEquals(1, jar.snapshot().size());
    }

    @Test
    void whenCookieExpiresWithTimeThenNoLongerSent() {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-28T12:00:00Z"));
        CookieJar timed = new CookieJar(clock);
        timed.ingest(SETUP, List.of("A=1; Max-Age=60; Domain=icloud.com; Path=/"));
        assertEquals("A=1", timed.cookieHeader(SETUP));

        clock.now = clock.now.plusSeconds(61);

        assertNull(timed.cookieHeader(SETUP));
    }

    @Test
    void whenDomainAndPathDoNotMatchThenCookieNotSent() {
        jar.ingest(SETUP, List.of("Host=1; Path=/setup", "Other=2; Domain=icloud.com; Path=/fmipservice"));

        assertEquals("Host=1", jar.cookieHeader(SETUP));
        assertEquals("Other=2", jar.cookieHeader(FMIP), "the host-only cookie belongs to the other host");
        assertNull(jar.cookieHeader(URI.create("https://idmsa.apple.com/appleauth/auth")));
    }

    @Test
    void whenSecureCookieThenNotSentOverHttp() {
        jar.ingest(SETUP, List.of("S=1; Secure; Domain=icloud.com; Path=/"));

        assertNull(jar.cookieHeader(URI.create("http://setup.icloud.com/x")));
        assertEquals("S=1", jar.cookieHeader(SETUP));
    }

    @Test
    void whenForeignDomainAttributeThenCookieRejected() {
        jar.ingest(SETUP, List.of("X=1; Domain=apple.com"));

        assertTrue(jar.snapshot().isEmpty());
    }

    @Test
    void whenSnapshotLoadedThenRestored() {
        jar.ingest(SETUP, List.of("A=\"1\"; Domain=icloud.com; Path=/; Max-Age=100"));
        CookieJar restored = new CookieJar(clock);

        restored.load(jar.snapshot());

        assertEquals("A=\"1\"", restored.cookieHeader(SETUP));
    }

    @Test
    void whenRemovedByNameThenGone() {
        jar.ingest(SETUP, List.of("A=1; Domain=icloud.com; Path=/", "B=2; Domain=icloud.com; Path=/"));

        jar.remove("A");

        assertEquals("B=2", jar.cookieHeader(SETUP));
    }

    @Test
    void whenLongerPathThenSentFirst() {
        jar.ingest(SETUP, List.of("Short=1; Domain=icloud.com; Path=/", "Long=2; Domain=icloud.com; Path=/setup"));

        assertEquals("Long=2; Short=1", jar.cookieHeader(SETUP));
    }

    @NonNullByDefault({})
    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
