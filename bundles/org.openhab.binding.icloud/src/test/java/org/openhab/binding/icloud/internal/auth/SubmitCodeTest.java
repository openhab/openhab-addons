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
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.icloud.internal.testing.FakeResponse;
import org.openhab.binding.icloud.internal.testing.Fixtures;
import org.openhab.binding.icloud.internal.testing.FlowFixture;
import org.openhab.binding.icloud.internal.testing.ScriptedTransport;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * Tests what follows a code: validation, trust, account login, on the trusted-device and the SMS route.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class SubmitCodeTest {

    private final FlowFixture fixture = new FlowFixture();
    private final ScriptedTransport transport = fixture.transport;
    private SignInFlow flow = fixture.flow(TwoFactorMethod.AUTO);
    private TwoFactorChallenge challenge = new TrustedDeviceChallenge(fixture.session);

    private void open(boolean sms, FakeResponse complete) throws Exception {
        transport.on("PUT", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        transport.on("PUT", "/verify/phone", FakeResponse.of(200));
        Fixtures.Options options = Fixtures.options().bridge(false).devices(!sms).phone(1, "sms", true);
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, options.html()));
        fixture.defaults(complete);
        flow = fixture.flow(sms ? TwoFactorMethod.SMS : TwoFactorMethod.AUTO);
        flow.authenticate();
        challenge = java.util.Objects.requireNonNull(flow.openChallenge());
    }

    @BeforeEach
    void setUp() {
        transport.on("GET", "/2sv/trust", FakeResponse.of(204).header("X-Apple-TwoSV-Trust-Token", "trust-3"));
    }

    @Test
    void whenDeviceCodeAcceptedAndTrustEligibleThenTrustAndLoginFollow() throws Exception {
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.of(204));
        open(false, FlowFixture.twoFactorRequired());

        CodeResult result = flow.submitCode(challenge, "123456");

        assertEquals(new CodeResult.Accepted(), result);
        assertEquals(1, transport.requests("GET", "/2sv/trust").size());
        Map<String, Object> body = JsonUtils
                .toMap(transport.requests("POST", "/verify/trusteddevice/securitycode").get(0).body());
        assertEquals(Map.of("code", "123456"), body.get("securityCode"));
        Map<String, Object> login = JsonUtils.toMap(transport.requests("POST", "/accountLogin").get(0).body());
        assertEquals("trust-3", login.get("trustToken"));
        assertNull(flow.openChallenge());
    }

    @Test
    void whenTrustNotEligibleThenNoTrustRequest() throws Exception {
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        open(false, FakeResponse.of(409));

        assertEquals(new CodeResult.Accepted(), flow.submitCode(challenge, "123456"));

        assertTrue(transport.requests("GET", "/2sv/trust").isEmpty());
    }

    @Test
    void whenValidationAnswers409ThenItContinuesAsSuccess() throws Exception {
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.of(409));
        open(false, FlowFixture.twoFactorRequired());

        assertEquals(new CodeResult.Accepted(), flow.submitCode(challenge, "123456"));
    }

    @Test
    void whenCodeAcceptedButSessionUntrustedThenUntrusted() throws Exception {
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        transport.on("POST", "/accountLogin", FakeResponse.of(200, Fixtures.accountData(false, false)));
        open(false, FlowFixture.twoFactorRequired());

        assertEquals(new CodeResult.Untrusted(), flow.submitCode(challenge, "123456"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "400|{}|WrongCode", "412|{}|ApiError", "503|{}|Temporary",
            "423|{\"securityCodeLocked\":true}|Locked", "404|{}|ApiError" })
    void whenValidationFailsThenResultIsMappedAndNoTrustFollows(int status, String body, String expected)
            throws Exception {
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.of(status, body));
        open(false, FlowFixture.twoFactorRequired());

        CodeResult result = flow.submitCode(challenge, "123456");

        assertEquals(expected, result.getClass().getSimpleName());
        assertTrue(transport.requests("GET", "/2sv/trust").isEmpty());
        assertTrue(transport.requests("POST", "/accountLogin").isEmpty());
        assertNull(flow.openChallenge());
    }

    @Test
    void whenNetworkFailsDuringValidationThenTemporary() throws Exception {
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.failure(new IOException("down")));
        open(false, FlowFixture.twoFactorRequired());

        assertEquals(new CodeResult.Temporary(), flow.submitCode(challenge, "123456"));
    }

    @Test
    void whenSmsCodeThenThePhonePayloadIsSentWithTheCode() throws Exception {
        transport.on("POST", "/verify/phone/securitycode", FakeResponse.of(200));
        open(true, FlowFixture.twoFactorRequired());

        assertEquals(new CodeResult.Accepted(), flow.submitCode(challenge, "654321"));

        Map<String, Object> body = JsonUtils
                .toMap(transport.requests("POST", "/verify/phone/securitycode").get(0).body());
        assertEquals(Map.of("id", 1.0, "nonFTEU", true), body.get("phoneNumber"));
        assertEquals(Map.of("code", "654321"), body.get("securityCode"));
        assertEquals("sms", body.get("mode"));
    }

    @Test
    void whenChallengeAlreadyReplacedThenCodeIsStale() throws Exception {
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.of(200));
        open(false, FlowFixture.twoFactorRequired());
        TwoFactorChallenge old = challenge;
        flow.startNewChallenge();

        assertEquals(new CodeResult.Stale(), flow.submitCode(old, "123456"));
        assertEquals(0, transport.requests("POST", "/verify/trusteddevice/securitycode").size());
    }

    @Test
    void whenChallengeIsUsedTwiceThenSecondSubmitIsEnded() throws Exception {
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.of(400, "{}"));
        open(false, FlowFixture.twoFactorRequired());

        challenge.submit("111111");

        assertEquals(new CodeResult.ChallengeEnded(), challenge.submit("222222"));
        assertEquals(1, transport.requests("POST", "/verify/trusteddevice/securitycode").size());
    }

    @ParameterizedTest
    @CsvSource({ "false,/verify/trusteddevice/securitycode", "true,/verify/phone/securitycode" })
    void whenValidationAnswers412WithLocationThenRepairRequiredOnDeviceAndSmsRoute(boolean sms, String path)
            throws Exception {
        transport.on("POST", path, FakeResponse.of(412).header("Location", "https://idmsa.apple.com/repair"));
        open(sms, FlowFixture.twoFactorRequired());

        assertEquals(new CodeResult.RepairRequired(), flow.submitCode(challenge, "123456"));
        assertTrue(transport.requests().stream().noneMatch(r -> r.uri().contains("repair")), "no repair request");
    }

    @ParameterizedTest
    @CsvSource({ "false,/verify/trusteddevice/securitycode", "true,/verify/phone/securitycode" })
    void whenValidationAnswers412WithoutLocationThenApiErrorOnDeviceAndSmsRoute(boolean sms, String path)
            throws Exception {
        transport.on("POST", path, FakeResponse.of(412));
        open(sms, FlowFixture.twoFactorRequired());

        assertEquals(new CodeResult.ApiError(412), flow.submitCode(challenge, "123456"));
    }
}
