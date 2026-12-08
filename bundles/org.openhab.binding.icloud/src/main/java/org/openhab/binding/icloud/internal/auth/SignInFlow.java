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
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

import javax.crypto.Cipher;

import org.bouncycastle.crypto.CryptoException;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.HashcashStamp;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.ICloudSession;
import org.openhab.binding.icloud.internal.IdmsaHeaders;
import org.openhab.binding.icloud.internal.SessionResponse;
import org.openhab.binding.icloud.internal.SrpAuthentication;
import org.openhab.binding.icloud.internal.auth.MfaOptions.Phone;
import org.openhab.binding.icloud.internal.auth.bridge.ApnsConnector;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.binding.icloud.internal.utilities.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * The sign-in state machine: restore the session, sign in with the trust token, SRP, account login, and the start and
 * completion of a 2-FA. All methods except {@link #close()}, {@link #closeChallenge()} and {@link #openChallenge()}
 * are called under the lock of the handler. Protocol knowledge comes from pyicloud (MIT) and our own analysis.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public class SignInFlow {

    /** Authentication endpoint of Apple. */
    public static final String AUTH_ENDPOINT = "https://idmsa.apple.com/appleauth/auth";
    public static final String SETUP_ENDPOINT = "https://setup.icloud.com/setup/ws/1";

    private static final String IDMSA_HOST = "idmsa.apple.com";
    /** A 409 with one of these headers asks for an additional password proof (escrow) instead of a 2-FA. */
    private static final List<String> ESCROW_HEADERS = List.of("X-Apple-EDP", "X-Apple-PDP");
    private static final Set<Integer> ACCOUNT_LOCKED_CODES = Set.of(-20209, -23101, -20755);
    private static final List<Pair<String, String>> ACCEPT_HTML = List.of(Pair.of("Accept", "text/html"));

    private final Logger logger = LoggerFactory.getLogger(SignInFlow.class);

    private final ICloudSession session;
    private final String appleId;
    private final String password;
    private final TwoFactorMethod method;
    private final ApnsConnector connector;
    private final Duration pushWait;
    private final Duration connectWait;

    /** Whether the Java crypto policy allows the AES-256 key that the push needs; replaced in tests. */
    BooleanSupplier aes256Allowed = SignInFlow::isAes256Allowed;

    private volatile @Nullable TwoFactorChallenge challenge;
    private volatile @Nullable Map<String, Object> accountData;
    private @Nullable MfaOptions options;
    /** Set by {@link #close()}; a challenge that finishes starting afterwards is closed at once. */
    private volatile boolean closed;

    /**
     * @param session the session that sends all requests
     * @param appleId Apple ID
     * @param password password
     * @param method how the code is delivered
     * @param connector opens the push service connection of the bridge
     * @param pushWait how long a code submission waits for each push of the bridge
     * @param connectWait how long to wait for the answer to the connect message
     */
    public SignInFlow(ICloudSession session, String appleId, String password, TwoFactorMethod method,
            ApnsConnector connector, Duration pushWait, Duration connectWait) {
        this.session = session;
        this.appleId = appleId;
        this.password = password;
        this.method = method;
        this.connector = connector;
        this.pushWait = pushWait;
        this.connectWait = connectWait;
    }

    /**
     * @return the account data of the last successful login, with the web service URLs
     */
    public @Nullable Map<String, Object> accountData() {
        return accountData;
    }

    /**
     * @return the open challenge, if any. Does not block.
     */
    public @Nullable TwoFactorChallenge openChallenge() {
        return challenge;
    }

    /**
     * Ends the open challenge. Does not block.
     */
    public void closeChallenge() {
        TwoFactorChallenge local = challenge;
        challenge = null;
        if (local != null) {
            local.close();
        }
    }

    /**
     * Ends the flow. Does not block.
     */
    public void close() {
        closed = true;
        closeChallenge();
    }

    /**
     * Restores the session, or signs in. A session of a previous run needs only {@code /validate}.
     *
     * @return {@link AuthResult.Authenticated} or {@link AuthResult.CodeRequired}
     * @throws IOException if an I/O error occurred. Nothing is reset, the next call repeats the attempt.
     * @throws InterruptedException if the thread was interrupted
     * @throws ICloudApiResponseException for HTTP 5xx, nothing is reset
     * @throws SignInException for a classified outcome that needs a user action
     */
    public AuthResult authenticate()
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        closeChallenge();
        options = null;
        List<String> trustTokens = new ArrayList<>();
        if (session.hasToken()) {
            String url = SETUP_ENDPOINT + "/validate";
            SessionResponse response = session.exchange("POST", url, null, null);
            if (response.statusCode() == 200) {
                setAccountData(parseData(response.body(), url));
                logger.debug("Stored session is valid.");
                return new AuthResult.Authenticated();
            }
            if (response.statusCode() >= 500) {
                throw response.toException(url);
            }
            logger.debug("Stored session was not accepted (HTTP {}), signing in.", response.statusCode());
            if (response.statusCode() == 421) {
                trustTokens.addAll(trustTokensOf(response.body()));
            }
        }
        return signIn(trustTokens);
    }

    /**
     * Signs in again with the stored trust token, without {@code /validate}. Used when a web service refused the
     * session although {@code /validate} accepts it.
     *
     * @return {@link AuthResult.Authenticated} or {@link AuthResult.CodeRequired}
     * @throws IOException if an I/O error occurred
     * @throws InterruptedException if the thread was interrupted
     * @throws ICloudApiResponseException for HTTP 5xx
     * @throws SignInException for a classified outcome that needs a user action
     */
    public AuthResult signInAgain()
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        closeChallenge();
        options = null;
        return signIn(List.of());
    }

    private AuthResult signIn(List<String> bodyTokens)
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        Set<String> tokens = new LinkedHashSet<>();
        String stored = session.getTrustToken();
        if (stored != null && !stored.isEmpty()) {
            tokens.add(stored);
        }
        tokens.addAll(bodyTokens);
        session.resetTransient();
        preflight();
        SessionResponse complete = signInRequest(new ArrayList<>(tokens));
        switch (complete.statusCode()) {
            case 200:
                Map<String, Object> data = accountLogin();
                if (isTrusted(data) && !requires2fa(data)) {
                    return new AuthResult.Authenticated();
                }
                // The trust token is not accepted. The idmsa session goes on with a 2-FA.
                session.discardTrust();
                return startTwoFactor(null);
            case 409:
                if (complete.header("X-Apple-ODP") != null) {
                    // Password on demand: Apple asks the user for the password on an interactive page.
                    throw new SignInException(SignInFailure.UNSUPPORTED_FLOW, "ODP");
                }
                for (String header : ESCROW_HEADERS) {
                    if (complete.header(header) != null) {
                        logger.debug("Apple asks for an additional password proof ({}).", header.substring(8));
                        return escrow();
                    }
                }
                return startTwoFactor(complete.header("Location"));
            default:
                throw classify(complete.statusCode(), complete.serviceErrorCodes(),
                        complete.toException(AUTH_ENDPOINT + "/signin/complete"));
        }
    }

    private SessionResponse signInRequest(List<String> tokens)
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        try {
            return new SrpAuthentication(appleId, password).auth(AUTH_ENDPOINT, session, tokens);
        } catch (ICloudApiResponseException e) {
            throw classify(e.getStatusCode(), e.getServiceErrorCodes(), e);
        } catch (HashcashStamp.UnsupportedChallengeException e) {
            throw new SignInException(SignInFailure.UNSUPPORTED_CHALLENGE, null);
        } catch (CryptoException e) {
            // Apple sent a value that is not valid for SRP.
            throw new ICloudApiResponseException(AUTH_ENDPOINT + "/signin/init", 520, "");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cryptographic algorithm not available", e);
        }
    }

    /**
     * Sends the additional password proof, then trusts the session if Apple allows it and logs in. As after a
     * trusted sign-in, a session that Apple still does not trust goes on with a 2-FA.
     */
    private AuthResult escrow() throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        String url = AUTH_ENDPOINT + "/escrow/complete";
        SessionResponse response;
        try {
            response = new SrpAuthentication(appleId, password).escrow(AUTH_ENDPOINT, session);
        } catch (ICloudApiResponseException e) {
            throw classify(e.getStatusCode(), e.getServiceErrorCodes(), e);
        } catch (CryptoException e) {
            // Apple sent a value that is not valid for SRP.
            throw new ICloudApiResponseException(AUTH_ENDPOINT + "/escrow/init", 520, "");
        }
        if (response.statusCode() >= 300) {
            throw classify(response.statusCode(), response.serviceErrorCodes(), response.toException(url));
        }
        if (session.isTrustEligible()) {
            String trustUrl = AUTH_ENDPOINT + "/2sv/trust";
            SessionResponse trust = session.exchange("GET", trustUrl, null, null);
            if (trust.statusCode() >= 500) {
                throw trust.toException(trustUrl);
            }
            if (trust.statusCode() >= 300) {
                throw new SignInException(SignInFailure.REJECTED, String.valueOf(trust.statusCode()));
            }
        }
        Map<String, Object> data = accountLogin();
        if (isTrusted(data) && !requires2fa(data)) {
            return new AuthResult.Authenticated();
        }
        session.discardTrust();
        return startTwoFactor(null);
    }

    /**
     * Maps a failed sign-in answer. 5xx is rethrown, nothing else is retried automatically. Logs the step, the status
     * and the numeric service error codes, never the message texts of the answer.
     */
    private SignInException classify(int status, List<Integer> codes, ICloudApiResponseException original)
            throws ICloudApiResponseException {
        logger.debug("{} Service errors: {}.", original.getMessage(), codes);
        if (status >= 500) {
            throw original;
        }
        return switch (status) {
            case 401 -> new SignInException(SignInFailure.INVALID_CREDENTIALS, null);
            case 403 -> codes.stream().anyMatch(ACCOUNT_LOCKED_CODES::contains)
                    ? new SignInException(SignInFailure.ACCOUNT_LOCKED, null)
                    : new SignInException(SignInFailure.REJECTED, "403");
            case 412 -> new SignInException(SignInFailure.REPAIR_REQUIRED, null);
            default -> new SignInException(SignInFailure.REJECTED, String.valueOf(status));
        };
    }

    private void preflight() throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        String clientId = session.getClientId();
        String url = AUTH_ENDPOINT + "/authorize/signin?frame_id=" + clientId + "&language=en_US&skVersion=7&iframeId="
                + clientId + "&client_id=" + IdmsaHeaders.WIDGET_KEY + "&redirect_uri=" + IdmsaHeaders.HOME_ENDPOINT
                + "&response_type=code&response_mode=web_message&state=" + clientId + "&authVersion=latest";
        SessionResponse response = session.exchange("GET", url, null, ACCEPT_HTML);
        if (response.statusCode() >= 300) {
            throw classify(response.statusCode(), response.serviceErrorCodes(), response.toException(url));
        }
        Optional<JsonObject> bootArgs = MfaOptionsParser.bootArgs(response.body());
        if (bootArgs.isPresent()) {
            JsonObject oauth = findObject(bootArgs.get(), "appleOAuth");
            JsonObject requestor = oauth == null ? null : oauth.getAsJsonObject("requestor");
            if (requestor != null && requestor.has("id") && requestor.get("id").isJsonPrimitive()) {
                session.setAppId(requestor.get("id").getAsString());
            }
            JsonElement challenge = find(bootArgs.get(), "hcChallenge");
            JsonElement bits = find(bootArgs.get(), "hcBits");
            if (challenge != null && bits != null && challenge.isJsonPrimitive() && bits.isJsonPrimitive()) {
                try {
                    session.setHashcash(new ICloudSession.Hashcash(bits.getAsInt(), challenge.getAsString()));
                } catch (NumberFormatException e) {
                    logger.debug("Ignoring hashcash challenge with unreadable bits.");
                }
            }
        }
    }

    private static @Nullable JsonElement find(JsonElement element, String name) {
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            if (object.has(name)) {
                return object.get(name);
            }
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                JsonElement found = find(entry.getValue(), name);
                if (found != null) {
                    return found;
                }
            }
        } else if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                JsonElement found = find(child, name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static @Nullable JsonObject findObject(JsonElement element, String name) {
        JsonElement found = find(element, name);
        return found != null && found.isJsonObject() ? found.getAsJsonObject() : null;
    }

    // ---- account login ----

    private Map<String, Object> accountLogin()
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        Map<String, Object> body = new LinkedHashMap<>();
        String country = session.getAccountCountry();
        if (country != null) {
            body.put("accountCountryCode", country);
        }
        String sessionToken = session.getSessionToken();
        if (sessionToken != null) {
            body.put("dsWebAuthToken", sessionToken);
        }
        body.put("extended_login", true);
        String trustToken = session.getTrustToken();
        if (trustToken != null && !trustToken.isEmpty()) {
            body.put("trustToken", trustToken);
        }
        String url = SETUP_ENDPOINT + "/accountLogin";
        SessionResponse response = session.exchange("POST", url, JsonUtils.toJson(body), null);
        if (response.statusCode() >= 500) {
            throw response.toException(url);
        }
        if (response.statusCode() != 200) {
            throw new SignInException(SignInFailure.REJECTED, String.valueOf(response.statusCode()));
        }
        Map<String, Object> data = parseData(response.body(), url);
        if (isTrue(data.get("termsUpdateNeeded")) || isTrue(data.get("isRepairNeeded"))) {
            throw new SignInException(SignInFailure.REPAIR_REQUIRED, null);
        }
        setAccountData(data);
        return data;
    }

    private Map<String, Object> parseData(String body, String url) throws ICloudApiResponseException {
        try {
            Map<String, Object> data = JsonUtils.toMap(body);
            if (data != null) {
                return data;
            }
        } catch (JsonSyntaxException e) {
            // reported below
        }
        throw new ICloudApiResponseException(url, 520, "");
    }

    private void setAccountData(Map<String, Object> data) {
        accountData = data;
        if (data.get("dsInfo") instanceof Map<?, ?> dsInfo && dsInfo.get("dsid") != null) {
            session.setDsid(String.valueOf(dsInfo.get("dsid")));
        }
    }

    private static boolean isTrue(@Nullable Object value) {
        return Boolean.TRUE.equals(value);
    }

    private static boolean isTrusted(Map<String, Object> data) {
        return isTrue(data.get("hsaTrustedBrowser"));
    }

    private static boolean requires2fa(Map<String, Object> data) {
        if (data.get("dsInfo") instanceof Map<?, ?> dsInfo && dsInfo.get("hsaVersion") instanceof Number version
                && version.doubleValue() == 2.0) {
            return data.containsKey("hsaChallengeRequired")
                    && (isTrue(data.get("hsaChallengeRequired")) || !isTrusted(data));
        }
        return false;
    }

    private static List<String> trustTokensOf(String body) {
        List<String> tokens = new ArrayList<>();
        try {
            JsonElement root = JsonParser.parseString(body);
            JsonElement array = root.isJsonObject() ? root.getAsJsonObject().get("trustTokens") : null;
            if (array != null && array.isJsonArray()) {
                for (JsonElement token : (JsonArray) array) {
                    if (token.isJsonPrimitive()) {
                        tokens.add(token.getAsString());
                    }
                }
            }
        } catch (JsonParseException e) {
            // no tokens
        }
        return tokens;
    }

    // ---- 2-FA ----

    private AuthResult startTwoFactor(@Nullable String location)
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        MfaOptions read = readOptions(location);
        if (read.lockedFlag()) {
            throw new SignInException(SignInFailure.CODE_LOCKED, null, LockReason.CODE_ENTRY_LOCKED, false);
        }
        options = read;
        return startChallenge(read);
    }

    private MfaOptions readOptions(@Nullable String location)
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        String url = optionsUrl(location);
        SessionResponse page = session.exchange("GET", url, null, ACCEPT_HTML);
        if (page.statusCode() >= 500) {
            throw page.toException(url);
        }
        Optional<MfaOptions> options = page.statusCode() < 300 ? MfaOptionsParser.fromHtml(page.body())
                : Optional.empty();
        if (options.isPresent()) {
            return options.get();
        }
        logger.debug("2-FA options are not in the page, asking for JSON.");
        SessionResponse json = session.exchange("GET", AUTH_ENDPOINT, null, null);
        if (json.statusCode() >= 500) {
            throw json.toException(AUTH_ENDPOINT);
        }
        // Apple answers 409 here as part of the 2-FA flow, the body holds the options.
        if (json.isSuccess() || json.statusCode() == 409) {
            options = MfaOptionsParser.fromJson(json.body());
        }
        return options.orElseThrow(() -> new SignInException(SignInFailure.OPTIONS_UNREADABLE, null));
    }

    /** The {@code Location} header is only followed if it points to https on idmsa. */
    private static String optionsUrl(@Nullable String location) {
        if (location != null) {
            try {
                URI uri = URI.create(location);
                if ("https".equalsIgnoreCase(uri.getScheme()) && IDMSA_HOST.equalsIgnoreCase(uri.getHost())) {
                    return location;
                }
            } catch (IllegalArgumentException e) {
                // use the default
            }
        }
        return AUTH_ENDPOINT;
    }

    /**
     * Starts a new challenge with the options of the current sign-in, without signing in again.
     *
     * @return {@link AuthResult.CodeRequired}
     * @throws InterruptedException if the thread was interrupted
     * @throws SignInException if no route delivers a code
     */
    public AuthResult startNewChallenge() throws InterruptedException, SignInException {
        closeChallenge();
        MfaOptions local = options;
        if (local == null) {
            throw new SignInException(SignInFailure.NO_DELIVERY, null);
        }
        return startChallenge(local);
    }

    private AuthResult startChallenge(MfaOptions o) throws InterruptedException, SignInException {
        Exception last = null;
        TwoFactorChallenge started = null;
        boolean pushSkipped = false;
        if (method == TwoFactorMethod.SMS) {
            Phone phone = o.smsPhone().orElseThrow(() -> new SignInException(SignInFailure.NO_DELIVERY, null));
            try {
                started = sms(o, phone);
            } catch (IOException | ICloudApiResponseException e) {
                throw startFailure(e);
            }
        } else if (o.bridgeEligible()) {
            if (aes256Allowed.getAsBoolean()) {
                try {
                    started = bridge(o);
                } catch (IOException | ICloudApiResponseException e) {
                    last = e;
                }
            } else {
                logger.debug("The Java crypto policy does not allow AES-256, which the push needs. Skipping the push.");
                pushSkipped = true;
            }
            if (started == null) {
                Optional<Phone> phone = o.smsPhone();
                if (phone.isPresent()) {
                    try {
                        started = sms(o, phone.get());
                    } catch (IOException | ICloudApiResponseException e) {
                        last = e;
                    }
                }
            }
            if (started == null) {
                try {
                    started = TrustedDeviceChallenge.start(session);
                } catch (IOException | ICloudApiResponseException e) {
                    last = e;
                }
            }
        } else if (o.hasTrustedDevices()) {
            try {
                started = TrustedDeviceChallenge.start(session);
            } catch (IOException | ICloudApiResponseException e) {
                throw startFailure(e);
            }
        } else {
            Phone phone = o.phones().size() == 1 && !o.smsConsentCase() ? o.phones().get(0)
                    : o.smsPhone().orElseThrow(() -> new SignInException(SignInFailure.NO_DELIVERY, null));
            try {
                started = sms(o, phone);
            } catch (IOException | ICloudApiResponseException e) {
                throw startFailure(e);
            }
        }
        if (started == null) {
            throw last == null ? new SignInException(SignInFailure.NO_DELIVERY, null) : startFailure(last);
        }
        challenge = started;
        if (closed) {
            // close() ran while the challenge was starting and did not see it
            closeChallenge();
        }
        PendingInfo pending = started.pendingInfo();
        return new AuthResult.CodeRequired(
                pushSkipped ? new PendingInfo(pending.delivery(), pending.maskedNumber(), true) : pending);
    }

    private static boolean isAes256Allowed() {
        try {
            return Cipher.getMaxAllowedKeyLength("AES") >= 256;
        } catch (NoSuchAlgorithmException e) {
            return false;
        }
    }

    private @Nullable TwoFactorChallenge bridge(MfaOptions o)
            throws InterruptedException, IOException, SignInException, ICloudApiResponseException {
        try {
            return BridgeChallenge.start(session, o, connector, pushWait, connectWait);
        } catch (ICloudApiResponseException e) {
            if (e.getStatusCode() == 423) {
                throw new SignInException(SignInFailure.CODE_LOCKED, null, CodeValidation.lockReason(e.getBody()),
                        false);
            }
            throw e;
        }
    }

    private TwoFactorChallenge sms(MfaOptions o, Phone phone)
            throws InterruptedException, IOException, ICloudApiResponseException, SignInException {
        boolean alreadySent = o.singlePhoneWithoutDevice() && !o.smsConsentCase();
        return SmsChallenge.start(session, phone, alreadySent);
    }

    /** The failure to report when the only route failed to start. */
    private static SignInException startFailure(Exception e) {
        boolean temporary = e instanceof IOException
                || (e instanceof ICloudApiResponseException api && api.getStatusCode() >= 500);
        return temporary ? new SignInException(SignInFailure.CHALLENGE_NOT_STARTED, null, null, true)
                : new SignInException(SignInFailure.NO_DELIVERY, null);
    }

    /**
     * Validates a code, then trusts the session and signs in.
     *
     * @param challenge the challenge the user saw
     * @param code the code
     * @return the outcome, never an exception except for interruption
     * @throws InterruptedException if the thread was interrupted
     */
    public CodeResult submitCode(TwoFactorChallenge challenge, String code) throws InterruptedException {
        if (!challenge.equals(this.challenge)) {
            return new CodeResult.Stale();
        }
        try {
            CodeResult result = challenge.submit(code);
            if (!(result instanceof CodeResult.Accepted)) {
                return result;
            }
            return finishLogin(challenge);
        } finally {
            closeChallenge();
        }
    }

    private CodeResult finishLogin(TwoFactorChallenge challenge) throws InterruptedException {
        try {
            if (session.isTrustEligible()) {
                String url = AUTH_ENDPOINT + "/2sv/trust";
                SessionResponse trust = session.exchange("GET", url, null, null);
                if (trust.statusCode() >= 500) {
                    return new CodeResult.Temporary();
                }
                if (trust.statusCode() >= 300) {
                    return new CodeResult.ApiError(trust.statusCode());
                }
            }
            try {
                challenge.afterTrust();
            } catch (IOException | ICloudApiResponseException e) {
                // Not known whether Apple needs this step, so it does not fail the login.
                logger.debug("Final bridge step failed: {}", e.getClass().getSimpleName());
            }
            return isTrusted(accountLogin()) ? new CodeResult.Accepted() : new CodeResult.Untrusted();
        } catch (IOException e) {
            return new CodeResult.Temporary();
        } catch (ICloudApiResponseException e) {
            return e.getStatusCode() >= 500 ? new CodeResult.Temporary() : new CodeResult.ApiError(e.getStatusCode());
        } catch (SignInException e) {
            if (e.getFailure() == SignInFailure.REPAIR_REQUIRED) {
                return new CodeResult.RepairRequired();
            }
            String detail = e.getDetail();
            return new CodeResult.ApiError(
                    e.getFailure() == SignInFailure.REJECTED && detail != null ? Integer.parseInt(detail) : 0);
        }
    }
}
