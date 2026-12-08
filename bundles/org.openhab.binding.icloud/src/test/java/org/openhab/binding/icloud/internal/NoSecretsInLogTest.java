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

import java.time.Duration;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.icloud.internal.auth.AuthResult;
import org.openhab.binding.icloud.internal.auth.CodeResult;
import org.openhab.binding.icloud.internal.auth.TwoFactorMethod;
import org.openhab.binding.icloud.internal.testing.FakeApnsConnector;
import org.openhab.binding.icloud.internal.testing.FakeResponse;
import org.openhab.binding.icloud.internal.testing.Fixtures;
import org.openhab.binding.icloud.internal.testing.LogCapture;
import org.openhab.binding.icloud.internal.testing.ScriptedTransport;
import org.openhab.core.test.storage.VolatileStorage;

/**
 * Runs complete logins at TRACE level with known secret values and asserts that none of them is logged.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class NoSecretsInLogTest {

    private static final String CODE = "482913";
    private static final List<String> SECRETS = List.of(Fixtures.APPLE_ID, Fixtures.APPLE_ID.toLowerCase(),
            Fixtures.PASSWORD, "SECRETCOOKIE", "SECRETSCNT", "SECRETSID", "SECRETATTRS", "SECRETSESSION", "SECRETTRUST",
            CODE, "SECRETBODY");

    private final LogCapture log = new LogCapture("org.openhab.binding.icloud");

    private final ScriptedTransport transport = new ScriptedTransport();
    private final FakeApnsConnector connector = new FakeApnsConnector();

    @AfterEach
    void detach() {
        log.close();
    }

    private String log() {
        return log.text();
    }

    private ICloudService service(TwoFactorMethod method) {
        ICloudSession session = new ICloudSession(new VolatileStorage<>(), transport, Duration.ofSeconds(5));
        return new ICloudService(session, connector, Fixtures.APPLE_ID, Fixtures.PASSWORD, method);
    }

    private void scriptLogin(boolean bridge, boolean sms) {
        FakeResponse secretHeaders = FakeResponse.of(409, "{\"secret\":\"SECRETBODY\"}")
                .header("Set-Cookie", "SECRETCOOKIE=SECRETCOOKIE; Domain=icloud.com; Path=/")
                .header("scnt", "SECRETSCNT").header("X-Apple-ID-Session-Id", "SECRETSID")
                .header("X-Apple-Auth-Attributes", "SECRETATTRS").header("X-Apple-Session-Token", "SECRETSESSION")
                .header("X-Apple-TwoSV-Trust-Eligible", "true");
        transport.on("GET", "/authorize/signin", FakeResponse.of(200, Fixtures.signInPage(null, 0))
                .header("scnt", "SECRETSCNT").header("X-Apple-ID-Session-Id", "SECRETSID"));
        transport.on("POST", "/signin/init", FakeResponse.of(200, Fixtures.signInInit(1000)));
        transport.on("POST", "/signin/complete", secretHeaders);
        transport.on("GET", "/appleauth/auth$",
                FakeResponse.of(200, Fixtures.options().bridge(bridge).devices(!sms).phone(1, "sms", true).html()));
        transport.on("POST", "/bridge/step/0", FakeResponse.of(200, "{}"));
        transport.on("PUT", "/verify", FakeResponse.of(200, "{\"secret\":\"SECRETBODY\"}"));
        transport.on("POST", "/securitycode", FakeResponse.of(204));
        transport.on("GET", "/2sv/trust", FakeResponse.of(204).header("X-Apple-TwoSV-Trust-Token", "SECRETTRUST"));
        transport.on("POST", "/accountLogin", FakeResponse.of(200, Fixtures.accountData(true, false)));
    }

    private void assertNoSecrets() {
        String log = log();
        for (String secret : SECRETS) {
            assertFalse(log.contains(secret), "log contains " + secret.substring(0, 4) + "...");
        }
    }

    @Test
    void whenCompleteLoginWithSmsCodeThenNoSecretIsLogged() throws Exception {
        scriptLogin(false, true);
        ICloudService service = service(TwoFactorMethod.AUTO);

        assertInstanceOf(AuthResult.CodeRequired.class, service.authenticate());
        assertEquals(new CodeResult.Accepted(),
                service.submitCode(Objects.requireNonNull(service.openChallenge()), CODE));

        assertFalse(log.messages().isEmpty());
        assertNoSecrets();
    }

    @Test
    void whenCompleteLoginWithTrustedDeviceCodeThenNoSecretIsLogged() throws Exception {
        scriptLogin(false, false);
        ICloudService service = service(TwoFactorMethod.AUTO);

        service.authenticate();
        service.submitCode(Objects.requireNonNull(service.openChallenge()), CODE);

        assertNoSecrets();
    }

    @Test
    void whenBridgeChallengeIsOpenedThenNoPushTokenOrSessionIdIsLogged() throws Exception {
        scriptLogin(true, false);
        ICloudService service = service(TwoFactorMethod.AUTO);

        service.authenticate();
        String sessionUuid = (String) org.openhab.binding.icloud.internal.utilities.JsonUtils
                .toMap(transport.requests("POST", "/bridge/step/0").get(0).body()).get("sessionUUID");
        service.close();

        assertNoSecrets();
        assertFalse(log().contains(Objects.requireNonNull(sessionUuid)));
        assertFalse(log().contains(FakeApnsConnector.PTKN_HEX));
    }

    @Test
    void whenRequestAnsweredThenTraceShowsOnlyMethodUrlWithoutQueryValuesStatusHeaderNamesAndLength() throws Exception {
        transport.on("POST", "/validate", FakeResponse.of(200, "SECRETBODY").header("scnt", "SECRETSCNT"));
        ICloudSession session = new ICloudSession(new VolatileStorage<>(), transport, Duration.ofSeconds(5));
        session.setDsid("987654");

        session.exchange("POST", "https://setup.icloud.com/setup/ws/1/validate", "{\"a\":\"SECRETBODY\"}", null);

        List<String> trace = log.traceMessages();
        assertEquals(1, trace.size());
        String line = trace.get(0);
        assertTrue(line.startsWith("POST https://setup.icloud.com/setup/ws/1/validate?clientBuildNumber&"
                + "clientMasteringNumber&clientId&dsid -> 200"), line);
        assertTrue(line.contains("scnt"), "header names");
        assertTrue(line.endsWith("body length 10."), line);
        assertFalse(line.contains("SECRET"));
        assertFalse(line.contains("987654"), "query values are removed");
        assertNoSecrets();
    }

    @Test
    void whenExceptionOfAFailedRequestIsPrintedThenUrlHasNoQueryValuesAndNoBody() {
        ICloudApiResponseException e = new ICloudApiResponseException("https://x/y?token=SECRETTRUST", 503,
                "SECRETBODY");

        assertFalse(e.getMessage().contains("SECRETTRUST"));
        assertFalse(e.toString().contains("SECRETBODY"));
        assertTrue(e.getMessage().contains("token"));
    }
}
