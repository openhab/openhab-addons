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

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.icloud.internal.testing.FakeResponse;
import org.openhab.binding.icloud.internal.testing.ScriptedTransport;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.binding.icloud.internal.utilities.Pair;
import org.openhab.core.storage.Storage;
import org.openhab.core.test.storage.VolatileStorage;

/**
 * Tests {@link ICloudSession}: persistence, header capture, identity, redirects and resets.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class ICloudSessionTest {

    private static final String IDMSA = "https://idmsa.apple.com/appleauth/auth/signin/init";
    private static final String SETUP = "https://setup.icloud.com/setup/ws/1/validate";

    private final Storage<String> storage = new VolatileStorage<>();
    private final ScriptedTransport transport = new ScriptedTransport();

    private ICloudSession newSession() {
        return new ICloudSession(storage, transport, Duration.ofSeconds(5));
    }

    private Map<String, Object> stored() {
        return java.util.Objects.requireNonNull(JsonUtils.toMap(storage.get(ICloudSession.SESSION_DATA_KEY)));
    }

    @Test
    void whenResponseChangesSessionThenRestartRestoresIt() throws Exception {
        transport.on("POST", "/validate",
                FakeResponse.of(200).header("Set-Cookie", "X-APPLE-WEBAUTH-TOKEN=\"tok\"; Domain=icloud.com; Path=/")
                        .header("Set-Cookie", "X-APPLE-WEB-ID=plain; Domain=icloud.com; Path=/; Max-Age=1000")
                        .header("X-Apple-Session-Token", "session-1").header("X-Apple-TwoSV-Trust-Token", "trust-1")
                        .header("scnt", "scnt-1").header("X-Apple-ID-Session-Id", "sid-1")
                        .header("X-Apple-Auth-Attributes", "attrs-1").header("X-Apple-ID-Account-Country", "DEU"));
        ICloudSession first = newSession();
        first.exchange("POST", SETUP, null, null);

        ICloudSession restarted = newSession();

        assertEquals("session-1", restarted.getSessionToken());
        assertEquals("trust-1", restarted.getTrustToken());
        assertEquals("scnt-1", stored().get("scnt"));
        assertEquals("sid-1", stored().get("sessionId"));
        assertEquals("attrs-1", stored().get("authAttributes"));
        assertEquals("DEU", restarted.getAccountCountry());
        assertEquals(first.getClientId(), restarted.getClientId());
        restarted.exchange("POST", SETUP, null, null);
        String cookie = transport.requests().get(1).header("Cookie");
        assertTrue(cookie.contains("X-APPLE-WEBAUTH-TOKEN=\"tok\""), cookie);
        assertTrue(cookie.contains("X-APPLE-WEB-ID=plain"), cookie);
        assertEquals(2, stored().get("version") instanceof Number n ? n.intValue() : -1);
    }

    @Test
    void whenStoredDataFromOlderVersionThenItLoadsAndClientIdIsGenerated() {
        storage.put(ICloudSession.SESSION_DATA_KEY,
                "{\"scnt\":\"old-scnt\",\"sessionToken\":\"old-token\",\"trustToken\":\"old-trust\"}");

        ICloudSession session = newSession();

        assertEquals("old-token", session.getSessionToken());
        assertEquals("old-trust", session.getTrustToken());
        assertEquals(36, session.getClientId().length());
        session.bindAccount(ICloudSession.accountHash("user@example.com"));
        assertEquals("old-trust", session.getTrustToken(), "legacy data adopts the configured account");
    }

    @Test
    void whenAppleIdChangedThenEverythingIsDiscarded() throws Exception {
        transport.on("POST", "/validate", FakeResponse.of(200).header("X-Apple-Session-Token", "s")
                .header("X-Apple-TwoSV-Trust-Token", "t").header("Set-Cookie", "A=1; Domain=icloud.com; Path=/"));
        ICloudSession session = newSession();
        session.bindAccount(ICloudSession.accountHash("x@example.com"));
        session.exchange("POST", SETUP, null, null);
        String clientId = session.getClientId();

        ICloudSession other = newSession();
        other.bindAccount(ICloudSession.accountHash("y@example.com"));

        assertNull(other.getSessionToken());
        assertNull(other.getTrustToken());
        assertNotEquals(clientId, other.getClientId());
        assertTrue(((List<?>) stored().get("cookies")).isEmpty());
    }

    @Test
    void whenSameAppleIdWithOtherCaseThenSessionIsKept() {
        assertEquals(ICloudSession.accountHash("User@Example.com "), ICloudSession.accountHash("user@example.com"));
    }

    @Test
    void whenErrorResponseCarriesNewHeadersThenNextIdmsaRequestUsesThem() throws Exception {
        transport.on("POST", "/signin/init",
                FakeResponse.of(409).header("scnt", "new-scnt").header("X-Apple-ID-Session-Id", "new-sid"),
                FakeResponse.of(200));
        ICloudSession session = newSession();

        session.exchange("POST", IDMSA, "{}", null);
        session.exchange("POST", IDMSA, "{}", null);

        assertEquals("new-scnt", transport.requests().get(1).header("scnt"));
        assertEquals("new-sid", transport.requests().get(1).header("X-Apple-ID-Session-Id"));
    }

    @Test
    void whenRequestToIdmsaThenIdentityHeadersAndOverridesApply() throws Exception {
        transport.on("GET", "/auth", FakeResponse.of(200));
        ICloudSession session = newSession();
        session.setDefaultHeaders(Pair.of("Origin", "https://www.icloud.com"));

        session.exchange("GET", "https://idmsa.apple.com/appleauth/auth", null,
                List.of(Pair.of("accept", "text/html")));

        ScriptedTransport.Recorded request = transport.requests().get(0);
        assertEquals(session.getClientId(), request.header("X-Apple-Frame-Id"));
        assertEquals("https://idmsa.apple.com", request.header("Origin"));
        assertEquals("text/html", request.header("Accept"));
        assertTrue(request.has("User-Agent"));
    }

    @Test
    void whenRequestToSetupThenClientParametersAreAppended() throws Exception {
        transport.on("POST", "/validate", FakeResponse.of(200));
        transport.on("POST", "/refreshClient", FakeResponse.of(200));
        ICloudSession session = newSession();
        session.setDsid("12345");

        session.exchange("POST", SETUP, null, null);
        session.exchange("POST", "https://p12-fmipweb.icloud.com:443/fmipservice/client/web/refreshClient?a=b", null,
                null);

        String setup = transport.requests().get(0).uri();
        assertTrue(setup.contains("clientBuildNumber=2642Build23"), setup);
        assertTrue(setup.contains("clientId=" + session.getClientId()), setup);
        assertTrue(setup.contains("dsid=12345"), setup);
        String fmip = transport.requests().get(1).uri();
        assertTrue(fmip.contains("?a=b&clientBuildNumber=2638Build19"), fmip);
    }

    @Test
    void whenRedirectThenCookiesOfEveryHopAreKeptAndMethodChanges() throws Exception {
        transport.on("POST", "/start", FakeResponse.of(302).header("Location", "https://setup.icloud.com/next")
                .header("Set-Cookie", "Hop=1; Domain=icloud.com; Path=/"));
        transport.on("GET", "/next", FakeResponse.of(200, "done"));
        ICloudSession session = newSession();

        SessionResponse response = session.exchange("POST", "https://setup.icloud.com/start", "{}", null);

        assertEquals("done", response.body());
        assertEquals("Hop=1", transport.requests().get(1).header("Cookie"));
        assertEquals("", transport.requests().get(1).body());
    }

    @Test
    void whenRedirectLoopsThenItStopsAfterFiveHops() throws Exception {
        transport.on("GET", "/loop", FakeResponse.of(302).header("Location", "https://setup.icloud.com/loop"));
        ICloudSession session = newSession();

        assertEquals(302, session.exchange("GET", "https://setup.icloud.com/loop", null, null).statusCode());
        assertEquals(6, transport.requests().size(), "the first request plus 5 hops");
    }

    @ParameterizedTest
    @CsvSource({ "https://www.icloud.com/x", "https://icloud.com/x", "https://idmsa.apple.com/x", "https://apple.com/x",
            "https://P12-SETUP.ICLOUD.COM/x" })
    void whenRedirectGoesToAppleOrIcloudHostThenItIsFollowed(String target) throws Exception {
        transport.on("GET", "/start", FakeResponse.of(302).header("Location", target));
        transport.on("GET", "/x", FakeResponse.of(200, "done"));
        ICloudSession session = newSession();

        assertEquals("done", session.exchange("GET", "https://setup.icloud.com/start", null, null).body());
    }

    @ParameterizedTest
    @CsvSource({ "http://setup.icloud.com/x", "https://evil.example/x", "https://apple.com.evil.example/x",
            "https://evilicloud.com/x", "https://icloud.com.evil.example/x", "ftp://setup.icloud.com/x" })
    void whenRedirectGoesElsewhereThenItFailsAndNothingIsSent(String target) throws Exception {
        transport.on("GET", "/start", FakeResponse.of(302).header("Location", target));
        ICloudSession session = newSession();

        assertThrows(IOException.class, () -> session.exchange("GET", "https://setup.icloud.com/start", null, null));

        assertEquals(1, transport.requests().size(), "no request to the target");
    }

    @Test
    void whenStatusOfThreeHundredOrMoreThenPostThrows() throws Exception {
        transport.on("POST", "/validate", FakeResponse.of(421, "{\"secret\":1}"), FakeResponse.of(503));
        ICloudSession session = newSession();

        ICloudApiResponseException auth = assertThrows(ICloudApiAuthenticationException.class,
                () -> session.post(SETUP, null, null));
        ICloudApiResponseException server = assertThrows(ICloudApiResponseException.class,
                () -> session.post(SETUP, null, null));

        assertEquals(421, auth.getStatusCode());
        assertFalse(auth.toString().contains("secret"), "toString does not print the body");
        assertEquals("{\"secret\":1}", auth.getBody());
        assertEquals(503, server.getStatusCode());
        assertFalse(server instanceof ICloudApiAuthenticationException);
    }

    @Test
    void whenTransientResetThenOnlySignInValuesAreDiscarded() throws Exception {
        transport.on("POST", "/validate",
                FakeResponse.of(200).header("scnt", "s").header("X-Apple-ID-Session-Id", "i")
                        .header("X-Apple-Auth-Attributes", "a").header("X-Apple-Session-Token", "st")
                        .header("X-Apple-TwoSV-Trust-Token", "tt")
                        .header("Set-Cookie", "X-APPLE-WEBAUTH-HSA-TRUST=h; Domain=icloud.com; Path=/")
                        .header("Set-Cookie", "Other=o; Domain=icloud.com; Path=/"));
        ICloudSession session = newSession();
        session.exchange("POST", SETUP, null, null);
        String clientId = session.getClientId();

        session.resetTransient();

        Map<String, Object> data = stored();
        assertNull(data.get("scnt"));
        assertNull(data.get("sessionId"));
        assertNull(data.get("authAttributes"));
        assertNull(session.getSessionToken());
        assertEquals("tt", session.getTrustToken());
        assertEquals(2, ((List<?>) data.get("cookies")).size());
        assertEquals(clientId, session.getClientId());
    }

    @Test
    void whenTrustDiscardedThenSignInValuesStayAndTrustCookieGoes() throws Exception {
        transport.on("POST", "/validate",
                FakeResponse.of(200).header("scnt", "s").header("X-Apple-TwoSV-Trust-Token", "tt")
                        .header("Set-Cookie", "X-APPLE-WEBAUTH-HSA-TRUST=h; Domain=icloud.com; Path=/")
                        .header("Set-Cookie", "Other=o; Domain=icloud.com; Path=/"));
        ICloudSession session = newSession();
        session.exchange("POST", SETUP, null, null);

        session.discardTrust();

        assertEquals("s", stored().get("scnt"));
        assertNull(session.getTrustToken());
        assertEquals(1, ((List<?>) stored().get("cookies")).size());
    }

    @Test
    void whenClosedThenNothingIsPersistedAnymore() throws Exception {
        transport.on("POST", "/validate", FakeResponse.of(200).header("scnt", "late"));
        ICloudSession session = newSession();
        session.close();

        session.exchange("POST", SETUP, null, null);

        assertNull(storage.get(ICloudSession.SESSION_DATA_KEY));
    }

    @Test
    void whenDataIsDeletedThenALaterResponseDoesNotStoreItAgain() throws Exception {
        transport.on("POST", "/validate", FakeResponse.of(200).header("scnt", "late"));
        ICloudSession session = newSession();
        session.exchange("POST", SETUP, null, null);
        assertNotNull(storage.get(ICloudSession.SESSION_DATA_KEY));

        session.deleteData();
        session.exchange("POST", SETUP, null, null);

        assertNull(storage.get(ICloudSession.SESSION_DATA_KEY));
    }

    @Test
    void whenTransportFailsThenIoExceptionPropagatesAndStateStays() throws Exception {
        transport.on("POST", "/validate", FakeResponse.failure(new IOException("down")));
        ICloudSession session = newSession();

        assertThrows(IOException.class, () -> session.exchange("POST", SETUP, null, null));
    }

    @Test
    void whenTrustEligibleHeaderThenFlagIsTransient() throws Exception {
        transport.on("POST", "/signin/init", FakeResponse.of(409).header("X-Apple-TwoSV-Trust-Eligible", "true"));
        ICloudSession session = newSession();

        session.exchange("POST", IDMSA, "{}", null);

        assertTrue(session.isTrustEligible());
        assertFalse(newSession().isTrustEligible());
        session.resetTransient();
        assertFalse(session.isTrustEligible());
    }

    @Test
    void whenHashcashHeadersThenChallengeIsCaptured() throws Exception {
        transport.on("GET", "/authorize/signin",
                FakeResponse.of(200).header("X-Apple-HC-Challenge", "abc").header("X-APPLE-HC-BITS", "10"));
        ICloudSession session = newSession();

        session.exchange("GET", "https://idmsa.apple.com/appleauth/auth/authorize/signin", null, null);

        assertEquals(new ICloudSession.Hashcash(10, "abc"), session.getHashcash());
    }
}
