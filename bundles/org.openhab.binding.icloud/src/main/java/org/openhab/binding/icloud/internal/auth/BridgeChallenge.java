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

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.ICloudSession;
import org.openhab.binding.icloud.internal.SessionResponse;
import org.openhab.binding.icloud.internal.auth.bridge.ApnsConnection;
import org.openhab.binding.icloud.internal.auth.bridge.ApnsConnector;
import org.openhab.binding.icloud.internal.auth.bridge.ApnsFrames;
import org.openhab.binding.icloud.internal.auth.bridge.BridgeCipher;
import org.openhab.binding.icloud.internal.auth.bridge.PushPayloadDecoder;
import org.openhab.binding.icloud.internal.auth.bridge.Spake2PlusProver;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The code that an iPhone shows after Apple pushed a request to it through the push service. The code the user enters
 * is the password of a SPAKE2+ exchange with the device, relayed through Apple. Protocol knowledge comes from pyicloud
 * (MIT) and our own analysis.
 *
 * Threads: the push callbacks only record state and complete futures, they never call Apple. {@link #submit} runs on
 * a scheduler thread of the caller and may block for the pushes. While the user thinks about the code nothing runs.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class BridgeChallenge implements TwoFactorChallenge {

    private final Logger logger = LoggerFactory.getLogger(BridgeChallenge.class);

    private static final String BRIDGE_ENDPOINT = SignInFlow.AUTH_ENDPOINT + "/bridge";
    private static final Pattern SAFE_NAME = Pattern.compile("[a-zA-Z0-9.]+");
    private static final Map<String, String> HOSTS = Map.of("prod", "websocket.push.apple.com", "sandbox",
            "websocket.sandbox.push.apple.com", "qa1", "websocket.sandbox.push.apple.com", "qa2",
            "websocket.qa2.push.apple.com", "carry", "websocket-carry.push.apple.com", "tc",
            "websocket-tc.push.apple.com");
    private static final int CONNECT_ATTEMPTS = 3;
    private static final int PUSH_ERROR_CODE_ENTRY_LOCKED = -28800;
    private static final Duration DEFAULT_WAIT = Duration.ofSeconds(10);

    /** Completes the pending futures when the challenge ends. */
    private static final class ChallengeClosedException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /** A push reported that code entry is locked. */
    private static final class LockedException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /** A push reported another error. */
    private static final class PushErrorException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /** The first push shows that the device uses the legacy verifier. */
    private static final class LegacyVerifierException extends Exception {
        private static final long serialVersionUID = 1L;
    }

    private final ICloudSession session;
    private final String apnsTopic;
    private final String sessionUuid = UUID.randomUUID() + "-" + (System.currentTimeMillis() / 1000);
    private final Duration pushWait;
    private final Object stateLock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AtomicBoolean consumed = new AtomicBoolean();

    private final CompletableFuture<Map<String, Object>> step2 = new CompletableFuture<>();
    private final CompletableFuture<Map<String, Object>> step4 = new CompletableFuture<>();
    private final CompletableFuture<Map<String, Object>> finalPush = new CompletableFuture<>();

    // Guarded by stateLock
    private final Map<String, Object> merged = new LinkedHashMap<>();
    private boolean legacy;
    private boolean locked;

    private volatile @Nullable ApnsConnection connection;
    private volatile String ptkn = "";
    private volatile @Nullable Map<String, Object> finalState;

    private BridgeChallenge(ICloudSession session, String apnsTopic, Duration pushWait) {
        this.session = session;
        this.apnsTopic = apnsTopic;
        this.pushWait = pushWait;
    }

    /**
     * Connects to the push service and registers the session with Apple.
     *
     * @param session the session that sends the requests
     * @param options the 2-FA options, must be {@link MfaOptions#bridgeEligible()}
     * @param connector opens the connection
     * @param pushWait how long {@link #submit} waits for each push after the code was entered
     * @param connectWait how long to wait for the answer to the connect message
     * @return the open challenge
     * @throws IOException if the connection could not be established or the options are not usable
     * @throws ICloudApiResponseException if Apple did not accept {@code bridge/step/0}
     * @throws InterruptedException if the thread was interrupted
     */
    public static BridgeChallenge start(ICloudSession session, MfaOptions options, ApnsConnector connector,
            Duration pushWait, Duration connectWait)
            throws IOException, InterruptedException, ICloudApiResponseException {
        String environment = options.apnsEnvironment();
        String topic = options.apnsTopic();
        // Both values come from Apple's page and end up in a URL and a frame: accept only plain names.
        if (environment == null || topic == null || !SAFE_NAME.matcher(environment).matches()
                || !SAFE_NAME.matcher(topic).matches() || !HOSTS.containsKey(environment)) {
            throw new IOException("Push service data is not usable");
        }
        BridgeChallenge challenge = new BridgeChallenge(session, topic, pushWait);
        try {
            challenge.connect(HOSTS.get(environment), connector, connectWait);
            challenge.registerSession();
        } catch (IOException | InterruptedException | ICloudApiResponseException | RuntimeException e) {
            challenge.close();
            throw e;
        }
        return challenge;
    }

    /** Like {@link #start(ICloudSession, MfaOptions, ApnsConnector, Duration, Duration)} with waits of 10 seconds. */
    public static BridgeChallenge start(ICloudSession session, MfaOptions options, ApnsConnector connector)
            throws IOException, InterruptedException, ICloudApiResponseException {
        return start(session, options, connector, DEFAULT_WAIT, DEFAULT_WAIT);
    }

    private void connect(@Nullable String host, ApnsConnector connector, Duration connectWait)
            throws IOException, InterruptedException {
        KeyPair keys;
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            keys = generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IOException("No P-256 key available", e);
        }
        SecureRandom random = new SecureRandom();
        long timestamp = System.currentTimeMillis();
        for (int attempt = 1; attempt <= CONNECT_ATTEMPTS; attempt++) {
            CompletableFuture<ApnsFrames.ConnectionResponse> answer = new CompletableFuture<>();
            byte[] message;
            try {
                byte[] nonce = ApnsFrames.nonce(timestamp, random);
                message = ApnsFrames.connectMessage(ApnsFrames.encodePublicKey((ECPublicKey) keys.getPublic()), nonce,
                        ApnsFrames.sign(keys.getPrivate(), nonce));
            } catch (GeneralSecurityException e) {
                throw new IOException("Signing failed", e);
            }
            URI uri = URI.create("wss://" + host + "/v2/" + HexFormat.of().formatHex(message));
            ApnsConnection opened;
            // The decision is made per attempt, by the callback itself: only an attempt whose connect response was
            // accepted can end the challenge. A refused, timed-out or abandoned attempt only fails its own answer,
            // even if the close follows the refusal back to back.
            AtomicBoolean accepted = new AtomicBoolean();
            AtomicBoolean abandoned = new AtomicBoolean();
            try {
                opened = connector.open(uri, new ApnsConnection.Listener() {
                    @Override
                    public void onFrame(byte[] frame) {
                        if (!abandoned.get()) {
                            onServerFrame(frame, answer, accepted);
                        }
                    }

                    @Override
                    public void onClosed(int code) {
                        answer.completeExceptionally(new IOException("Connection closed"));
                        if (accepted.get() && !abandoned.get()) {
                            endChallenge(new ChallengeClosedException());
                        }
                    }

                    @Override
                    public void onError(Throwable error) {
                        answer.completeExceptionally(error);
                        if (accepted.get() && !abandoned.get()) {
                            endChallenge(new ChallengeClosedException());
                        }
                    }
                });
            } catch (IOException e) {
                abandoned.set(true);
                logger.debug("Push service connection attempt {} failed.", attempt);
                continue;
            }
            connection = opened;
            try {
                ApnsFrames.ConnectionResponse response = answer.get(connectWait.toMillis(), TimeUnit.MILLISECONDS);
                if (accepted.get()) {
                    opened.sendBinary(ApnsFrames.filter(apnsTopic));
                    return;
                }
                if (response.status() == ApnsFrames.STATUS_INVALID_NONCE) {
                    timestamp = response.serverTimestampSeconds() * 1000;
                }
                logger.debug("Push service refused the connection with status {}.", response.status());
            } catch (ExecutionException | TimeoutException | IllegalArgumentException e) {
                logger.debug("Push service connection attempt {} did not complete.", attempt);
            }
            abandoned.set(true);
            opened.close();
            connection = null;
        }
        throw new IOException("Push service connection failed");
    }

    private void registerSession() throws IOException, InterruptedException, ICloudApiResponseException {
        String url = BRIDGE_ENDPOINT + "/step/0";
        SessionResponse response = session.exchange("POST", url, json(Map.of("sessionUUID", sessionUuid, "ptkn", ptkn)),
                null);
        int status = response.statusCode();
        if (status != 200 && status != 204 && status != 250) {
            throw response.toException(url);
        }
    }

    // ---- callbacks (push service threads): record state, complete futures, no HTTP ----

    private void onServerFrame(byte[] frame, CompletableFuture<ApnsFrames.ConnectionResponse> answer,
            AtomicBoolean accepted) {
        Optional<ApnsFrames.ServerFrame> parsed = ApnsFrames.parse(frame);
        if (parsed.isEmpty()) {
            return;
        }
        if (parsed.get() instanceof ApnsFrames.ConnectionResponse response) {
            String token = response.pushToken();
            if (response.status() == ApnsFrames.STATUS_OK && token != null) {
                try {
                    ptkn = HexFormat.of().formatHex(Base64.getDecoder().decode(token));
                    accepted.set(true);
                } catch (IllegalArgumentException e) {
                    logger.debug("Push token of the connect response is not base64.");
                }
            }
            answer.complete(response);
        } else if (parsed.get() instanceof ApnsFrames.Push push && accepted.get()) {
            onPush(push);
        }
    }

    private void onPush(ApnsFrames.Push push) {
        ApnsConnection local = connection;
        if (local != null) {
            local.sendBinary(ApnsFrames.ack(push.topic(), push.id()));
        }
        Optional<Map<String, Object>> decoded = PushPayloadDecoder.decode(push.payload());
        if (decoded.isEmpty()) {
            logger.debug("Ignoring push with unreadable payload ({}).", PushPayloadDecoder.kind(push.payload()));
            return;
        }
        Map<String, Object> payload = decoded.get();
        logger.debug("Push received ({}), fields {}.", PushPayloadDecoder.kind(push.payload()), payload.keySet());
        if (!sessionUuid.equals(payload.get("sessionUUID"))) {
            logger.debug("Ignoring push of another session.");
            return;
        }
        Object ec = payload.get("ec");
        if (ec instanceof Number number && number.intValue() != 0) {
            if (number.intValue() == PUSH_ERROR_CODE_ENTRY_LOCKED) {
                synchronized (stateLock) {
                    locked = true;
                }
                endChallenge(new LockedException());
            } else {
                endChallenge(new PushErrorException());
            }
            return;
        }
        if (isLegacyVerifier(payload)) {
            synchronized (stateLock) {
                legacy = true;
            }
            endChallenge(new LegacyVerifierException());
            return;
        }
        Map<String, Object> snapshot;
        synchronized (stateLock) {
            payload.forEach((k, v) -> {
                if (v != null && !v.toString().isEmpty()) {
                    merged.put(k, v);
                }
            });
            snapshot = new LinkedHashMap<>(merged);
        }
        int next = number(payload.get("nextStep"));
        if (next == 2) {
            step2.complete(snapshot);
        } else if (next == 4 && payload.get("data") != null) {
            step4.complete(snapshot);
        } else if ((next == 4 && payload.get("encryptedCode") != null) || next == 6) {
            finalState = snapshot;
            finalPush.complete(snapshot);
        }
    }

    private boolean isLegacyVerifier(Map<String, Object> payload) {
        Object txnid = payload.get("txnid");
        if (!(txnid instanceof String text) || !text.endsWith("_W")) {
            return false;
        }
        String[] parts = text.split("_");
        if (parts.length < 3) {
            return false;
        }
        try {
            return new String(Base64.getDecoder().decode(parts[2]), StandardCharsets.UTF_8).equals(ptkn);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static int number(@Nullable Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return -1;
    }

    private void endChallenge(Exception reason) {
        step2.completeExceptionally(reason);
        step4.completeExceptionally(reason);
        finalPush.completeExceptionally(reason);
    }

    // ---- submit (scheduler thread) ----

    @Override
    public PendingInfo pendingInfo() {
        return new PendingInfo(Delivery.APPLE_DEVICE, null);
    }

    @Override
    public CodeResult submit(String code) throws InterruptedException {
        if (closed.get() || !consumed.compareAndSet(false, true)) {
            return new CodeResult.ChallengeEnded();
        }
        // The legacy verifier validates the same code through the trusted-device endpoint.
        pendingCode = code;
        try {
            return exchangeCode(code);
        } catch (IOException e) {
            return new CodeResult.Temporary();
        }
    }

    private CodeResult exchangeCode(String code) throws IOException, InterruptedException {
        Map<String, Object> second;
        try {
            second = await(step2);
        } catch (WaitFailure failure) {
            return failure.result(this);
        }
        Spake2PlusProver prover = new Spake2PlusProver();
        byte[] x;
        try {
            x = prover.start(code, decode(second.get("salt")));
        } catch (IllegalArgumentException e) {
            logger.debug("Bridge push has no usable salt.");
            return new CodeResult.WrongCode();
        }
        CodeResult stepResult = postStep("2", x, second, 2);
        if (stepResult != null) {
            return stepResult;
        }
        Map<String, Object> fourth;
        try {
            fourth = await(step4);
        } catch (WaitFailure failure) {
            return failure.result(this);
        }
        Spake2PlusProver.Result proved;
        try {
            String[] parts = new String(decode(fourth.get("data")), StandardCharsets.US_ASCII).split("_");
            if (parts.length < 2) {
                return new CodeResult.WrongCode();
            }
            proved = prover.finish(Base64.getDecoder().decode(parts[0]), Base64.getDecoder().decode(parts[1]));
        } catch (Spake2PlusProver.ProtocolException | IllegalArgumentException e) {
            logger.debug("Bridge confirmation failed.");
            return new CodeResult.WrongCode();
        }
        stepResult = postStep("4", proved.confirmP(), fourth, 4);
        if (stepResult != null) {
            return stepResult;
        }
        Map<String, Object> last;
        try {
            last = await(finalPush);
        } catch (WaitFailure failure) {
            return failure.result(this);
        }
        Object encrypted = last.get("encryptedCode");
        if (encrypted == null) {
            logger.debug("Bridge push carries no encrypted code.");
            return new CodeResult.WrongCode();
        }
        String text = encrypted.toString();
        byte[] bytes;
        try {
            bytes = decodeEncryptedCode(text);
        } catch (IllegalArgumentException e) {
            logger.debug(
                    "Bridge code is not valid base64 (type {}, {} characters, whitespace {}, URL-safe characters {}).",
                    encrypted.getClass().getSimpleName(), text.length(), text.chars().anyMatch(Character::isWhitespace),
                    text.indexOf('-') >= 0 || text.indexOf('_') >= 0);
            return new CodeResult.WrongCode();
        }
        String plain;
        try {
            plain = BridgeCipher.decryptCode(bytes, proved.verifierKey());
        } catch (GeneralSecurityException e) {
            logger.debug("Bridge code could not be decrypted ({}, version byte {}, {} bytes).",
                    e.getClass().getSimpleName(), bytes.length > 0 ? bytes[0] & 0xff : -1, bytes.length);
            return new CodeResult.WrongCode();
        }
        return validate(plain);
    }

    /**
     * Decodes the encrypted code like a browser decodes base64: ASCII whitespace in the value is ignored.
     *
     * @param text the value of {@code encryptedCode}
     * @return the decoded bytes
     * @throws IllegalArgumentException if the value is not base64
     */
    static byte[] decodeEncryptedCode(String text) {
        return Base64.getDecoder().decode(text.replaceAll("[\\t\\n\\f\\r ]", ""));
    }

    private CodeResult validate(String plainCode) throws IOException, InterruptedException {
        String url = BRIDGE_ENDPOINT + "/code/validate";
        SessionResponse response = session.exchange("POST", url,
                json(Map.of("sessionUUID", sessionUuid, "code", plainCode)), null);
        return CodeValidation.classify(response);
    }

    /** @return {@code null} if the step was accepted, otherwise the result to return */
    private @Nullable CodeResult postStep(String step, byte[] data, Map<String, Object> push, int nextStep)
            throws IOException, InterruptedException {
        SessionResponse response = session.exchange("POST", BRIDGE_ENDPOINT + "/step/" + step,
                json(stepBody(data, push, nextStep)), null);
        CodeResult result = CodeValidation.classify(response);
        if (result instanceof CodeResult.Accepted) {
            return null;
        }
        // A bad request on a step means Apple dropped the exchange, the same as a wrong code.
        return result;
    }

    private Map<String, Object> stepBody(byte[] data, Map<String, Object> push, int nextStep) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("sessionUUID", sessionUuid);
        body.put("data", Base64.getEncoder().encodeToString(data));
        body.put("ptkn", ptkn);
        putIfPresent(body, "idmsdata", push.get("idmsdata"));
        putIfPresent(body, "akdata", push.get("akdata"));
        body.put("nextStep", nextStep);
        return body;
    }

    private static void putIfPresent(Map<String, Object> body, String name, @Nullable Object value) {
        if (value == null || value.toString().isEmpty()) {
            return;
        }
        // An object is sent as its JSON text.
        body.put(name, value instanceof String ? value : String.valueOf(JsonUtils.toJson(value)));
    }

    @Override
    public void afterTrust() throws IOException, InterruptedException, ICloudApiResponseException {
        Map<String, Object> last = finalState;
        if (last == null) {
            return;
        }
        int step = number(last.get("nextStep")) == 6 ? 6 : 4;
        String url = BRIDGE_ENDPOINT + "/step/" + step;
        SessionResponse response = session.exchange("POST", url,
                json(stepBody("done".getBytes(StandardCharsets.UTF_8), last, step)), null);
        if (response.statusCode() >= 300) {
            throw response.toException(url);
        }
    }

    private static byte[] decode(@Nullable Object value) {
        if (value == null) {
            throw new IllegalArgumentException("value missing");
        }
        return Base64.getDecoder().decode(value.toString());
    }

    private static String json(Object body) {
        return String.valueOf(JsonUtils.toJson(body));
    }

    /** Why a wait for a push did not deliver one. */
    private static final class WaitFailure extends Exception {
        private static final long serialVersionUID = 1L;
        private final transient @Nullable Throwable reason;

        WaitFailure(@Nullable Throwable reason) {
            this.reason = reason;
        }

        CodeResult result(BridgeChallenge challenge) throws InterruptedException {
            Throwable local = reason;
            if (local instanceof LockedException) {
                return new CodeResult.Locked(LockReason.CODE_ENTRY_LOCKED);
            }
            if (local instanceof LegacyVerifierException) {
                challenge.closeConnection();
                return new TrustedDeviceChallenge(challenge.session).submit(challenge.pendingCode());
            }
            if (local instanceof ChallengeClosedException || challenge.closed.get()) {
                return new CodeResult.ChallengeEnded();
            }
            return new CodeResult.WrongCode();
        }
    }

    private volatile String pendingCode = "";

    private String pendingCode() {
        return pendingCode;
    }

    private Map<String, Object> await(CompletableFuture<Map<String, Object>> future)
            throws WaitFailure, InterruptedException {
        try {
            return future.get(pushWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw new WaitFailure(e.getCause());
        } catch (TimeoutException e) {
            throw new WaitFailure(null);
        }
    }

    private void closeConnection() {
        ApnsConnection local = connection;
        if (local != null) {
            local.close();
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        endChallenge(new ChallengeClosedException());
        closeConnection();
    }
}
