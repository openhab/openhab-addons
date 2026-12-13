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
package org.openhab.binding.tplinksmarthome.internal.transport.aes;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpCookie;
import org.eclipse.jetty.http.HttpCookieStore;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.openhab.binding.tplinksmarthome.internal.ConnectionClosedException;
import org.openhab.binding.tplinksmarthome.internal.klap.TPLinkCredentials;
import org.openhab.binding.tplinksmarthome.internal.transport.DeviceTransport;
import org.openhab.binding.tplinksmarthome.internal.transport.TransportAuthenticationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Client side of TP-Link's AES "secure passthrough" protocol, used by SMART devices on older firmware.
 * <p>
 * The client sends an RSA public key in a {@code handshake} request and gets back an AES-128-CBC key and IV that the
 * device encrypted with it, plus a session cookie. Every later request is AES encrypted and wrapped in a
 * {@code securePassthrough} request. A {@code login_device} request with the credentials returns a token that the
 * client adds to the URL of every data request.
 *
 * @author Christopher Smith - Initial contribution, derived from the tapocontrol secure passthrough by Christian Wild
 */
@NonNullByDefault
public class AesTransport implements DeviceTransport {

    private static final long TIMEOUT_MS = 5_000;
    private static final int RSA_KEY_SIZE = 1024;
    private static final long DEFAULT_SESSION_TIMEOUT_S = 86_400;
    /** Renew a session this long, or half its lifetime if that is shorter, before the device would expire it. */
    private static final long RENEW_MARGIN_MS = 1_200_000;
    private static final String SESSION_COOKIE = "TP_SESSIONID";
    private static final String SESSION_TIMEOUT = "TIMEOUT";
    private static final String CONTENT_TYPE_JSON = "application/json";

    /** The device rejected the credentials. */
    private static final int LOGIN_ERROR = -1501;
    private static final Set<Integer> AUTHENTICATION_ERRORS = Set.of(LOGIN_ERROR, -1005, 1003, 1100, 1111, -40412);
    /** The device dropped the session, so logging in again helps. */
    private static final Set<Integer> SESSION_ERRORS = Set.of(9999, 1002, -40401);

    private final Logger logger = LoggerFactory.getLogger(AesTransport.class);
    private final HttpClient httpClient;
    private final Supplier<List<TPLinkCredentials>> credentials;
    private final int loginVersion;

    private @Nullable String host;
    // Volatile so that close() can drop the session without waiting for an exchange in progress
    private volatile @Nullable Session session;
    // Set for good by close(), so an exchange that captured this transport before then doesn't log in again
    private volatile boolean closed;

    private record Session(SecretKeySpec key, IvParameterSpec iv, String cookie, String token, long renewAt) {
    }

    private record Handshake(SecretKeySpec key, IvParameterSpec iv, String cookie, long timeoutMs) {
    }

    /**
     * @param httpClient started HTTP client
     * @param host device address, optionally with a port
     * @param credentials candidate credentials in order of preference, fetched at every exchange
     * @param loginVersion login version the device announces in its discovery reply: 2 hashes the password, 1 sends
     *            it base64 encoded
     */
    public AesTransport(HttpClient httpClient, @Nullable String host, Supplier<List<TPLinkCredentials>> credentials,
            int loginVersion) {
        this.httpClient = httpClient;
        this.host = host;
        this.credentials = credentials;
        this.loginVersion = loginVersion;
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
        session = null;
    }

    @Override
    public String exchange(String payload) throws IOException {
        List<TPLinkCredentials> candidates = credentials.get();
        synchronized (this) {
            for (int attempt = 1;; attempt++) {
                Session active = session;
                if (active == null || System.currentTimeMillis() >= active.renewAt()) {
                    active = login(candidates);
                }
                JsonObject reply = passthrough(active, payload, "token=" + active.token());
                int errorCode = errorCode(reply);
                if (errorCode == 0) {
                    return decryptResult(active, reply);
                }
                dropSession();
                if (AUTHENTICATION_ERRORS.contains(errorCode)) {
                    throw new TransportAuthenticationException(
                            "The device rejected the TP-Link account credentials (" + errorCode + ")");
                }
                if (!SESSION_ERRORS.contains(errorCode) || attempt >= 2) {
                    throw new IOException("AES request failed with device error " + errorCode);
                }
                logger.trace("AES session rejected by {}, logging in again", host);
            }
        }
    }

    private Session login(List<TPLinkCredentials> candidates) throws IOException {
        dropSession();
        if (candidates.isEmpty()) {
            throw new TransportAuthenticationException("No TP-Link account credentials available");
        }
        int lastError = LOGIN_ERROR;
        for (TPLinkCredentials candidate : candidates) {
            // The device ties a failed login to the handshake, so every candidate gets a new one
            Handshake handshake = handshake();
            Session pending = new Session(handshake.key(), handshake.iv(), handshake.cookie(), "", 0);
            JsonObject reply = passthrough(pending, loginRequest(candidate), null);
            int errorCode = errorCode(reply);
            if (errorCode == 0) {
                JsonObject result = parseObject(decryptResult(pending, reply));
                int innerError = errorCode(result);
                if (innerError == 0 && result.get("result") instanceof JsonObject inner
                        && inner.get("token") instanceof JsonElement token && token.isJsonPrimitive()) {
                    long renewAt = System.currentTimeMillis() + handshake.timeoutMs()
                            - Math.min(RENEW_MARGIN_MS, handshake.timeoutMs() / 2);
                    Session established = new Session(handshake.key(), handshake.iv(), handshake.cookie(),
                            token.getAsString(), renewAt);
                    session = established;
                    logger.trace("AES session established with {}", host);
                    return established;
                }
                errorCode = innerError;
            }
            if (!AUTHENTICATION_ERRORS.contains(errorCode)) {
                throw new IOException("AES login failed with device error " + errorCode);
            }
            lastError = errorCode;
        }
        throw new TransportAuthenticationException(
                "The device rejected the TP-Link account credentials (" + lastError + ")");
    }

    String loginRequest(TPLinkCredentials candidate) throws IOException {
        JsonObject params = new JsonObject();
        params.addProperty("username", base64(sha1Hex(candidate.username())));
        if (loginVersion >= 2) {
            params.addProperty("password2", base64(sha1Hex(candidate.password())));
        } else {
            params.addProperty("password", base64(candidate.password()));
        }
        JsonObject request = new JsonObject();
        request.addProperty("method", "login_device");
        request.add("params", params);
        request.addProperty("request_time_milis", System.currentTimeMillis());
        return request.toString();
    }

    private Handshake handshake() throws IOException {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(RSA_KEY_SIZE);
            KeyPair keyPair = generator.generateKeyPair();
            String publicKey = "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                            .encodeToString(keyPair.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n";
            JsonObject params = new JsonObject();
            params.addProperty("key", publicKey);
            JsonObject request = new JsonObject();
            request.addProperty("method", "handshake");
            request.add("params", params);
            request.addProperty("request_time_milis", System.currentTimeMillis());

            ContentResponse response = post(url(null), request.toString(), "");
            JsonObject reply = parse(response);
            int errorCode = errorCode(reply);
            if (errorCode != 0 || !(reply.get("result") instanceof JsonObject result)
                    || !(result.get("key") instanceof JsonElement key) || !key.isJsonPrimitive()) {
                throw new IOException("Unexpected AES handshake response, device error " + errorCode);
            }
            Cipher rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            rsa.init(Cipher.DECRYPT_MODE, keyPair.getPrivate());
            byte[] keyAndIv = rsa.doFinal(Base64.getMimeDecoder().decode(key.getAsString()));
            if (keyAndIv.length < 32) {
                throw new IOException("Unexpected AES handshake key length " + keyAndIv.length);
            }
            String cookie = "";
            long timeoutSeconds = DEFAULT_SESSION_TIMEOUT_S;
            for (String setCookie : response.getHeaders().getValuesList(HttpHeader.SET_COOKIE)) {
                for (String part : setCookie.split(";")) {
                    String[] pair = part.trim().split("=", 2);
                    if (pair.length == 2 && (SESSION_COOKIE.equals(pair[0]) || "SESSIONID".equals(pair[0]))) {
                        cookie = pair[0] + "=" + pair[1];
                    } else if (pair.length == 2 && SESSION_TIMEOUT.equalsIgnoreCase(pair[0])) {
                        try {
                            timeoutSeconds = Long.parseLong(pair[1]);
                        } catch (NumberFormatException e) {
                            logger.debug("Ignoring invalid AES session timeout '{}'", pair[1]);
                        }
                    }
                }
            }
            return new Handshake(new SecretKeySpec(Arrays.copyOfRange(keyAndIv, 0, 16), "AES"),
                    new IvParameterSpec(Arrays.copyOfRange(keyAndIv, 16, 32)), cookie, timeoutSeconds * 1000);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IOException("AES handshake failed", e);
        }
    }

    private JsonObject passthrough(Session target, String payload, @Nullable String query) throws IOException {
        JsonObject params = new JsonObject();
        params.addProperty("request", Base64.getEncoder()
                .encodeToString(crypt(target, Cipher.ENCRYPT_MODE, payload.getBytes(StandardCharsets.UTF_8))));
        JsonObject request = new JsonObject();
        request.addProperty("method", "securePassthrough");
        request.add("params", params);
        ContentResponse response = post(url(query), request.toString(), target.cookie());
        if (response.getStatus() == 403) {
            // Some firmware answers an expired session with HTTP 403 instead of an error code
            JsonObject expired = new JsonObject();
            expired.addProperty("error_code", 9999);
            return expired;
        }
        return parse(response);
    }

    private String decryptResult(Session target, JsonObject reply) throws IOException {
        if (!(reply.get("result") instanceof JsonObject result) || !(result.get("response") instanceof JsonElement data)
                || !data.isJsonPrimitive()) {
            throw new IOException("AES response has no encrypted result");
        }
        try {
            return new String(crypt(target, Cipher.DECRYPT_MODE, Base64.getMimeDecoder().decode(data.getAsString())),
                    StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new IOException("AES response isn't base64 encoded", e);
        }
    }

    private static byte[] crypt(Session target, int mode, byte[] data) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(mode, target.key(), target.iv());
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IOException("AES " + (mode == Cipher.ENCRYPT_MODE ? "encryption" : "decryption") + " failed", e);
        }
    }

    private static JsonObject parse(ContentResponse response) throws IOException {
        if (response.getStatus() != 200) {
            throw new IOException("AES request failed with HTTP status " + response.getStatus());
        }
        return parseObject(response.getContentAsString());
    }

    private static JsonObject parseObject(String text) throws IOException {
        try {
            JsonElement json = JsonParser.parseString(text);
            if (json.isJsonObject()) {
                return json.getAsJsonObject();
            }
        } catch (JsonParseException e) {
            throw new IOException("AES response isn't JSON", e);
        }
        throw new IOException("AES response isn't a JSON object");
    }

    /**
     * @return the error code, or {@link Integer#MIN_VALUE} if the reply has none, as every reply carries one
     */
    private static int errorCode(JsonObject reply) {
        JsonElement code = reply.get("error_code");
        try {
            return code != null && code.isJsonPrimitive() ? code.getAsInt() : Integer.MIN_VALUE;
        } catch (NumberFormatException e) {
            return Integer.MIN_VALUE;
        }
    }

    private static String sha1Hex(String value) throws IOException {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private static String base64(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private Request url(@Nullable String query) throws IOException {
        String deviceHost = host;
        if (deviceHost == null || deviceHost.isBlank()) {
            throw new IOException("No device address configured");
        }
        return httpClient.newRequest("http://" + deviceHost + "/app" + (query == null ? "" : "?" + query));
    }

    private ContentResponse post(Request request, String body, String cookie) throws IOException {
        if (closed) {
            throw new ConnectionClosedException();
        }
        request.headers(headers -> {
            headers.put(HttpHeader.ACCEPT, CONTENT_TYPE_JSON);
            headers.put("requestByApp", "true");
            if (!cookie.isEmpty()) {
                headers.put(HttpHeader.COOKIE, cookie);
            }
        });
        try {
            ContentResponse response = request.method(HttpMethod.POST)
                    .body(new StringRequestContent(CONTENT_TYPE_JSON, body, StandardCharsets.UTF_8))
                    .timeout(TIMEOUT_MS, TimeUnit.MILLISECONDS).send();
            forgetStoredSessionCookies(request.getURI());
            return response;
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

    /**
     * The HTTP client also stores the session cookie and would send it along with the one this transport sets.
     */
    private void forgetStoredSessionCookies(URI uri) {
        HttpCookieStore store = httpClient.getHttpCookieStore();
        for (HttpCookie stored : store.match(uri)) {
            String name = stored.getName();
            if (SESSION_COOKIE.equals(name) || "SESSIONID".equals(name) || SESSION_TIMEOUT.equalsIgnoreCase(name)) {
                store.remove(uri, stored);
            }
        }
    }
}
