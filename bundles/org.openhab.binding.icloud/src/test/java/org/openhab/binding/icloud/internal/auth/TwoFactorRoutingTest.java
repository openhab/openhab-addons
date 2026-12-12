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

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.testing.FakeResponse;
import org.openhab.binding.icloud.internal.testing.Fixtures;
import org.openhab.binding.icloud.internal.testing.FlowFixture;
import org.openhab.binding.icloud.internal.testing.ScriptedTransport;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * Tests the route a 2-FA takes: push, SMS, trusted device, fallbacks and failures.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class TwoFactorRoutingTest {

    private static final String DEVICE_PUT = "/verify/trusteddevice/securitycode";

    private final FlowFixture fixture = new FlowFixture();
    private final ScriptedTransport transport = fixture.transport;

    /** Scripts the sign-in up to the 2-FA with the given options page. */
    private SignInFlow start(Fixtures.Options options, TwoFactorMethod method) {
        transport.on("POST", "/bridge/step/0", FakeResponse.of(200, "{}"));
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, options.html()));
        return startScripted(method);
    }

    private SignInFlow startScripted(TwoFactorMethod method) {
        fixture.defaults(FlowFixture.twoFactorRequired());
        return fixture.flow(method);
    }

    private boolean sent(String method, String part) {
        return !transport.requests(method, part).isEmpty();
    }

    @Test
    void whenBridgeConditionsMetThenPushIsRequestedAndDescribedAsAppleDevice() throws Exception {
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).phone(1, "sms", false),
                TwoFactorMethod.AUTO);

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.APPLE_DEVICE, null)), result);
        assertEquals(1, fixture.connector.connections().size());
        assertTrue(fixture.connector.last().uri.toString().startsWith("wss://websocket.push.apple.com/v2/"));
        Map<String, Object> step0 = JsonUtils.toMap(transport.requests("POST", "/bridge/step/0").get(0).body());
        assertEquals("01020304", step0.get("ptkn"));
        assertTrue(((String) step0.get("sessionUUID")).length() > 36);
        assertFalse(sent("PUT", "/verify/phone"));
    }

    @Test
    void whenBridgeFailsAndSmsPhoneExistsThenSmsIsRequestedAndMaskedNumberReported() throws Exception {
        fixture.connector.failOpen();
        transport.on("PUT", "/verify/phone", FakeResponse.of(200));
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).phone(1, "sms", false),
                TwoFactorMethod.AUTO);

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.SMS, Fixtures.MASKED)), result);
        Map<String, Object> body = JsonUtils.toMap(transport.requests("PUT", "/verify/phone").get(0).body());
        assertEquals("sms", body.get("mode"));
        assertFalse(sent("PUT", DEVICE_PUT));
    }

    @Test
    void whenBridgeStep0Answers409ThenTheBridgeFailsAndSmsFollows() throws Exception {
        transport.on("POST", "/bridge/step/0", FakeResponse.of(409));
        transport.on("PUT", "/verify/phone", FakeResponse.of(200));
        SignInFlow flow = startScripted409(Fixtures.options().bridge(true).devices(true).phone(1, "sms", false));

        AuthResult result = flow.authenticate();

        assertInstanceOf(AuthResult.CodeRequired.class, result);
        assertTrue(fixture.connector.last().closed.get(), "the failed bridge connection is closed");
        assertTrue(sent("PUT", "/verify/phone"));
    }

    @Test
    void whenFlowIsClosedWhileThePushStartsThenThePushConnectionIsClosed() throws Exception {
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).phone(1, "sms", false),
                TwoFactorMethod.AUTO);
        fixture.connector.duringOpen(flow::close);

        flow.authenticate();

        assertTrue(fixture.connector.last().closed.get(), "the push connection is closed");
        assertNull(flow.openChallenge());
    }

    private SignInFlow startScripted409(Fixtures.Options options) {
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, options.html()));
        return startScripted(TwoFactorMethod.AUTO);
    }

    @Test
    void whenCryptoPolicyIsLimitedThenPushIsSkippedAndSmsIsRequested() throws Exception {
        transport.on("PUT", "/verify/phone", FakeResponse.of(200));
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).phone(1, "sms", false),
                TwoFactorMethod.AUTO);
        flow.aes256Allowed = () -> false;

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.SMS, Fixtures.MASKED, true)), result);
        assertTrue(fixture.connector.connections().isEmpty(), "no push connection");
        assertFalse(sent("POST", "/bridge/step/0"));
    }

    @Test
    void whenCryptoPolicyIsLimitedAndNoSmsPhoneThenTrustedDeviceCodeIsRequested() throws Exception {
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(202));
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).phone(1, "voice", false),
                TwoFactorMethod.AUTO);
        flow.aes256Allowed = () -> false;

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.APPLE_DEVICE, null, true)), result);
        assertTrue(fixture.connector.connections().isEmpty(), "no push connection");
    }

    @Test
    void whenBridgeFailsAndNoSmsPhoneThenTrustedDeviceIsRequestedWithoutBody() throws Exception {
        fixture.connector.failOpen();
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(202));
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).phone(1, "voice", false),
                TwoFactorMethod.AUTO);

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.APPLE_DEVICE, null)), result);
        assertEquals("", transport.requests("PUT", DEVICE_PUT).get(0).body());
    }

    @Test
    void whenNoRouteDeliversAndNoServerErrorThenNoDelivery() throws Exception {
        fixture.connector.failOpen();
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(400));
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true), TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(SignInFailure.NO_DELIVERY, e.getFailure());
        assertNull(flow.openChallenge());
    }

    @Test
    void whenLastRouteFailsWithServerErrorThenChallengeNotStartedIsTemporary() throws Exception {
        fixture.connector.failOpen();
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(503));
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true), TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(SignInFailure.CHALLENGE_NOT_STARTED, e.getFailure());
        assertTrue(e.isTemporary());
    }

    @Test
    void whenLockOnTheDeviceRouteThenCodeLockedWithReason() throws Exception {
        fixture.connector.failOpen();
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(423, "{\"tooManyCodesSent\":true}"));
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true), TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(SignInFailure.CODE_LOCKED, e.getFailure());
        assertEquals(LockReason.TOO_MANY_CODES_SENT, e.getLock());
    }

    @Test
    void whenBootFlagLocksCodeEntryThenNoChallengeIsStarted() throws Exception {
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).locked(true), TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(LockReason.CODE_ENTRY_LOCKED, e.getLock());
        assertTrue(fixture.connector.connections().isEmpty());
    }

    @Test
    void whenTrustedDeviceRouteWithoutBridgeThenDevicePutIsSent() throws Exception {
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(200));
        SignInFlow flow = start(Fixtures.options().bridge(false).devices(true).phone(1, "sms", false),
                TwoFactorMethod.AUTO);

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.APPLE_DEVICE, null)), result);
        assertTrue(fixture.connector.connections().isEmpty());
        assertFalse(sent("PUT", "/verify/phone"), "the direct device route has no SMS fallback");
    }

    @Test
    void whenDeviceRouteFailsThenNoSmsFallbackIsTried() throws Exception {
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(400));
        SignInFlow flow = start(Fixtures.options().bridge(false).devices(true).phone(1, "sms", false),
                TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(SignInFailure.NO_DELIVERY, e.getFailure());
        assertFalse(sent("PUT", "/verify/phone"));
    }

    @Test
    void whenSmsForcedThenNoWebSocketAndSmsIsRequested() throws Exception {
        transport.on("PUT", "/verify/phone", FakeResponse.of(200));
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).phone(3, "sms", true),
                TwoFactorMethod.SMS);

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.SMS, Fixtures.MASKED)), result);
        assertTrue(fixture.connector.connections().isEmpty());
        assertFalse(sent("POST", "/bridge/step/0"));
        Map<String, Object> body = JsonUtils.toMap(transport.requests("PUT", "/verify/phone").get(0).body());
        assertEquals(Map.of("id", 3.0, "nonFTEU", true), body.get("phoneNumber"));
    }

    @Test
    void whenSmsForcedWithoutSmsPhoneThenNoDelivery() throws Exception {
        SignInFlow flow = start(Fixtures.options().bridge(true).devices(true).phone(1, "voice", false),
                TwoFactorMethod.SMS);

        assertEquals(SignInFailure.NO_DELIVERY, assertThrows(SignInException.class, flow::authenticate).getFailure());
    }

    @Test
    void whenSinglePhoneAndNoDeviceThenNoSmsIsRequested() throws Exception {
        SignInFlow flow = start(
                Fixtures.options().bridge(false).devices(false).phone(1, "sms", true).enableNonFTEU(true),
                TwoFactorMethod.AUTO);

        AuthResult result = flow.authenticate();

        assertEquals(new AuthResult.CodeRequired(new PendingInfo(Delivery.SMS, Fixtures.MASKED)), result);
        assertFalse(sent("PUT", "/verify/phone"));
    }

    @Test
    void whenSinglePhoneInTheConsentCaseThenSmsIsRequestedWithTheOwnNonFteu() throws Exception {
        transport.on("PUT", "/verify/phone", FakeResponse.of(200));
        SignInFlow flow = start(
                Fixtures.options().bridge(false).devices(false).phone(1, "sms", false).enableNonFTEU(true),
                TwoFactorMethod.AUTO);

        flow.authenticate();

        Map<String, Object> body = JsonUtils.toMap(transport.requests("PUT", "/verify/phone").get(0).body());
        assertEquals(Map.of("id", 1.0, "nonFTEU", false), body.get("phoneNumber"));
    }

    @Test
    void whenSmsStartAnswers409ThenItIsTolerated() throws Exception {
        transport.on("PUT", "/verify/phone", FakeResponse.of(409));
        SignInFlow flow = start(
                Fixtures.options().bridge(false).devices(false).phone(1, "sms", false).phone(2, "sms", false),
                TwoFactorMethod.AUTO);

        assertInstanceOf(AuthResult.CodeRequired.class, flow.authenticate());
    }

    @Test
    void whenOptionsNotInPageThenJsonFallbackStartsTheChallenge() throws Exception {
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, "<html>no boot args</html>"),
                FakeResponse.of(409, Fixtures.options().phone(5, "sms", false).json()));
        transport.on("PUT", "/verify/phone", FakeResponse.of(200));
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(200));
        SignInFlow flow = startScripted(TwoFactorMethod.SMS);

        AuthResult result = flow.authenticate();

        assertInstanceOf(AuthResult.CodeRequired.class, result);
        assertEquals("application/json, text/javascript, */*; q=0.01",
                transport.requests("GET", "/appleauth/auth$").get(1).header("Accept"));
    }

    @Test
    void whenOptionsUnreadableEverywhereThenOptionsUnreadable() throws Exception {
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(200, "<html></html>"), FakeResponse.of(404, "x"));
        SignInFlow flow = startScripted(TwoFactorMethod.AUTO);

        SignInException e = assertThrows(SignInException.class, flow::authenticate);

        assertEquals(SignInFailure.OPTIONS_UNREADABLE, e.getFailure());
        assertFalse(sent("PUT", DEVICE_PUT));
    }

    @Test
    void whenOptionsRequestFailsWithServerErrorThenItPropagates() throws Exception {
        transport.on("GET", "/appleauth/auth$", FakeResponse.of(503));
        SignInFlow flow = startScripted(TwoFactorMethod.AUTO);

        assertThrows(ICloudApiResponseException.class, flow::authenticate);
    }

    @Test
    void whenReplacementRequestedThenSameOptionsAreUsedWithoutNewSignIn() throws Exception {
        transport.on("PUT", DEVICE_PUT, FakeResponse.of(200));
        SignInFlow flow = start(Fixtures.options().bridge(false).devices(true), TwoFactorMethod.AUTO);
        flow.authenticate();
        TwoFactorChallenge first = flow.openChallenge();

        AuthResult result = flow.startNewChallenge();

        assertInstanceOf(AuthResult.CodeRequired.class, result);
        assertNotSame(first, flow.openChallenge());
        assertEquals(1, transport.requests("POST", "/signin/init").size());
        assertEquals(2, transport.requests("PUT", DEVICE_PUT).size());
    }
}
