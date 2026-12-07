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
package org.openhab.binding.tapocontrol.internal.api.protocol.tpap;

import static org.openhab.binding.tapocontrol.internal.TapoControlHandlerFactory.GSON;
import static org.openhab.binding.tapocontrol.internal.constants.TapoBindingSettings.*;
import static org.openhab.binding.tapocontrol.internal.constants.TapoErrorCode.*;
import static org.openhab.binding.tapocontrol.internal.helpers.utils.ByteUtils.byteArrayToHex;
import static org.openhab.binding.tapocontrol.internal.helpers.utils.JsonUtils.isValidJson;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BytesRequestContent;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.tapocontrol.internal.api.TapoConnectorInterface;
import org.openhab.binding.tapocontrol.internal.api.protocol.TapoProtocolInterface;
import org.openhab.binding.tapocontrol.internal.dto.TapoBaseRequestInterface;
import org.openhab.binding.tapocontrol.internal.dto.TapoRequest;
import org.openhab.binding.tapocontrol.internal.dto.TapoResponse;
import org.openhab.binding.tapocontrol.internal.helpers.TapoCredentials;
import org.openhab.binding.tapocontrol.internal.helpers.TapoErrorHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/**
 * Handler class for the TPAP protocol (SPAKE2+ based login) used by SMART.* Tapo devices since firmware 1.4.0,
 * which no longer accept KLAP or AES logins.
 * <p>
 * The login consists of three unauthenticated JSON steps posted to the root path: an unauthenticated
 * {@code discover} probe (which does not count towards the device's failed-login lockout),
 * {@code pake_register} and {@code pake_share}. Data requests are encrypted with AES/CCM using keys derived
 * from the SPAKE2+ shared key and posted to {@code /stok=<session id>/ds}; the session id is part of the URL,
 * so no cookie handling is needed.
 *
 * @author Simmon Yau - Initial contribution
 */
@NonNullByDefault
public class TtapProtocol implements TapoProtocolInterface {

    private enum SuccessState {
        failed,
        retry,
        success
    };

    // Error codes and limits from the device's TPAP implementation
    private static final int DEFAULT_PAKE_ITERATIONS = 10_000;
    private static final int MAX_PAKE_ITERATIONS = 100_000;
    private static final int STAT_ACCESS_ERROR = -2203;
    private static final Set<Integer> AUTHENTICATION_ERRORS = Set.of(-1501, 1111, -1005, 1100, 1003, -40412);
    private static final Set<Integer> RETRYABLE_ERRORS = Set.of(1002, 1112, -1001, 9999, -40401, -40413);
    private static final Set<Integer> SESSION_LOST_ERROR_CODES = Set.of(-2402, -2101, -40420, -40421, -40401);
    private static final Set<String> DEFAULT_PASSCODE_TYPES = Set.of("default_userpw", "setupcode");
    private static final String CIPHER_AES_128_CCM = "aes_128_ccm";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final Logger logger = LoggerFactory.getLogger(TtapProtocol.class);
    protected final TapoConnectorInterface httpDelegator;
    private TtapSession session;
    private String uid;
    private ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    @Nullable
    private TapoCredentials credentials;
    @Nullable
    private TtapParameters parameters;

    /**
     * TPAP parameters announced by the device in the discover reply. A missing {@code tpap} object means the
     * device runs in compatibility mode and is addressed with the default login parameters.
     */
    record TtapParameters(int tls, @Nullable List<Integer> pake, boolean dac, @Nullable String mac,
            @Nullable String owner) {
        static TtapParameters fromAnnounced(@Nullable JsonObject announced, @Nullable String resultMac) {
            if (announced == null) {
                return new TtapParameters(0, List.of(2), false, resultMac, null);
            }
            Integer tlsValue = asInt(announced.get("tls"));
            int tls = tlsValue == null ? 0 : tlsValue;
            boolean dac = Objects.equals(asInt(announced.get("dac")), 1);
            return new TtapParameters(tls, parsePakeList(announced.get("pake")), dac, resultMac, null);
        }

        private static @Nullable Integer asInt(@Nullable JsonElement element) {
            if (element == null || !element.isJsonPrimitive()) {
                return null;
            }
            JsonPrimitive primitive = element.getAsJsonPrimitive();
            if (primitive.isBoolean()) {
                return null;
            }
            if (primitive.isNumber()) {
                /* Gson may hold the number lazily, so parse it exactly instead of truncating fractions */
                try {
                    return new BigDecimal(primitive.getAsString()).toBigIntegerExact().intValueExact();
                } catch (ArithmeticException e) {
                    return null;
                }
            }
            try {
                return Integer.parseInt(primitive.getAsString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static @Nullable List<Integer> parsePakeList(@Nullable JsonElement element) {
            if (element == null || !element.isJsonArray()) {
                return null;
            }
            JsonArray array = element.getAsJsonArray();
            if (array.isEmpty()) {
                return List.of();
            }
            List<Integer> parsed = new ArrayList<>();
            for (JsonElement entry : array) {
                Integer value = asInt(entry);
                if (value != null) {
                    parsed.add(value);
                }
            }
            return parsed.isEmpty() ? null : List.copyOf(parsed);
        }
    }

    /***********************
     * Init Class
     **********************/
    public TtapProtocol(TapoConnectorInterface httpDelegator) {
        this.httpDelegator = httpDelegator;
        uid = httpDelegator.getThingUID() + " / HTTP-TPAP";
        session = new TtapSession(uid);
    }

    /*
     * Requests run on virtual threads that share this session, and login/logout reset it. Serialize everything
     * that touches session state on this instance so a concurrent reset or re-handshake cannot corrupt an
     * in-flight request.
     */
    @Override
    public synchronized boolean login(TapoCredentials tapoCredentials) throws TapoErrorHandler {
        logger.trace("({}) login to device", uid);
        session.reset();
        credentials = tapoCredentials;
        TtapParameters params = parameters != null ? parameters : probe();
        if (params == null) {
            throw new TapoErrorHandler(ERR_BINDING_TPAP_NOT_SUPPORTED, "device does not offer TPAP");
        }
        parameters = params;
        handshake(params, tapoCredentials);
        return isLoggedIn();
    }

    @Override
    public synchronized void logout() {
        session.reset();
        credentials = null;
        parameters = null;
        if (!executor.isShutdown()) {
            executor.shutdownNow();
        }
    }

    @Override
    public synchronized boolean isLoggedIn() {
        return session.isHandshakeComplete();
    }

    /***********************
     * LOGIN STEPS
     **********************/

    /**
     * Probe the device for TPAP support with an unauthenticated discover request. Returns null if the device
     * does not answer like a TPAP device.
     */
    private @Nullable TtapParameters probe() throws TapoErrorHandler {
        JsonObject discoverParams = new JsonObject();
        discoverParams.addProperty("sub_method", "discover");
        ContentResponse response;
        try {
            response = sendJsonRequest(getLoginUrl(), loginBody(discoverParams));
        } catch (TimeoutException e) {
            logger.debug("({}) TPAP discover probe timed out", uid);
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TapoErrorHandler(e, "error sending content");
        } catch (IOException e) {
            logger.debug("({}) TPAP discover probe failed '{}'", uid, e.getMessage());
            return null;
        }
        if (response.getStatus() != 200) {
            logger.debug("({}) TPAP discover probe answered with status {}", uid, response.getStatus());
            return null;
        }
        JsonObject reply = jsonReply(response.getContent());
        if (reply == null || !Objects.equals(errorCodeOf(reply), 0)) {
            logger.debug("({}) device does not offer TPAP (discover error_code {})", uid, errorCodeOf(reply));
            return null;
        }
        JsonObject result = jsonObjectOrNull(reply.get("result"));
        if (result == null || !"discover".equals(getStringOrNull(result.get("sub_method")))) {
            logger.debug("({}) device does not offer TPAP (unexpected discover reply)", uid);
            return null;
        }
        TtapParameters tpapParams = TtapParameters.fromAnnounced(jsonObjectOrNull(result.get("tpap")),
                getStringOrNull(result.get("mac")));
        logger.debug("({}) device offers TPAP (pake {} tls {})", uid, tpapParams.pake(), tpapParams.tls());
        return tpapParams;
    }

    private void handshake(TtapParameters params, TapoCredentials tapoCredentials) throws TapoErrorHandler {
        if (params.tls() != 0 || params.dac()) {
            throw new TapoErrorHandler(ERR_BINDING_TPAP_NOT_SUPPORTED,
                    "device requires TLS or DAC attestation for TPAP login");
        }
        String passcodeType = selectPasscodeType(params.pake());
        if (passcodeType == null) {
            throw new TapoErrorHandler(ERR_BINDING_TPAP_NOT_SUPPORTED, "have no supported pake passcode type");
        }

        String username;
        String candidate;
        if (DEFAULT_PASSCODE_TYPES.contains(passcodeType)) {
            @Nullable
            String deviceMac = params.mac();
            if (deviceMac == null || !normalizeMac(deviceMac).matches("[0-9a-fA-F]{12}")) {
                throw new TapoErrorHandler(ERR_DATA_FORMAT,
                        "TPAP login requires a valid device MAC for the default passcode");
            }
            username = "";
            candidate = Spake2p.macPassFromDeviceMac(deviceMac);
        } else {
            if (tapoCredentials.password().isBlank()) {
                throw new TapoErrorHandler(ERR_BINDING_CREDENTIALS,
                        "no credential candidates available for TPAP login");
            }
            candidate = tapoCredentials.password();
            username = tapoCredentials.username();
            checkOwner(params.owner(), username);
        }
        tryLogin(params, passcodeType, username, candidate);
    }

    /**
     * Select the pake passcode type from the announced pake list.
     */
    static @Nullable String selectPasscodeType(@Nullable List<Integer> pake) {
        if (pake == null) {
            return null;
        }
        if (pake.contains(0)) {
            return "default_userpw";
        }
        if (pake.contains(2) || pake.contains(5)) {
            return "userpw";
        }
        if (pake.contains(3)) {
            return "shared_token";
        }
        return "default_userpw";
    }

    /**
     * Abort the login if the device is owned by another TP-Link account. Only relevant for non-default passcode
     * types: a failed attempt would count towards the device's failed-login lockout.
     */
    static void checkOwner(@Nullable String owner, String username) throws TapoErrorHandler {
        if (owner == null || owner.isBlank()) {
            return;
        }
        String stripped = username.strip();
        if (stripped.isEmpty()) {
            return;
        }
        /* a lowercase username equals its own lowercase variant */
        Set<String> names = new HashSet<>();
        names.add(stripped);
        names.add(stripped.toLowerCase(Locale.ROOT));
        if (!stripped.contains("@")) {
            names.add(stripped + "@tplink.id");
            names.add(stripped.toLowerCase(Locale.ROOT) + "@tplink.id");
        }
        Set<String> expectedOwners = new HashSet<>();
        for (String name : names) {
            expectedOwners.add(Spake2p.md5Hex(name));
        }
        if (!expectedOwners.contains(owner.toLowerCase(Locale.ROOT))) {
            throw new TapoErrorHandler(ERR_BINDING_CREDENTIALS, "device is owned by another TP-Link account");
        }
    }

    private void tryLogin(TtapParameters params, String passcodeType, String username, String candidate)
            throws TapoErrorHandler {
        byte[] userRandom = new byte[32];
        SECURE_RANDOM.nextBytes(userRandom);

        JsonObject registerParams = new JsonObject();
        registerParams.addProperty("sub_method", "pake_register");
        registerParams.addProperty("username", Spake2p.md5Hex("admin"));
        registerParams.addProperty("user_random", Base64.getEncoder().encodeToString(userRandom));
        JsonArray cipherSuites = new JsonArray();
        cipherSuites.add(1);
        registerParams.add("cipher_suites", cipherSuites);
        JsonArray encryption = new JsonArray();
        encryption.add(CIPHER_AES_128_CCM);
        registerParams.add("encryption", encryption);
        registerParams.addProperty("passcode_type", passcodeType);

        JsonObject registerResult = loginStep(registerParams, "pake_register");

        JsonObject extraCrypt = jsonObjectOrNull(registerResult.get("extra_crypt"));
        if (extraCrypt == null) {
            extraCrypt = new JsonObject();
        }
        JsonElement typeElement = extraCrypt.get("type");
        String cryptType = "";
        if (typeElement != null && !typeElement.isJsonNull()) {
            if (!typeElement.isJsonPrimitive() || !typeElement.getAsJsonPrimitive().isString()) {
                throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP register response has invalid extra_crypt type");
            }
            cryptType = typeElement.getAsString();
        }

        String macNoColon = normalizeMac(params.mac());
        if (!username.isEmpty() && "password_shadow".equalsIgnoreCase(cryptType) && isPasswordShadowId3(extraCrypt)
                && !macNoColon.matches("[0-9a-fA-F]{12}")) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT,
                    "TPAP login requires the device MAC for the device's password encoding");
        }

        String credentialsString = Spake2p.buildCredentials(extraCrypt, username, candidate, macNoColon);

        String devRandomB64 = getStringOrEmpty(registerResult.get("dev_random"));
        if (devRandomB64.isEmpty()) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP register response missing dev_random");
        }
        String devSaltB64 = getStringOrEmpty(registerResult.get("dev_salt"));
        if (devSaltB64.isEmpty()) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP register response missing dev_salt");
        }
        String devShareB64 = getStringOrEmpty(registerResult.get("dev_share"));
        if (devShareB64.isEmpty()) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP register response missing dev_share");
        }

        if (!Objects.equals(parseOptionalInt(registerResult.get("cipher_suites")), 1)) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP register response has invalid cipher_suites");
        }

        Integer iterations;
        JsonElement iterationsElement = registerResult.get("iterations");
        if (iterationsElement == null || iterationsElement.isJsonNull()) {
            iterations = DEFAULT_PAKE_ITERATIONS;
        } else {
            iterations = parseOptionalInt(iterationsElement);
        }
        if (iterations == null || iterations <= 0 || iterations > MAX_PAKE_ITERATIONS) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP register response has invalid iterations");
        }

        String encryptionName = getStringOrEmpty(registerResult.get("encryption"));
        if (encryptionName.isEmpty()) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP register response missing encryption");
        }
        if (!CIPHER_AES_128_CCM.equals(encryptionName.toLowerCase(Locale.ROOT).replace("-", "_"))) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "Unsupported TPAP session cipher: " + encryptionName);
        }

        byte[] devRandomBytes;
        byte[] devSaltBytes;
        byte[] devShareBytes;
        try {
            devRandomBytes = Base64.getDecoder().decode(devRandomB64);
            devSaltBytes = Base64.getDecoder().decode(devSaltB64);
            devShareBytes = Base64.getDecoder().decode(devShareB64);
        } catch (IllegalArgumentException e) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "Invalid TPAP register response");
        }

        Spake2p.Spake2pResult result = Spake2p.spake2pShare(credentialsString.getBytes(StandardCharsets.UTF_8),
                devSaltBytes, iterations, userRandom, devRandomBytes, devShareBytes);

        JsonObject shareParams = new JsonObject();
        shareParams.addProperty("sub_method", "pake_share");
        shareParams.addProperty("user_share", Base64.getEncoder().encodeToString(result.userShare()));
        shareParams.addProperty("user_confirm", Base64.getEncoder().encodeToString(result.userConfirm()));

        JsonObject shareResult = loginStep(shareParams, "pake_share");
        establishSession(shareResult, result);
    }

    private void establishSession(JsonObject shareResult, Spake2p.Spake2pResult result) throws TapoErrorHandler {
        String devConfirm = getStringOrEmpty(shareResult.get("dev_confirm"));
        if (devConfirm.isEmpty()) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP share response missing dev_confirm");
        }
        String expectedConfirm = Base64.getEncoder().encodeToString(result.devConfirm());
        if (!MessageDigest.isEqual(expectedConfirm.getBytes(StandardCharsets.UTF_8),
                devConfirm.getBytes(StandardCharsets.UTF_8))) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP confirmation mismatch");
        }

        String sessionId = getStringOrEmpty(shareResult.get("sessionId"));
        if (sessionId.isEmpty()) {
            sessionId = getStringOrEmpty(shareResult.get("stok"));
        }
        JsonElement startSeqElement = shareResult.get("start_seq");
        if (sessionId.isEmpty() || startSeqElement == null || startSeqElement.isJsonNull()) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "Missing session fields from device");
        }
        Long startSeq = parseOptionalLong(startSeqElement);
        if (startSeq == null) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "Invalid session fields from device");
        }
        if (startSeq < 0 || startSeq > 0xFFFFFFFFL) {
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP share response has invalid start_seq");
        }
        session.establish(sessionId, result.sharedKey(), startSeq);
    }

    private JsonObject loginStep(JsonObject params, String step) throws TapoErrorHandler {
        ContentResponse response;
        try {
            response = sendJsonRequest(getLoginUrl(), loginBody(params));
        } catch (TimeoutException e) {
            logger.debug("({}) TPAP {} timed out", uid, step);
            throw new TapoErrorHandler(ERR_BINDING_CONNECT_TIMEOUT, "TPAP " + step + " timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TapoErrorHandler(e, "error sending content");
        } catch (IOException e) {
            logger.debug("({}) TPAP {} failed '{}'", uid, step, e.getMessage());
            throw new TapoErrorHandler(ERR_BINDING_SEND_REQUEST, "TPAP " + step + " failed: " + e.getMessage());
        }
        if (response.getStatus() != 200) {
            logger.debug("({}) TPAP {} answered with status {}", uid, step, response.getStatus());
            throw new TapoErrorHandler(ERR_BINDING_HTTP_RESPONSE,
                    "TPAP " + step + " failed: status " + response.getStatus());
        }
        JsonObject reply = jsonReply(response.getContent());
        if (reply == null) {
            logger.debug("({}) TPAP {} answered with invalid JSON", uid, step);
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP " + step + " failed: invalid response");
        }
        handleLoginError(reply, step);
        JsonObject result = jsonObjectOrNull(reply.get("result"));
        if (result == null) {
            logger.debug("({}) TPAP {} answered without a result object", uid, step);
            throw new TapoErrorHandler(ERR_DATA_FORMAT, "TPAP " + step + " failed: missing result object");
        }
        return result;
    }

    /**
     * Translate a non-zero error_code of a login step into the matching error. A refused {@code pake_share} is
     * never retried by the caller, as every attempt counts towards the device's failed-login lockout.
     */
    private void handleLoginError(JsonObject reply, String step) throws TapoErrorHandler {
        Integer errorCode = errorCodeOf(reply);
        if (Objects.equals(errorCode, 0)) {
            return;
        }

        JsonObject errorInfo = jsonObjectOrNull(reply.get("error_info"));
        if (errorInfo == null) {
            errorInfo = new JsonObject();
        }
        Integer lockedMinutes = parseOptionalInt(errorInfo.get("lockedMinute"));
        Integer remainAttempts = parseOptionalInt(errorInfo.get("remainAttempts"));

        if ((lockedMinutes != null && lockedMinutes > 0) || Objects.equals(remainAttempts, 0)) {
            session.reset();
            String message = "TPAP " + step + " failed: device blocked after failed logins";
            if (lockedMinutes != null && lockedMinutes > 0) {
                message += ", retry in " + lockedMinutes + " minutes";
            }
            logger.debug("({}) {}", uid, message);
            throw new TapoErrorHandler(ERR_BINDING_DEVICE_BLOCKED, message);
        }

        String attemptsLeft = remainAttempts != null ? ", " + remainAttempts + " attempts left before the device locks"
                : "";

        if ("pake_share".equals(step)) {
            session.reset();
            if (Objects.equals(errorCode, STAT_ACCESS_ERROR)
                    || (errorCode != null && AUTHENTICATION_ERRORS.contains(errorCode))) {
                throw new TapoErrorHandler(ERR_BINDING_CREDENTIALS, "TPAP " + step
                        + " failed: credentials rejected by device (" + rawCode(errorCode) + ")" + attemptsLeft);
            }
            throw new TapoErrorHandler(rawCode(errorCode),
                    "TPAP " + step + " failed: device error " + rawCode(errorCode) + attemptsLeft);
        }

        if (errorCode != null && RETRYABLE_ERRORS.contains(errorCode)) {
            // retryable without invalidating the session
            throw new TapoErrorHandler(rawCode(errorCode),
                    "TPAP " + step + " failed: device error " + rawCode(errorCode));
        }
        session.reset();
        if (errorCode != null && AUTHENTICATION_ERRORS.contains(errorCode)) {
            throw new TapoErrorHandler(ERR_BINDING_CREDENTIALS,
                    "TPAP " + step + " failed: credentials rejected by device (" + errorCode + ")");
        }
        throw new TapoErrorHandler(rawCode(errorCode), "TPAP " + step + " failed: device error " + rawCode(errorCode));
    }

    /***********************
     * Request Sender
     **********************/

    /*
     * send synchron request - response will be handled in [asyncResponseReceived()] function
     */
    @Override
    public synchronized void sendRequest(TapoRequest tapoRequest) throws TapoErrorHandler {
        String command = tapoRequest.method();
        logger.trace("({}) sending encrypted request: '{}' to '{}'", uid, tapoRequest, getDsUrl());
        try {
            TtapSession.EncryptedPayload payload = session.encryptRequest(tapoRequest.toString());
            ContentResponse response = sendBinaryRequest(getDsUrl(), payload.data());
            if (response.getStatus() != 200) {
                throw new TapoErrorHandler(ERR_BINDING_HTTP_RESPONSE,
                        "TPAP secure request failed: status " + response.getStatus());
            }
            byte[] body = response.getContent();
            JsonObject plainReply = jsonReply(body);
            if (plainReply != null) {
                Integer lostCode = sessionLostCode(plainReply);
                if (lostCode != null && SESSION_LOST_ERROR_CODES.contains(lostCode)) {
                    session.reset();
                    throw new TapoErrorHandler(ERR_BINDING_HTTP_RESPONSE, "TPAP session lost");
                }
                throw new TapoErrorHandler(ERR_DATA_DECRYPTING, "TPAP response was not encrypted");
            }
            String decrypted = session.decryptResponse(body, payload.sequence());
            asyncResponseReceived(decrypted, command);
        } catch (TimeoutException e) {
            logger.debug("({}) sendRequest timeout'{}'", uid, e.getMessage());
            throw new TapoErrorHandler(ERR_BINDING_CONNECT_TIMEOUT, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TapoErrorHandler(e, "error sending content");
        } catch (IOException e) {
            logger.debug("({}) sendRequest failed'{}'", uid, e.getMessage());
            throw new TapoErrorHandler(ERR_BINDING_SEND_REQUEST, e.getMessage());
        }
    }

    /**
     * handle asynchron request-response
     * pushes (decrypted) TapoResponse to [httpDelegator.handleResponse()]-function
     */
    @Override
    public void sendAsyncRequest(TapoBaseRequestInterface tapoRequest) throws TapoErrorHandler {
        if (executor.isShutdown()) {
            executor = Executors.newVirtualThreadPerTaskExecutor();
        }
        executor.submit(() -> {
            try {
                sendRequestRetryable(tapoRequest);
            } catch (TapoErrorHandler e) {
                logger.debug("({}) sendAsyncRequest failed'{}'", uid, e.getExtendedInfo());
                httpDelegator.handleError(new TapoErrorHandler(new Exception(e), e.getExtendedInfo()));
            }
        });
    }

    /**
     * handle synchron request-response
     * pushes (decrypted) TapoResponse to [httpDelegator.handleResponse()]-function
     * retries login+command if the device dropped the session
     */
    private synchronized void sendRequestRetryable(TapoBaseRequestInterface tapoRequest) throws TapoErrorHandler {
        /*
         * send request, and retry with re-login if the device dropped the session
         * (can happen due to polling from another client e.g. Tapo App, or after idle timeout)
         */
        final int maxAttempts = 3;
        int attemptCount = 0;
        String command = tapoRequest.method();
        logger.trace("({}) sendRequestRetryable request: '{}' ", uid, tapoRequest);

        while (attemptCount < maxAttempts) {
            attemptCount++;

            if (attemptCount > 1) { // re-login using existing credentials
                switch (reLoginExistingCredentials(attemptCount, maxAttempts)) {
                    case success:
                        break; // move on to send message
                    case retry:
                        continue;
                    default:
                        return; // error
                }
            }
            try {
                TtapSession.EncryptedPayload payload = session.encryptRequest(tapoRequest.toString());
                if (logger.isTraceEnabled()) {
                    logger.trace("({}) encrypted request is '{}' with sequence '{}'", uid,
                            byteArrayToHex(payload.data()), payload.sequence());
                }

                ContentResponse response = sendBinaryRequest(getDsUrl(), payload.data());
                if (response.getStatus() != 200) {
                    logger.debug("({}) device query failed with status '{}'", uid, response.getStatus());
                    Integer lostCode = sessionLostCode(jsonReply(response.getContent()));
                    if (lostCode != null && SESSION_LOST_ERROR_CODES.contains(lostCode)) {
                        session.reset();
                        if (attemptCount < maxAttempts) {
                            continue;
                        }
                        httpDelegator.handleError(new TapoErrorHandler(ERR_BINDING_HTTP_RESPONSE, "TPAP session lost"));
                        return;
                    }
                    httpDelegator.handleError(new TapoErrorHandler(ERR_BINDING_HTTP_RESPONSE,
                            "TPAP secure request failed: status " + response.getStatus()));
                    return;
                }

                byte[] body = response.getContent();
                JsonObject plainReply = jsonReply(body);
                if (plainReply != null) {
                    // A device that dropped the session cannot encrypt its answer, so a plain reply can only
                    // report an error - it is never the answer to this request
                    Integer lostCode = sessionLostCode(plainReply);
                    if (lostCode != null && SESSION_LOST_ERROR_CODES.contains(lostCode)) {
                        logger.debug("({}) device dropped the TPAP session ({})", uid, lostCode);
                        session.reset();
                        if (attemptCount < maxAttempts) {
                            continue;
                        }
                        httpDelegator.handleError(new TapoErrorHandler(ERR_BINDING_HTTP_RESPONSE, "TPAP session lost"));
                        return;
                    }
                    if (plainReply.has("error_code")) {
                        Integer errorCode = errorCodeOf(plainReply);
                        if (errorCode == null) {
                            httpDelegator.handleError(
                                    new TapoErrorHandler(ERR_UNKNOWN, "TPAP request failed with unknown error code"));
                            return;
                        }
                        if (!Objects.equals(errorCode, 0)) {
                            if (RETRYABLE_ERRORS.contains(errorCode)) {
                                session.reset();
                                if (attemptCount < maxAttempts) {
                                    continue;
                                }
                            } else {
                                session.reset();
                                if (AUTHENTICATION_ERRORS.contains(errorCode)) {
                                    httpDelegator.handleError(new TapoErrorHandler(ERR_BINDING_CREDENTIALS,
                                            "TPAP request failed: credentials rejected by device (" + errorCode + ")"));
                                    return;
                                }
                            }
                            httpDelegator.handleError(
                                    new TapoErrorHandler(errorCode, "TPAP request failed: device error " + errorCode));
                            return;
                        }
                    }
                    httpDelegator
                            .handleError(new TapoErrorHandler(ERR_DATA_DECRYPTING, "TPAP response was not encrypted"));
                    return;
                }

                String decrypted = session.decryptResponse(body, payload.sequence());
                asyncResponseReceived(decrypted, command);
                return;
            } catch (TapoErrorHandler e) {
                httpDelegator.handleError(e);
                return;
            } catch (TimeoutException e) {
                logger.debug("({}) sendRequestRetryable timeout'{}'", uid, e.getMessage());
                httpDelegator.handleError(new TapoErrorHandler(ERR_BINDING_CONNECT_TIMEOUT, e.getMessage()));
                return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new TapoErrorHandler(e, "error sending content");
            } catch (Exception e) {
                logger.debug("({}) sendRequestRetryable failed'{}'", uid, e.getMessage());
                session.reset();
                if (e.getCause() instanceof IOException) {
                    httpDelegator.handleError(new TapoErrorHandler(ERR_BINDING_SEND_REQUEST));
                    return;
                }
                throw new TapoErrorHandler(ERR_BINDING_SEND_REQUEST, e.getMessage());
            }
        } /* end of loop */
    }

    /**
     * Try to re-login using the already-provided credentials and the cached probe result
     *
     * @param attemptCount - how many times have we tried
     * @param maxAttempts - how many attempts are allowed
     * @return
     */
    private SuccessState reLoginExistingCredentials(int attemptCount, int maxAttempts) {
        /* re-login using existing credentials - return failed if aborting */
        TapoCredentials cachedCredentials = credentials;
        TtapParameters cachedParameters = parameters;
        if (cachedCredentials == null || cachedParameters == null) {
            logger.debug("({}) sendRequestRetryable no stored credentials for re-login", uid);
            httpDelegator.handleError(new TapoErrorHandler(ERR_BINDING_LOGIN));
            return SuccessState.failed;
        }
        try {
            session.reset();
            handshake(cachedParameters, cachedCredentials);
            logger.trace("({}) sendRequestRetryable re-login successful attempt {}", uid, attemptCount);
            return SuccessState.success;
        } catch (TapoErrorHandler e) {
            // a refused pake_share counts towards the device's failed-login lockout - never retry it here
            if (e.getError() == ERR_BINDING_CREDENTIALS || e.getError() == ERR_BINDING_DEVICE_BLOCKED) {
                logger.debug("({}) sendRequestRetryable re-login rejected '{}'", uid, e.getExtendedInfo());
                httpDelegator.handleError(e);
                return SuccessState.failed;
            }
            logger.trace("({}) sendRequestRetryable error1 {}", uid, e.getExtendedInfo());
            if (attemptCount < maxAttempts) {
                return SuccessState.retry;
            }
            httpDelegator.handleError(e);
            return SuccessState.failed;
        } catch (Exception ex) {
            logger.trace("({}) sendRequestRetryable error2 {}", uid, ex.getMessage());
            if (attemptCount < maxAttempts) {
                return SuccessState.retry;
            }
            httpDelegator.handleError(new TapoErrorHandler(ERR_BINDING_LOGIN, ex.getMessage()));
            return SuccessState.failed;
        }
    }

    /************************
     * RESPONSE HANDLERS
     ************************/

    /**
     * handle synchron request-response
     * pushes (decrypted) TapoResponse to [httpDelegator.handleResponse()]-function
     */
    @Override
    public void responseReceived(ContentResponse response, String command) throws TapoErrorHandler {
        logger.trace("({}) received response content: '{}'", uid, response.getContentAsString());
        if (response.getStatus() != 200) {
            logger.debug("({}) invalid response received", uid);
            throw new TapoErrorHandler(ERR_BINDING_HTTP_RESPONSE, "invalid response receicved");
        }
        TapoResponse tapoResponse = getTapoResponse(response.getContentAsString());
        httpDelegator.handleResponse(tapoResponse, command);
    }

    /**
     * handle asynchron request-response
     * pushes (decrypted) TapoResponse to [httpDelegator.handleResponse()]-function
     */
    @Override
    public void asyncResponseReceived(String content, String command) throws TapoErrorHandler {
        try {
            TapoResponse tapoResponse = getTapoResponse(content);
            httpDelegator.handleResponse(tapoResponse, command);
        } catch (TapoErrorHandler tapoError) {
            httpDelegator.handleError(tapoError);
        }
    }

    /**
     * Get Tapo-Response from responsestring
     */
    protected TapoResponse getTapoResponse(String responseString) throws TapoErrorHandler {
        if (isValidJson(responseString)) {
            TapoResponse tapoResponse = Objects.requireNonNull(GSON.fromJson(responseString, TapoResponse.class));
            if (tapoResponse.hasError()) {
                throw new TapoErrorHandler(tapoResponse.errorCode(), tapoResponse.message());
            }
            return tapoResponse;
        } else {
            logger.debug("({}) invalid response received", uid);
            throw new TapoErrorHandler(ERR_BINDING_HTTP_RESPONSE, "invalid response receicved");
        }
    }

    /************************
     * PRIVATE HELPERS
     ************************/

    private String getLoginUrl() {
        return "http://" + httpDelegator.getBaseUrl() + "/";
    }

    private String getDsUrl() {
        return "http://" + httpDelegator.getBaseUrl() + "/stok=" + session.getSessionId() + "/ds";
    }

    private static JsonObject loginBody(JsonObject params) {
        JsonObject body = new JsonObject();
        body.addProperty("method", "login");
        body.add("params", params);
        return body;
    }

    private ContentResponse sendJsonRequest(String url, JsonObject body)
            throws IOException, InterruptedException, TimeoutException {
        Request httpRequest = httpDelegator.getHttpClient().newRequest(url).method(HttpMethod.POST);
        httpRequest.body(new StringRequestContent(CONTENT_TYPE_JSON, body.toString()));
        return send(httpRequest);
    }

    private ContentResponse sendBinaryRequest(String url, byte[] payload)
            throws IOException, InterruptedException, TimeoutException {
        Request httpRequest = httpDelegator.getHttpClient().newRequest(url).method(HttpMethod.POST);
        httpRequest.headers(h -> h.add("Content-Type", "application/octet-stream"));
        httpRequest.body(new BytesRequestContent(payload));
        return send(httpRequest);
    }

    private ContentResponse send(Request request) throws IOException, InterruptedException, TimeoutException {
        try {
            return request.timeout(TAPO_HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS).send();
        } catch (ExecutionException e) {
            /*
             * Jetty wraps transport failures in ExecutionException; rethrow I/O errors directly so callers see plain
             * IOExceptions
             */
            Throwable cause = e.getCause();
            if (cause instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("TPAP request failed", e);
        }
    }

    private static @Nullable JsonObject jsonReply(byte[] data) {
        if (data.length == 0) {
            return null;
        }
        try {
            JsonElement element = GSON.fromJson(new String(data, StandardCharsets.UTF_8), JsonElement.class);
            return jsonObjectOrNull(element);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static @Nullable Integer errorCodeOf(@Nullable JsonObject reply) {
        return reply != null ? parseOptionalInt(reply.get("error_code")) : null;
    }

    /* the /ds error replies use "err_code" as fallback key */
    private static @Nullable Integer sessionLostCode(@Nullable JsonObject reply) {
        if (reply == null) {
            return null;
        }
        JsonElement element = reply.get("error_code");
        if (element == null) {
            element = reply.get("err_code");
        }
        return parseOptionalInt(element);
    }

    private static @Nullable Integer parseOptionalInt(@Nullable JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean()) {
            return primitive.getAsBoolean() ? 1 : 0;
        }
        if (primitive.isNumber()) {
            try {
                return primitive.getAsNumber().intValue();
            } catch (RuntimeException e) {
                return null;
            }
        }
        if (primitive.isString()) {
            try {
                return Integer.parseInt(primitive.getAsString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /* start_seq may exceed the signed int range, so it is parsed as long */
    private static @Nullable Long parseOptionalLong(@Nullable JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isNumber()) {
            try {
                return primitive.getAsNumber().longValue();
            } catch (RuntimeException e) {
                return null;
            }
        }
        if (primitive.isString()) {
            try {
                return Long.parseLong(primitive.getAsString().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /* mirrors the reference's str(value or "") - any primitive is accepted */
    private static String getStringOrEmpty(@Nullable JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return "";
        }
        return element.getAsString();
    }

    private static @Nullable String getStringOrNull(@Nullable JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            return null;
        }
        return element.getAsString();
    }

    private static @Nullable JsonObject jsonObjectOrNull(@Nullable JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String normalizeMac(@Nullable String mac) {
        return mac == null ? "" : mac.replace(":", "").replace("-", "");
    }

    private static boolean isPasswordShadowId3(JsonObject extraCrypt) {
        JsonObject params = jsonObjectOrNull(extraCrypt.get("params"));
        return params != null && Objects.equals(parseOptionalInt(params.get("passwd_id")), 3);
    }

    private static int rawCode(@Nullable Integer errorCode) {
        return errorCode != null ? errorCode : ERR_UNKNOWN.getCode();
    }
}
