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
package org.openhab.binding.tplinksmarthome.internal.transport.tpap;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.BytesRequestContent;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.tplinksmarthome.internal.ConnectionClosedException;
import org.openhab.binding.tplinksmarthome.internal.klap.TPLinkCredentials;
import org.openhab.binding.tplinksmarthome.internal.transport.DeviceTransport;
import org.openhab.binding.tplinksmarthome.internal.transport.TransportAuthenticationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Client side of TP-Link's TPAP protocol, a SPAKE2+ login used by SMART devices since firmware 1.4.
 * <p>
 * The login consists of three JSON requests posted to the root path: an unauthenticated {@code discover} request
 * that announces the login parameters, {@code pake_register} and {@code pake_share}. Data requests are encrypted
 * with AES/CCM using keys derived from the SPAKE2+ shared key and posted to {@code /stok=<session id>/ds}.
 * <p>
 * Every refused {@code pake_share} counts towards the device's lockout after failed logins, so this transport tries
 * only the account credentials, once per login, and never retries a rejected login on its own.
 *
 * @author Christopher Smith - Initial contribution, derived from the tapocontrol TPAP protocol by Simmon Yau
 */
@NonNullByDefault
public class TpapTransport implements DeviceTransport {

    private static final long TIMEOUT_MS = 5_000;
    private static final int DEFAULT_PAKE_ITERATIONS = 10_000;
    private static final int MAX_PAKE_ITERATIONS = 100_000;
    private static final int STAT_ACCESS_ERROR = -2203;
    private static final Set<Integer> AUTHENTICATION_ERRORS = Set.of(STAT_ACCESS_ERROR, -1501, 1111, -1005, 1100, 1003,
            -40412);
    private static final Set<Integer> SESSION_LOST_ERRORS = Set.of(-2402, -2101, -40420, -40421, -40401);
    private static final Set<String> DEFAULT_PASSCODE_TYPES = Set.of("default_userpw", "setupcode");
    private static final String CIPHER_AES_128_CCM = "aes_128_ccm";

    private final Logger logger = LoggerFactory.getLogger(TpapTransport.class);
    private final SecureRandom random = new SecureRandom();
    private final HttpClient httpClient;
    private final Supplier<TPLinkCredentials> credentials;
    private final TpapSession session;

    private @Nullable String host;
    // Set for good by close(), so an exchange that captured this transport before then doesn't log in again
    private volatile boolean closed;

    /**
     * Login parameters the device announces in its {@code discover} reply.
     *
     * @param tls whether the device asks for TLS, which this transport doesn't support
     * @param pake passcode types the device offers
     * @param dac whether the device asks for device attestation, which this transport doesn't support
     * @param mac device MAC address, needed for the default passcode and one password encoding
     */
    record Parameters(boolean tls, List<Integer> pake, boolean dac, String mac) {
    }

    /**
     * @param httpClient started HTTP client
     * @param host device address, optionally with a port
     * @param credentials account credentials, fetched at every login
     */
    public TpapTransport(HttpClient httpClient, @Nullable String host, Supplier<TPLinkCredentials> credentials) {
        this.httpClient = httpClient;
        this.host = host;
        this.credentials = credentials;
        this.session = new TpapSession(host == null ? "" : host);
    }

    @Override
    public synchronized void setHost(String host) {
        if (!host.equals(this.host)) {
            this.host = host;
            dropSession();
        }
    }

    @Override
    public void close() {
        closed = true;
        dropSession();
    }

    private void dropSession() {
        session.reset();
    }

    @Override
    public String exchange(String payload) throws IOException {
        TPLinkCredentials account = credentials.get();
        synchronized (this) {
            for (int attempt = 1;; attempt++) {
                if (!session.isHandshakeComplete()) {
                    login(account);
                }
                TpapSession.EncryptedPayload request = session.encryptRequest(payload);
                ContentResponse response = post(
                        url("/stok=" + session.getSessionId() + "/ds")
                                .headers(headers -> headers.put(HttpHeader.CONTENT_TYPE, "application/octet-stream")),
                        new BytesRequestContent(request.data()));
                byte[] body = response.getContent();
                JsonObject plainReply = json(body);
                if (response.getStatus() == 200 && plainReply == null) {
                    return session.decryptResponse(body, request.sequence());
                }
                // A device that dropped the session can't encrypt its answer, so a plain reply reports an error
                dropSession();
                Integer code = plainReply == null ? null : errorCode(plainReply, "err_code");
                if (code != null && AUTHENTICATION_ERRORS.contains(code)) {
                    throw new TransportAuthenticationException(
                            "The device rejected the TP-Link account credentials (" + code + ")");
                }
                if (code == null || !SESSION_LOST_ERRORS.contains(code) || attempt >= 2) {
                    throw new IOException("TPAP request failed, HTTP status " + response.getStatus()
                            + (code == null ? "" : ", device error " + code));
                }
                logger.trace("TPAP session dropped by {}, logging in again", host);
            }
        }
    }

    private void login(TPLinkCredentials account) throws IOException {
        dropSession();
        Parameters params = discover();
        if (params.tls() || params.dac()) {
            throw new IOException("The device asks for TLS or device attestation for its TPAP login");
        }
        String passcodeType = selectPasscodeType(params.pake());
        String username;
        String passcode;
        if (DEFAULT_PASSCODE_TYPES.contains(passcodeType)) {
            if (!params.mac().matches("[0-9a-fA-F]{12}")) {
                throw new IOException("The TPAP login needs the device MAC address for the default passcode");
            }
            username = "";
            passcode = Spake2p.macPassFromDeviceMac(params.mac());
        } else {
            if (!account.areSet()) {
                throw new TransportAuthenticationException("No TP-Link account credentials available");
            }
            username = account.username();
            passcode = account.password();
        }

        byte[] userRandom = new byte[32];
        random.nextBytes(userRandom);
        JsonObject register = new JsonObject();
        register.addProperty("sub_method", "pake_register");
        register.addProperty("username", Spake2p.md5Hex("admin"));
        register.addProperty("user_random", Base64.getEncoder().encodeToString(userRandom));
        JsonArray cipherSuites = new JsonArray();
        cipherSuites.add(1);
        register.add("cipher_suites", cipherSuites);
        JsonArray encryption = new JsonArray();
        encryption.add(CIPHER_AES_128_CCM);
        register.add("encryption", encryption);
        register.addProperty("passcode_type", passcodeType);
        JsonObject registered = loginStep(register, "pake_register");

        JsonObject extraCrypt = registered.get("extra_crypt") instanceof JsonObject crypt ? crypt : new JsonObject();
        String credentialsString = Spake2p.buildCredentials(extraCrypt, username, passcode, params.mac());
        JsonElement announcedIterations = registered.get("iterations");
        int iterations = announcedIterations == null || announcedIterations.isJsonNull() ? DEFAULT_PAKE_ITERATIONS
                : intOrZero(announcedIterations);
        if (iterations <= 0 || iterations > MAX_PAKE_ITERATIONS) {
            throw new IOException("The TPAP register response has invalid iterations");
        }
        if (intOrZero(registered.get("cipher_suites")) != 1 || !CIPHER_AES_128_CCM
                .equals(string(registered, "encryption").toLowerCase(Locale.ROOT).replace("-", "_"))) {
            throw new IOException("The device offers an unsupported TPAP session cipher");
        }
        Spake2p.Spake2pResult result;
        try {
            result = Spake2p.spake2pShare(credentialsString.getBytes(StandardCharsets.UTF_8),
                    decode(registered, "dev_salt"), iterations, userRandom, decode(registered, "dev_random"),
                    decode(registered, "dev_share"));
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid TPAP register response", e);
        }

        JsonObject share = new JsonObject();
        share.addProperty("sub_method", "pake_share");
        share.addProperty("user_share", Base64.getEncoder().encodeToString(result.userShare()));
        share.addProperty("user_confirm", Base64.getEncoder().encodeToString(result.userConfirm()));
        JsonObject shared = loginStep(share, "pake_share");

        byte[] expectedConfirm = Base64.getEncoder().encode(result.devConfirm());
        if (!MessageDigest.isEqual(expectedConfirm, string(shared, "dev_confirm").getBytes(StandardCharsets.UTF_8))) {
            throw new IOException("The device's TPAP confirmation doesn't match");
        }
        String sessionId = shared.has("sessionId") ? string(shared, "sessionId") : string(shared, "stok");
        long startSeq;
        try {
            startSeq = Long.parseLong(string(shared, "start_seq"));
        } catch (NumberFormatException e) {
            throw new IOException("The TPAP share response has an invalid start_seq", e);
        }
        if (sessionId.isEmpty() || startSeq < 0 || startSeq > 0xFFFFFFFFL) {
            throw new IOException("The TPAP share response has invalid session fields");
        }
        session.establish(sessionId, result.sharedKey(), startSeq);
        logger.trace("TPAP session established with {}", host);
    }

    /**
     * The {@code discover} request doesn't count towards the lockout after failed logins.
     */
    private Parameters discover() throws IOException {
        JsonObject request = new JsonObject();
        request.addProperty("sub_method", "discover");
        JsonObject result = loginStep(request, "discover");
        String mac = string(result, "mac").replace(":", "").replace("-", "");
        if (!(result.get("tpap") instanceof JsonObject tpap)) {
            // Devices in compatibility mode announce nothing and take the account password
            return new Parameters(false, List.of(2), false, mac);
        }
        if (!(tpap.get("pake") instanceof JsonArray offered)) {
            throw new IOException("The device announces no TPAP passcode type");
        }
        List<Integer> pake = new ArrayList<>();
        offered.forEach(entry -> pake.add(intOrZero(entry)));
        return new Parameters(intOrZero(tpap.get("tls")) != 0, pake, intOrZero(tpap.get("dac")) == 1, mac);
    }

    static String selectPasscodeType(List<Integer> pake) {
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

    private JsonObject loginStep(JsonObject params, String step) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("method", "login");
        body.add("params", params);
        ContentResponse response = post(url("/"),
                new StringRequestContent("application/json", body.toString(), StandardCharsets.UTF_8));
        JsonObject reply = json(response.getContent());
        if (response.getStatus() != 200 || reply == null) {
            throw new IOException("TPAP " + step + " failed, HTTP status " + response.getStatus());
        }
        Integer code = errorCode(reply, "error_code");
        if (code != null && code != 0) {
            JsonObject info = reply.get("error_info") instanceof JsonObject errorInfo ? errorInfo : new JsonObject();
            int lockedMinutes = intOrZero(info.get("lockedMinute"));
            if (lockedMinutes > 0 || (info.has("remainAttempts") && intOrZero(info.get("remainAttempts")) == 0)) {
                throw new TransportAuthenticationException("The device blocks logins after failed attempts"
                        + (lockedMinutes > 0 ? ", for " + lockedMinutes + " minutes" : ""));
            }
            if ("pake_share".equals(step) || AUTHENTICATION_ERRORS.contains(code)) {
                throw new TransportAuthenticationException(
                        "The device rejected the TP-Link account credentials (" + code + ")");
            }
            throw new IOException("TPAP " + step + " failed with device error " + code);
        }
        if (!(reply.get("result") instanceof JsonObject result)) {
            throw new IOException("TPAP " + step + " answered without a result");
        }
        return result;
    }

    private static byte[] decode(JsonObject object, String member) throws IOException {
        String value = string(object, member);
        if (value.isEmpty()) {
            throw new IOException("The TPAP register response has no " + member);
        }
        return Base64.getDecoder().decode(value);
    }

    private static @Nullable JsonObject json(byte[] data) {
        if (data.length == 0 || data[0] != '{') {
            return null;
        }
        try {
            JsonElement element = JsonParser.parseString(new String(data, StandardCharsets.UTF_8));
            return element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (JsonParseException e) {
            return null;
        }
    }

    private static @Nullable Integer errorCode(JsonObject reply, String fallback) {
        JsonElement code = reply.has("error_code") ? reply.get("error_code") : reply.get(fallback);
        return code == null ? null : intOrZero(code);
    }

    private static int intOrZero(@Nullable JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) {
            return 0;
        }
        try {
            return element.getAsJsonPrimitive().isBoolean() ? (element.getAsBoolean() ? 1 : 0) : element.getAsInt();
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String string(JsonObject object, String member) {
        JsonElement value = object.get(member);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
    }

    private Request url(String path) throws IOException {
        String deviceHost = host;
        if (deviceHost == null || deviceHost.isBlank()) {
            throw new IOException("No device address configured");
        }
        return httpClient.newRequest("http://" + deviceHost + path);
    }

    private ContentResponse post(Request request, Request.Content content) throws IOException {
        if (closed) {
            throw new ConnectionClosedException();
        }
        try {
            return request.method(HttpMethod.POST).body(content).timeout(TIMEOUT_MS, TimeUnit.MILLISECONDS).send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting for the device");
        } catch (TimeoutException e) {
            throw new IOException("Timeout waiting for the device", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw new IOException(cause != null ? cause.getMessage() : e.getMessage(), e);
        }
    }
}
