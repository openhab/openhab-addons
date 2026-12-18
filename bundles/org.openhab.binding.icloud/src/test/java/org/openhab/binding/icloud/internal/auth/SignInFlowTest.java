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
package org.openhab.binding.icloud.internal.auth;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.icloud.internal.ICloudApiAuthenticationException;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.testing.FakeResponse;
import org.openhab.binding.icloud.internal.testing.Fixtures;
import org.openhab.binding.icloud.internal.testing.FlowFixture;
import org.openhab.binding.icloud.internal.testing.LogCapture;
import org.openhab.binding.icloud.internal.testing.ScriptedTransport;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * Tests {@link SignInFlow}: restore, trusted re-login, classification and the start of a 2-FA.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class SignInFlowTest {

    private final FlowFixture fixture = new FlowFixture();
    private final ScriptedTransport transport = fixture.transport;

    private static String optionsPage() {
        return Fixtures.options().bridge(false).devices(true).phone(1, "sms", false).html();
    }

    @Test
    void whenStoredSessionIsValidThenOnlyValidateIsSent() throws Exception {
        fixture.withStoredSession();
        transport.on("POST", "/validate", FakeResponse.of(200, Fixtures.accountData(true, false)));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        assertEquals(new AuthResult.Authenticated(), flow.authenticate());

        assertEquals(1, transport.requests().size());
        assertTrue(transport.requests().get(0).uri().contains("/validate"));
        assertNotNull(flow.accountData());
    }

    @Test
    void whenValidateAnswers421ThenTrustedReloginWithBothTokensAndNoCode() throws Exception {
        fixture.withStoredSession();
        transport.on("POST", "/validate",
                FakeResponse.of(421, "{\"trustTokens\":[\"" + Fixtures.TRUST_TOKEN + "\",\"other-token\"]}"));
        fixture.defaults(FlowFixture.signedIn());
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        assertEquals(new AuthResult.Authenticated(), flow.authenticate());

        ScriptedTransport.Recorded complete = transport.requests("POST", "/signin/complete").get(0);
        Map<String, Object> body = JsonUtils.toMap(complete.body());
        assertEquals(List.of(Fixtures.TRUST_TOKEN, "other-token"), body.get("trustTokens"));
        assertTrue(complete.has("scnt"), "session headers of the preflight are sent");
        assertEquals("scnt-0", complete.header("scnt"));
        Map<String, Object> login = JsonUtils.toMap(transport.requests("POST", "/accountLogin").get(0).body());
        assertEquals("session-2", login.get("dsWebAuthToken"));
        assertEquals("trust-2", login.get("trustToken"));
        assertTrue(transport.requests("PUT", "/verify").isEmpty());
        assertEquals("synthetic-requestor-id",
                transport.requests("POST", "/signin/complete").get(0).header("X-Apple-App-Id"));
    }

    @Test
    void whenNoSessionStoredThenSignInStartsAtOnceAndQueriesCarryClientId() throws Exception {
        fixture.defaults(FlowFixture.signedIn());
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        flow.authenticate();

        assertTrue(transport.requests("POST", "/validate").isEmpty());
        String preflight = transport.requests("GET", "/authorize/signin").get(0).uri();
        assertTrue(preflight.contains("frame_id=" + fixture.session.getClientId()), preflight);
        assertTrue(preflight.contains("authVersion=latest"), preflight);
    }

    @Test
    void whenTrustNoLongerAcceptedThenTwoFactorStartsOnTheDeviceRoute() throws Exception {
        fixture.withStoredSession();
        transport.on("POST", "/validate", FakeResponse.of(421, "{}"));
        transport.on("PUT", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, optionsPage()));
        fixture.defaults(FlowFixture.twoFactorRequired());
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.APPLE_DEVICE, null)), result);
        assertNotNull(flow.openChallenge());
        assertEquals("text/html", transport.requests("GET", "/appleauth/auth$").get(0).header("Accept"));
    }

    @Test
    void whenTrustReloginYieldsUntrustedSessionThenTrustIsDiscardedAndTwoFactorStarts() throws Exception {
        fixture.withStoredSession();
        transport.on("POST", "/validate", FakeResponse.of(421, "{}"));
        transport.on("POST", "/accountLogin", FakeResponse.of(200, Fixtures.accountData(false, true)));
        transport.on("PUT", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, optionsPage()));
        fixture.defaults(FlowFixture.signedIn());
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        AuthResult result = flow.authenticate();

        assertInstanceOf(AuthResult.CodeRequired.class, result);
        assertEquals(1, transport.requests("POST", "/signin/init").size(), "no second sign-in");
        assertNull(fixture.session.getTrustToken(), "the trust token Apple did not accept is discarded");
    }

    @Test
    void whenSignInAgainThenNoValidateAndTheStoredTrustTokenIsSent() throws Exception {
        fixture.withStoredSession();
        fixture.defaults(FlowFixture.signedIn());
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        assertEquals(new AuthResult.Authenticated(), flow.signInAgain());

        assertTrue(transport.requests("POST", "/validate").isEmpty());
        Map<String, Object> body = JsonUtils.toMap(transport.requests("POST", "/signin/complete").get(0).body());
        assertEquals(List.of(Fixtures.TRUST_TOKEN), body.get("trustTokens"));
        assertEquals(1, transport.requests("POST", "/accountLogin").size());
    }

    @Test
    void whenSignInAgainAsksForEscrowThenProofAndAccountLoginFollow() throws Exception {
        fixture.withStoredSession();
        transport.on("POST", "/escrow/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/escrow/complete", FakeResponse.of(200));
        fixture.defaults(FakeResponse.of(409, "{\"authType\":\"hsa2\"}").header("X-Apple-PDP", "true"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        assertEquals(new AuthResult.Authenticated(), flow.signInAgain());

        assertTrue(transport.requests("POST", "/validate").isEmpty());
        assertEquals(1, transport.requests("POST", "/escrow/complete").size());
        assertEquals(1, transport.requests("POST", "/accountLogin").size());
    }

    @Test
    void whenSignInAgainAndTrustIsNotAcceptedThenTwoFactorStarts() throws Exception {
        fixture.withStoredSession();
        transport.on("PUT", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, optionsPage()));
        fixture.defaults(FlowFixture.twoFactorRequired());
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        AuthResult result = flow.signInAgain();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.APPLE_DEVICE, null)), result);
        assertTrue(transport.requests("POST", "/validate").isEmpty());
        assertNotNull(flow.openChallenge());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "401|{}|INVALID_CREDENTIALS",
            "403|{\"serviceErrors\":[{\"code\":\"-20209\"}]}|ACCOUNT_LOCKED",
            "403|{\"serviceErrors\":[{\"code\":\"-23101\"}]}|ACCOUNT_LOCKED",
            "403|{\"serviceErrors\":[{\"code\":\"-20755\"}]}|ACCOUNT_LOCKED", "403|{}|REJECTED",
            "412|{}|REPAIR_REQUIRED", "400|{}|REJECTED" })
    void whenCompleteIsRejectedThenItIsClassifiedByStatusAndCode(int status, String body, SignInFailure expected)
            throws Exception {
        fixture.defaults(FakeResponse.of(status, body));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(expected, e.getFailure());
        assertTrue(transport.requests("POST", "/repair").isEmpty(), "no repair request");
        assertTrue(transport.requests("GET", "/appleauth/auth$").isEmpty(), "no 2-FA options requested");
    }

    @Test
    void whenInitAnswers401ThenInvalidCredentials() throws Exception {
        transport.on("POST", "/signin/init", FakeResponse.of(401, "{}"));
        fixture.defaults(FlowFixture.signedIn());

        SignInException e = assertThrows(SignInException.class,
                () -> fixture.flow(TwoFactorMethod.AUTO).authenticate());

        assertEquals(SignInFailure.INVALID_CREDENTIALS, e.getFailure());
    }

    @Test
    void whenASignInStepIsRejectedWithAServiceErrorCodeThenStepStatusAndCodeAreLoggedWithoutTheMessage()
            throws Exception {
        transport.on("POST", "/signin/init",
                FakeResponse.of(400, "{\"serviceErrors\":[{\"code\":\"-20101\",\"message\":\"Some message\"}]}"));
        fixture.defaults(FlowFixture.signedIn());

        try (LogCapture log = new LogCapture("org.openhab.binding.icloud")) {
            SignInException e = assertThrows(SignInException.class,
                    () -> fixture.flow(TwoFactorMethod.AUTO).authenticate());

            assertEquals(SignInFailure.REJECTED, e.getFailure());
            assertEquals("400", e.getDetail());
            assertTrue(log.debugMessages().stream()
                    .anyMatch(m -> m.contains("signin/init") && m.contains("400") && m.contains("-20101")), log.text());
            assertFalse(log.text().contains("Some message"), log.text());
        }
    }

    @Test
    void whenARejectedAnswerHasNoServiceErrorsThenStepAndStatusAreLoggedWithoutTheBody() throws Exception {
        fixture.defaults(FakeResponse.of(400, "{\"authType\":\"BODYVALUE\"}"));

        try (LogCapture log = new LogCapture("org.openhab.binding.icloud")) {
            SignInException e = assertThrows(SignInException.class,
                    () -> fixture.flow(TwoFactorMethod.AUTO).authenticate());

            assertEquals(SignInFailure.REJECTED, e.getFailure());
            assertTrue(log.debugMessages().stream().anyMatch(m -> m.contains("signin/complete") && m.contains("400")),
                    log.text());
            assertFalse(log.text().contains("BODYVALUE"), log.text());
            assertFalse(log.text().contains("authType"), log.text());
        }
    }

    @Test
    void whenPasswordOnDemandThenUnsupportedFlowNamesIt() throws Exception {
        fixture.defaults(FakeResponse.of(409).header("X-Apple-ODP", "x"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(SignInFailure.UNSUPPORTED_FLOW, e.getFailure());
        assertEquals("ODP", e.getDetail());
        assertNull(flow.openChallenge());
        assertTrue(transport.requests("PUT", "/verify").isEmpty());
        assertTrue(transport.requests("POST", "/escrow").isEmpty());
    }

    @ParameterizedTest
    @CsvSource({ "EDP", "PDP" })
    void whenEscrowHeaderThenPasswordProofIsSentAndLoginEndsWithoutCode(String flowName) throws Exception {
        transport.on("POST", "/escrow/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/escrow/complete", FakeResponse.of(200).header("X-Apple-Session-Token", "session-3"));
        fixture.defaults(FakeResponse.of(409, "{\"authType\":\"hsa2\"}").header("X-Apple-" + flowName, "true")
                .header("X-Apple-Session-Token", "session-2"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        assertEquals(new AuthResult.Authenticated(), flow.authenticate());

        Map<String, Object> init = JsonUtils.toMap(transport.requests("POST", "/escrow/init").get(0).body());
        assertEquals("", init.get("accountName"));
        assertEquals(List.of("s2k", "s2k_fo"), init.get("protocols"));
        Map<String, Object> complete = JsonUtils.toMap(transport.requests("POST", "/escrow/complete").get(0).body());
        assertEquals(Set.of("m1", "m2", "c", "k"), complete.keySet());
        Map<String, Object> login = JsonUtils.toMap(transport.requests("POST", "/accountLogin").get(0).body());
        assertEquals("session-3", login.get("dsWebAuthToken"), "the session token of the escrow answer is used");
        assertTrue(transport.requests("GET", "/2sv/trust").isEmpty(), "not trust-eligible");
        assertTrue(transport.requests("PUT", "/verify").isEmpty());
        assertTrue(transport.requests("GET", "/appleauth/auth$").isEmpty(), "no 2-FA options");
        assertNull(flow.openChallenge());
    }

    @Test
    void whenEscrowAndTrustEligibleThenSessionIsTrustedBeforeAccountLogin() throws Exception {
        transport.on("POST", "/escrow/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/escrow/complete", FakeResponse.of(200));
        transport.on("GET", "/2sv/trust", FakeResponse.of(204).header("X-Apple-TwoSV-Trust-Token", "trust-3"));
        fixture.defaults(
                FakeResponse.of(409).header("X-Apple-PDP", "true").header("X-Apple-TwoSV-Trust-Eligible", "true"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        assertEquals(new AuthResult.Authenticated(), flow.authenticate());

        assertEquals(1, transport.requests("GET", "/2sv/trust").size());
        Map<String, Object> login = JsonUtils.toMap(transport.requests("POST", "/accountLogin").get(0).body());
        assertEquals("trust-3", login.get("trustToken"));
    }

    @Test
    void whenEscrowIsRejectedThenInvalidCredentialsAndNoAccountLogin() throws Exception {
        transport.on("POST", "/escrow/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/escrow/complete", FakeResponse.of(401, "{}"));
        fixture.defaults(FakeResponse.of(409).header("X-Apple-PDP", "true"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(SignInFailure.INVALID_CREDENTIALS, e.getFailure());
        assertTrue(transport.requests("POST", "/accountLogin").isEmpty());
        assertTrue(transport.requests("PUT", "/verify").isEmpty());
    }

    @Test
    void whenEscrowSessionIsStillUntrustedThenTrustIsDiscardedAndTwoFactorStarts() throws Exception {
        transport.on("POST", "/escrow/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/escrow/complete", FakeResponse.of(200));
        transport.on("POST", "/accountLogin", FakeResponse.of(200, Fixtures.accountData(false, true)));
        transport.on("PUT", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, optionsPage()));
        fixture.defaults(FakeResponse.of(409).header("X-Apple-PDP", "true"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.APPLE_DEVICE, null)), result);
        assertNotNull(flow.openChallenge());
        assertEquals(1, transport.requests("POST", "/escrow/complete").size());
    }

    @ParameterizedTest
    @CsvSource({ "500", "503" })
    void whenEscrowCompleteAnswers5xxThenItIsRethrownAndNoAccountLogin(int status) throws Exception {
        transport.on("POST", "/escrow/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/escrow/complete", FakeResponse.of(status));
        fixture.defaults(FakeResponse.of(409).header("X-Apple-PDP", "true"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        ICloudApiResponseException e = assertThrows(ICloudApiResponseException.class, flow::authenticate);

        assertEquals(status, e.getStatusCode());
        assertTrue(transport.requests("POST", "/accountLogin").isEmpty());
    }

    @Test
    void whenTrustAfterEscrowFailsThenLoginIsRejectedWithoutAccountLogin() throws Exception {
        transport.on("POST", "/escrow/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/escrow/complete", FakeResponse.of(200));
        transport.on("GET", "/2sv/trust", FakeResponse.of(400));
        fixture.defaults(
                FakeResponse.of(409).header("X-Apple-PDP", "true").header("X-Apple-TwoSV-Trust-Eligible", "true"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(SignInFailure.REJECTED, e.getFailure());
        assertEquals("400", e.getDetail());
        assertTrue(transport.requests("POST", "/accountLogin").isEmpty());
    }

    @Test
    void whenEscrowInitSendsScntThenEscrowCompleteCarriesIt() throws Exception {
        transport.on("POST", "/escrow/init", FakeResponse.of(200, Fixtures.signInInit(1000)).header("scnt", "scnt-e"));
        transport.on("POST", "/escrow/complete", FakeResponse.of(200));
        fixture.defaults(FakeResponse.of(409).header("X-Apple-PDP", "true"));

        fixture.flow(TwoFactorMethod.AUTO).authenticate();

        assertEquals("scnt-e", transport.requests("POST", "/escrow/complete").get(0).header("scnt"));
    }

    @ParameterizedTest
    @CsvSource({ "500", "503" })
    void whenEscrowInitAnswers5xxThenItIsRethrownAndNoAccountLogin(int status) throws Exception {
        transport.on("POST", "/escrow/init", FakeResponse.of(status));
        fixture.defaults(FakeResponse.of(409).header("X-Apple-PDP", "true"));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        ICloudApiResponseException e = assertThrows(ICloudApiResponseException.class, flow::authenticate);

        assertEquals(status, e.getStatusCode());
        assertTrue(transport.requests("POST", "/escrow/complete").isEmpty());
        assertTrue(transport.requests("POST", "/accountLogin").isEmpty());
    }

    @ParameterizedTest
    @CsvSource({ "500", "503" })
    void whenInitAnswers5xxThenNothingIsResetAndNoSrpFollows(int status) throws Exception {
        fixture.withStoredSession();
        transport.on("POST", "/validate", FakeResponse.of(421, "{}"));
        transport.on("POST", "/signin/init", FakeResponse.of(status));
        fixture.defaults(FlowFixture.signedIn());

        ICloudApiResponseException e = assertThrows(ICloudApiResponseException.class,
                () -> fixture.flow(TwoFactorMethod.AUTO).authenticate());

        assertEquals(status, e.getStatusCode());
        assertFalse(e instanceof ICloudApiAuthenticationException, "500 is not an authentication error");
        assertTrue(transport.requests("POST", "/signin/complete").isEmpty());
        assertEquals(Fixtures.TRUST_TOKEN, fixture.session.getTrustToken());
    }

    @Test
    void whenValidateAnswers503ThenNoSrpIsStartedAndSessionStays() throws Exception {
        fixture.withStoredSession();
        transport.on("POST", "/validate", FakeResponse.of(503));
        SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);

        assertThrows(ICloudApiResponseException.class, flow::authenticate);

        assertEquals(1, transport.requests().size());
        assertEquals(Fixtures.SESSION_TOKEN, fixture.session.getSessionToken());
    }

    @Test
    void whenNetworkFailsThenIoExceptionPropagates() throws Exception {
        fixture.withStoredSession();
        transport.on("POST", "/validate", FakeResponse.failure(new IOException("down")));

        assertThrows(IOException.class, () -> fixture.flow(TwoFactorMethod.AUTO).authenticate());
    }

    @Test
    void whenAccountLoginNeedsRepairThenRepairRequired() throws Exception {
        transport.on("POST", "/accountLogin", FakeResponse.of(200,
                Fixtures.accountData(true, false).replace("\"isRepairNeeded\":false", "\"isRepairNeeded\":true")));
        fixture.defaults(FlowFixture.signedIn());

        SignInException e = assertThrows(SignInException.class,
                () -> fixture.flow(TwoFactorMethod.AUTO).authenticate());

        assertEquals(SignInFailure.REPAIR_REQUIRED, e.getFailure());
    }

    @Test
    void whenHashcashChallengeInPreflightThenCompleteCarriesStamp() throws Exception {
        transport.on("GET", "/authorize/signin",
                FakeResponse.of(200, Fixtures.signInPage("challenge-1", 4)).header("scnt", "scnt-0"));
        fixture.defaults(FlowFixture.signedIn());

        fixture.flow(TwoFactorMethod.AUTO).authenticate();

        String stamp = transport.requests("POST", "/signin/complete").get(0).header("X-APPLE-HC");
        assertTrue(stamp.startsWith("1:4:"), stamp);
        assertTrue(transport.requests("POST", "/signin/init").get(0).header("X-APPLE-HC").isEmpty());
    }

    @Test
    void whenHashcashNeedsMoreThanTheMaximumOfBitsThenSignInFailsClassifiedWithoutComputing() throws Exception {
        transport.on("GET", "/authorize/signin", FakeResponse.of(200, Fixtures.signInPage("challenge-1", 33)));
        fixture.defaults(FlowFixture.signedIn());

        SignInException e = assertThrows(SignInException.class,
                () -> fixture.flow(TwoFactorMethod.AUTO).authenticate());

        assertEquals(SignInFailure.UNSUPPORTED_CHALLENGE, e.getFailure());
        assertTrue(transport.requests("POST", "/signin/complete").isEmpty());
    }

    @Test
    void whenNoHashcashChallengeThenNoStamp() throws Exception {
        fixture.defaults(FlowFixture.signedIn());

        fixture.flow(TwoFactorMethod.AUTO).authenticate();

        assertFalse(transport.requests("POST", "/signin/complete").get(0).has("X-APPLE-HC"));
    }

    @Test
    void whenLocationHeaderLeavesIdmsaThenDefaultPathIsUsed() throws Exception {
        transport.on("GET", "evil.example.com", FakeResponse.of(200, "x"));
        transport.on("PUT", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, optionsPage()));
        fixture.defaults(FlowFixture.twoFactorRequired().header("Location", "https://evil.example.com/auth"));

        fixture.flow(TwoFactorMethod.AUTO).authenticate();

        assertTrue(transport.requests().stream().noneMatch(r -> r.uri().contains("evil.example.com")));
    }
}
