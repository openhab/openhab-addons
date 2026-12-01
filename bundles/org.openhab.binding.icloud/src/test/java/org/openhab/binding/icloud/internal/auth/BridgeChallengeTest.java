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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.ICloudSession;
import org.openhab.binding.icloud.internal.testing.FakeApnsConnector;
import org.openhab.binding.icloud.internal.testing.FakeResponse;
import org.openhab.binding.icloud.internal.testing.Fixtures;
import org.openhab.binding.icloud.internal.testing.LogCapture;
import org.openhab.binding.icloud.internal.testing.ScriptedTransport;
import org.openhab.binding.icloud.internal.testing.TestVerifier;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.core.test.storage.VolatileStorage;

/**
 * Tests {@link BridgeChallenge} with a fake push service and a verifier that plays the device.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class BridgeChallengeTest {

    private static final byte[] SALT = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16 };
    private static final String CODE = "123456";

    private final ScriptedTransport transport = new ScriptedTransport();
    private final FakeApnsConnector connector = new FakeApnsConnector();
    private final ICloudSession session = new ICloudSession(new VolatileStorage<>(), transport, Duration.ofSeconds(5));
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "apns-callback");
        thread.setDaemon(true);
        return thread;
    });

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    private static MfaOptions bridgeOptions(String environment, String topic) {
        return new MfaOptions("auth/bridge/step", "p", "b", environment, topic, true, java.util.List.of(), false, 6,
                false, false, false, java.util.List.of());
    }

    private BridgeChallenge start() throws Exception {
        transport.on("POST", "/bridge/step/0", FakeResponse.of(200, "{}"));
        return BridgeChallenge.start(session, bridgeOptions("prod", "com.apple.topic"), connector,
                Duration.ofMillis(300), Duration.ofMillis(300));
    }

    private String sessionUuid() {
        return java.util.Objects.requireNonNull((String) JsonUtils
                .toMap(transport.requests("POST", "/bridge/step/0").get(0).body()).get("sessionUUID"));
    }

    private static String b64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    private static String b64(String text) {
        return b64(text.getBytes(StandardCharsets.US_ASCII));
    }

    private Map<String, Object> push(Map<String, Object> fields) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionUUID", sessionUuid());
        payload.putAll(fields);
        return payload;
    }

    /** The push of step 2, delivered from another thread like the push service does. */
    private void pushStep2() throws Exception {
        executor.submit(() -> connector.last()
                .push(push(Map.of("nextStep", 2, "salt", b64(SALT), "idmsdata", "idms-1", "akdata", Map.of("k", "v")))))
                .get(5, TimeUnit.SECONDS);
    }

    private static byte[] encrypt(String code, byte[] key) throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD(new byte[] { 0 });
        byte[] out = cipher.doFinal(code.getBytes(StandardCharsets.ISO_8859_1));
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        result.write(0);
        result.writeBytes(iv);
        result.writeBytes(Arrays.copyOfRange(out, out.length - 16, out.length));
        result.writeBytes(Arrays.copyOfRange(out, 0, out.length - 16));
        return result.toByteArray();
    }

    /** Lets the device react to the steps the binding posts. */
    private void playDevice(String deviceCode, int finalStep) {
        playDevice(deviceCode, finalStep, UnaryOperator.identity());
    }

    /** Like {@link #playDevice(String, int)}, with the encrypted code changed by {@code wire} before it is pushed. */
    private void playDevice(String deviceCode, int finalStep, UnaryOperator<String> wire) {
        byte[][] key = new byte[1][];
        transport.onRequest(request -> {
            try {
                Map<String, Object> body = JsonUtils.toMap(request.body());
                if (request.uri().endsWith("/bridge/step/2")) {
                    TestVerifier.Answer answer = TestVerifier.verify(deviceCode, SALT,
                            Base64.getDecoder().decode((String) body.get("data")));
                    key[0] = answer.verifierKey();
                    String data = b64(b64(answer.y()) + "_" + b64(answer.confirmV()));
                    executor.submit(() -> connector.last()
                            .push(push(Map.of("nextStep", 4, "data", data, "idmsdata", "idms-2"))))
                            .get(5, TimeUnit.SECONDS);
                } else if (request.uri().endsWith("/bridge/step/4") && key[0] != null) {
                    String encrypted = wire.apply(b64(encrypt(deviceCode, key[0])));
                    executor.submit(() -> connector.last().push(
                            push(Map.of("nextStep", finalStep, "encryptedCode", encrypted, "idmsdata", "idms-3"))))
                            .get(5, TimeUnit.SECONDS);
                }
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    @Test
    void whenCodeMatchesThenStepsAndValidationAreSentAndDoneStepFollows() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice(CODE, 4);
        transport.on("POST", "/bridge/step/2", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/step/4", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(200, "{}"));

        CodeResult result = challenge.submit(CODE);
        challenge.afterTrust();

        assertEquals(new CodeResult.Accepted(), result);
        Map<String, Object> step2 = JsonUtils.toMap(transport.requests("POST", "/bridge/step/2").get(0).body());
        assertEquals(sessionUuid(), step2.get("sessionUUID"));
        assertEquals("idms-1", step2.get("idmsdata"));
        assertEquals("{\"k\":\"v\"}", step2.get("akdata"), "an object is sent as JSON text");
        assertEquals(2.0, step2.get("nextStep"));
        assertEquals(FakeApnsConnector.PTKN_HEX, step2.get("ptkn"));
        Map<String, Object> validate = JsonUtils
                .toMap(transport.requests("POST", "/bridge/code/validate").get(0).body());
        assertEquals(CODE, validate.get("code"));
        Map<String, Object> done = JsonUtils.toMap(transport.requests("POST", "/bridge/step/4").get(1).body());
        assertEquals(b64("done"), done.get("data"));
        assertEquals("idms-3", done.get("idmsdata"));
        assertEquals(4.0, done.get("nextStep"));
        assertTrue(transport.requests().stream().noneMatch(r -> r.thread().equals("apns-callback")),
                "no request is made from a push callback thread");
    }

    @Test
    void whenFinalPushIsStepSixThenDoneStepUsesSix() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice(CODE, 6);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(200, "{}"));

        assertEquals(new CodeResult.Accepted(), challenge.submit(CODE));
        challenge.afterTrust();

        assertEquals(1, transport.requests("POST", "/bridge/step/6").size());
    }

    @Test
    void whenPushesArriveBeforeSubmitThenTheyAreKept() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();

        assertEquals(1, connector.last().sent.stream().filter(f -> f.length > 0).count() - 1,
                "filter frame plus one acknowledgement");
        challenge.close();
    }

    @Test
    void whenPushOfAnotherSessionThenItIsAcknowledgedAndIgnored() throws Exception {
        BridgeChallenge challenge = start();
        int sentBefore = connector.last().sent.size();

        connector.last().push(Map.of("sessionUUID", "someone-else", "nextStep", 2, "ec", -28800));

        assertEquals(sentBefore + 1, connector.last().sent.size(), "acknowledged");
        pushStep2();
        playDevice(CODE, 4);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(204));
        assertEquals(new CodeResult.Accepted(), challenge.submit(CODE));
    }

    @Test
    void whenPushReportsCodeEntryDisabledThenSubmitIsLockedWithoutRequests() throws Exception {
        BridgeChallenge challenge = start();
        connector.last().push(push(Map.of("ec", -28800)));

        CodeResult result = challenge.submit(CODE);

        assertEquals(new CodeResult.Locked(LockReason.CODE_ENTRY_LOCKED), result);
        assertTrue(transport.requests("POST", "/bridge/step/2").isEmpty());
    }

    @Test
    void whenPushReportsAnotherErrorThenWrongCode() throws Exception {
        BridgeChallenge challenge = start();
        connector.last().push(push(Map.of("ec", 5)));

        assertEquals(new CodeResult.WrongCode(), challenge.submit(CODE));
    }

    @Test
    void whenLegacyVerifierThenTheCodeGoesToTheTrustedDeviceEndpoint() throws Exception {
        BridgeChallenge challenge = start();
        connector.last().push(push(Map.of("txnid", "a_b_" + b64(FakeApnsConnector.PTKN_HEX) + "_W")));
        transport.on("POST", "/verify/trusteddevice/securitycode", FakeResponse.of(200));

        CodeResult result = challenge.submit(CODE);

        assertEquals(new CodeResult.Accepted(), result);
        Map<String, Object> body = JsonUtils
                .toMap(transport.requests("POST", "/verify/trusteddevice/securitycode").get(0).body());
        assertEquals(Map.of("code", CODE), body.get("securityCode"));
        assertTrue(connector.last().closed.get());
    }

    @Test
    void whenTxnidIsForAnotherTokenThenItIsNotTheLegacyVerifier() throws Exception {
        BridgeChallenge challenge = start();
        connector.last().push(push(Map.of("txnid", "a_b_" + b64("other") + "_W")));

        assertEquals(new CodeResult.WrongCode(), challenge.submit(CODE), "times out waiting for step 2");
        assertTrue(transport.requests("POST", "/verify/trusteddevice/securitycode").isEmpty());
    }

    @Test
    void whenNoPushArrivesThenSubmitTimesOutAsWrongCode() throws Exception {
        BridgeChallenge challenge = start();

        assertEquals(new CodeResult.WrongCode(), challenge.submit(CODE));
    }

    @Test
    void whenDeviceKnowsAnotherCodeThenWrongCodeBeforeStepFour() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice("999999", 4);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));

        assertEquals(new CodeResult.WrongCode(), challenge.submit(CODE));
        assertTrue(transport.requests("POST", "/bridge/step/4").isEmpty());
    }

    @Test
    void whenClosedDuringSubmitThenChallengeEndedAndNoFurtherRequest() throws Exception {
        transport.on("POST", "/bridge/step/0", FakeResponse.of(200, "{}"));
        BridgeChallenge challenge = BridgeChallenge.start(session, bridgeOptions("prod", "com.apple.topic"), connector,
                Duration.ofSeconds(20), Duration.ofMillis(300));
        Future<CodeResult> submitted = executor.submit(() -> challenge.submit(CODE));

        challenge.close();

        assertEquals(new CodeResult.ChallengeEnded(), submitted.get(5, TimeUnit.SECONDS));
        assertEquals(1, transport.requests().size(), "only step 0");
        assertTrue(connector.last().closed.get());
    }

    @Test
    void whenSubmittedTwiceThenSecondCallIsEnded() throws Exception {
        BridgeChallenge challenge = start();
        challenge.submit(CODE);

        assertEquals(new CodeResult.ChallengeEnded(), challenge.submit(CODE));
    }

    @Test
    void whenWebSocketClosedByServerThenChallengeEnded() throws Exception {
        BridgeChallenge challenge = start();
        connector.last().serverClose(1006);

        assertEquals(new CodeResult.ChallengeEnded(), challenge.submit(CODE));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "200|{}|", "204||", "250||", "409||", "400|{}|WrongCode", "503||Temporary",
            "423|{\"tooManyCodesValidated\":true}|Locked", "404||ApiError" })
    void whenCodeValidateAnswersThenResultIsMapped(int status, String body, String expected) throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice(CODE, 4);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(status, body == null ? "" : body));

        CodeResult result = challenge.submit(CODE);

        if (expected == null || expected.isEmpty()) {
            assertEquals(new CodeResult.Accepted(), result);
        } else {
            assertEquals(expected, result.getClass().getSimpleName());
        }
    }

    @Test
    void whenCodeValidateAnswers412WithLocationThenRepairRequiredWithoutRepairRequest() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice(CODE, 4);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(412).header("Location", "https://x/repair"));

        assertEquals(new CodeResult.RepairRequired(), challenge.submit(CODE));
        assertTrue(transport.requests().stream().noneMatch(r -> r.uri().contains("repair")));
    }

    @Test
    void whenCodeValidateAnswers412WithoutLocationThenApiError() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice(CODE, 4);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(412));

        assertEquals(new CodeResult.ApiError(412), challenge.submit(CODE));
    }

    @Test
    void whenNetworkFailsWhileValidatingThenTemporary() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice(CODE, 4);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.failure(new IOException("down")));

        assertEquals(new CodeResult.Temporary(), challenge.submit(CODE));
    }

    @Test
    void whenAttemptsFailThreeTimesThenStartFails() {
        connector.failOpen();

        assertThrows(IOException.class, () -> BridgeChallenge.start(session, bridgeOptions("prod", "t"), connector,
                Duration.ofMillis(100), Duration.ofMillis(100)));
    }

    @Test
    void whenNonceIsInvalidThenTheConnectionIsRetried() throws Exception {
        connector.statuses(2, 0);

        start();

        assertEquals(2, connector.connections().size());
        assertTrue(connector.connections().get(0).closed.get());
    }

    @ParameterizedTest
    @CsvSource({ "200", "204", "250" })
    void whenStepZeroSucceedsThenChallengeIsOpen(int status) throws Exception {
        transport.on("POST", "/bridge/step/0", FakeResponse.of(status));

        assertNotNull(BridgeChallenge.start(session, bridgeOptions("prod", "com.apple.topic"), connector));
    }

    @Test
    void whenStepZeroAnswers409ThenStartFailsAndConnectionIsClosed() {
        transport.on("POST", "/bridge/step/0", FakeResponse.of(409));

        assertThrows(ICloudApiResponseException.class,
                () -> BridgeChallenge.start(session, bridgeOptions("prod", "com.apple.topic"), connector));
        assertTrue(connector.last().closed.get());
    }

    @ParameterizedTest
    @CsvSource({ "evil,topic", "prod,../topic", "prod,a b", "unknown,topic" })
    void whenEnvironmentOrTopicNotUsableThenNoConnection(String environment, String topic) {
        assertThrows(IOException.class,
                () -> BridgeChallenge.start(session, bridgeOptions(environment, topic), connector));
        assertTrue(connector.connections().isEmpty());
    }

    @Test
    void whenGarbageFramesThenIgnored() throws Exception {
        BridgeChallenge challenge = start();

        connector.last().pushRaw(new byte[] { 1, 2, 3 });
        connector.last().pushRaw("not a payload".getBytes(StandardCharsets.UTF_8));

        challenge.close();
        assertEquals(new CodeResult.ChallengeEnded(), challenge.submit(CODE));
    }

    @Test
    void whenDecryptionFailsThenWrongCode() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        byte[][] key = new byte[1][];
        transport.onRequest(request -> {
            try {
                if (request.uri().endsWith("/bridge/step/2")) {
                    TestVerifier.Answer answer = TestVerifier.verify(CODE, SALT,
                            Base64.getDecoder().decode((String) JsonUtils.toMap(request.body()).get("data")));
                    key[0] = answer.verifierKey();
                    connector.last().push(
                            push(Map.of("nextStep", 4, "data", b64(b64(answer.y()) + "_" + b64(answer.confirmV())))));
                } else if (request.uri().endsWith("/bridge/step/4")) {
                    connector.last().push(push(Map.of("nextStep", 4, "encryptedCode", b64(new byte[40]))));
                }
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));

        try (LogCapture log = new LogCapture(BridgeChallenge.class.getName())) {
            assertEquals(new CodeResult.WrongCode(), challenge.submit(CODE));

            assertTrue(log.text().contains("AEADBadTagException, version byte 0, 40 bytes"), log.text());
            assertFalse(log.text().contains(b64(new byte[40])), "the value itself is not logged");
        }
        assertTrue(transport.requests("POST", "/bridge/code/validate").isEmpty());
    }

    @Test
    void whenEncryptedCodeContainsLineBreaksThenItIsDecodedLikeABrowserDoes() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice(CODE, 4, value -> value.substring(0, 10) + "\r\n" + value.substring(10) + "\n");
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(200, "{}"));

        assertEquals(new CodeResult.Accepted(), challenge.submit(CODE));

        Map<String, Object> validate = JsonUtils
                .toMap(transport.requests("POST", "/bridge/code/validate").get(0).body());
        assertEquals(CODE, validate.get("code"));
    }

    @Test
    void whenEncryptedCodeIsNotBase64ThenWrongCodeAndTheReasonIsLogged() throws Exception {
        BridgeChallenge challenge = start();
        pushStep2();
        playDevice(CODE, 4, value -> value + "-_");
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));

        try (LogCapture log = new LogCapture(BridgeChallenge.class.getName())) {
            assertEquals(new CodeResult.WrongCode(), challenge.submit(CODE));

            assertTrue(log.text().contains("not valid base64 (type String"), log.text());
            assertTrue(log.text().contains("URL-safe characters true"), log.text());
        }
        assertTrue(transport.requests("POST", "/bridge/code/validate").isEmpty());
    }

    @Test
    void whenFixtureValuesUsedThenNothingLooksLikeARealSecret() {
        assertTrue(Fixtures.TRUST_TOKEN.startsWith("synthetic"));
    }

    @Test
    void whenAbandonedAttemptClosesLateThenTheRetriedChallengeStillWorks() throws Exception {
        connector.statuses(2, 0);
        BridgeChallenge challenge = start();
        assertEquals(2, connector.connections().size());

        // the first connection reports its close and an error after the retry succeeded
        connector.connections().get(0).serverClose(1006);

        pushStep2();
        playDevice(CODE, 4);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(200, "{}"));
        assertEquals(new CodeResult.Accepted(), challenge.submit(CODE));
    }

    @Test
    void whenRefusalIsFollowedByCloseBackToBackThenTheRetriedChallengeStillWorks() throws Exception {
        connector.statuses(2, 0).closeRightAfterResponse(1006);
        BridgeChallenge challenge = start();
        assertEquals(2, connector.connections().size());

        pushStep2();
        playDevice(CODE, 4);
        transport.on("POST", "/bridge/step/", FakeResponse.of(200, "{}"));
        transport.on("POST", "/bridge/code/validate", FakeResponse.of(200, "{}"));
        assertEquals(new CodeResult.Accepted(), challenge.submit(CODE));
    }

    @Test
    void whenCloseOfTheCurrentConnectionArrivesThenChallengeEnds() throws Exception {
        connector.statuses(2, 0);
        BridgeChallenge challenge = start();

        connector.connections().get(1).serverClose(1006);

        assertEquals(new CodeResult.ChallengeEnded(), challenge.submit(CODE));
    }

    @ParameterizedTest
    @CsvSource(value = { "NULL", "not base64 !!" }, nullValues = "NULL")
    void whenSaltMissingOrNotBase64ThenWrongCode(String salt) throws Exception {
        BridgeChallenge challenge = start();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("nextStep", 2);
        if (salt != null) {
            fields.put("salt", salt);
        }
        connector.last().push(push(fields));

        assertEquals(new CodeResult.WrongCode(), challenge.submit(CODE));
        assertTrue(transport.requests("POST", "/bridge/step/2").isEmpty());
    }
}
