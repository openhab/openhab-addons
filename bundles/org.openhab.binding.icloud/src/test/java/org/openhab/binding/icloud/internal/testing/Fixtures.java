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
package org.openhab.binding.icloud.internal.testing;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bouncycastle.crypto.agreement.srp.SRP6StandardGroups;
import org.bouncycastle.util.encoders.Base64;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * Synthetic answers of Apple's servers. The structure follows what Apple sends, all values are invented.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
public final class Fixtures {

    public static final String APPLE_ID = "Synthetic.User@example.com";
    public static final String PASSWORD = "synthetic-password";
    public static final String TRUST_TOKEN = "synthetic-trust-token";
    public static final String SESSION_TOKEN = "synthetic-session-token";
    public static final String MASKED = "(•••) ••••-42";

    private Fixtures() {
    }

    /** Builder for the 2-FA options page of {@code GET /appleauth/auth}. */
    public static final class Options {
        private boolean bridge;
        private boolean devices;
        private boolean enableNonFTEU;
        private boolean locked;
        private final List<Map<String, Object>> phones = new ArrayList<>();

        public Options bridge(boolean value) {
            bridge = value;
            return this;
        }

        public Options devices(boolean value) {
            devices = value;
            return this;
        }

        public Options enableNonFTEU(boolean value) {
            enableNonFTEU = value;
            return this;
        }

        public Options locked(boolean value) {
            locked = value;
            return this;
        }

        public Options phone(int id, String pushMode, boolean nonFTEU) {
            Map<String, Object> phone = new LinkedHashMap<>();
            phone.put("id", id);
            phone.put("numberWithDialCode", "+49 151 00000" + id);
            phone.put("obfuscatedNumber", MASKED);
            phone.put("nonFTEU", nonFTEU);
            phone.put("pushMode", pushMode);
            phones.add(phone);
            return this;
        }

        private Map<String, Object> verification() {
            Map<String, Object> verification = new LinkedHashMap<>();
            verification.put("trustedPhoneNumbers", phones);
            if (!phones.isEmpty()) {
                verification.put("trustedPhoneNumber", phones.get(0));
            }
            verification.put("securityCode", Map.of("length", 6, "tooManyCodesSent", false, "tooManyCodesValidated",
                    false, "securityCodeLocked", locked));
            verification.put("enableNonFTEU", enableNonFTEU);
            return verification;
        }

        /** The page as HTML, phones only under {@code bridgeInitiateData}. */
        public String html() {
            Map<String, Object> bridgeData = new LinkedHashMap<>();
            bridgeData.put("phoneNumberVerification", verification());
            bridgeData.put("apnsTopic", "com.apple.mobileme.synthetic");
            bridgeData.put("apnsEnvironment", "prod");
            Map<String, Object> direct = new LinkedHashMap<>();
            direct.put("hasTrustedDevices", devices);
            direct.put("twoSV", Map.of("bridgeInitiateData", bridgeData, "authFactors", List.of("sms")));
            if (bridge) {
                direct.put("bridge", Map.of("proverWorkerScriptTag", "<script src=\"p.js\"></script>",
                        "bridgeScriptTag", "<script src=\"b.js\"></script>"));
                direct.put("authInitialRoute", "auth/bridge/step");
            } else {
                direct.put("authInitialRoute", "auth/verify");
            }
            return page(Fixtures.json(Map.of("direct", direct)));
        }

        /** The answer of today's JSON request: phones at the top level. */
        public String json() {
            return Fixtures.json(Map.of("phoneNumberVerification", verification()));
        }
    }

    public static Options options() {
        return new Options();
    }

    public static String page(@Nullable String bootArgs) {
        return "<html><body><script type=\"application/json\" class=\"boot_args\">" + bootArgs
                + "</script></body></html>";
    }

    /** The page of {@code authorize/signin}, with the requestor ID and optionally a hashcash challenge. */
    public static String signInPage(@Nullable String hashcashChallenge, int hashcashBits) {
        Map<String, Object> direct = new LinkedHashMap<>();
        direct.put("appleOAuth", Map.of("requestor", Map.of("id", "synthetic-requestor-id")));
        if (hashcashChallenge != null) {
            direct.put("hashcash", Map.of("hcChallenge", hashcashChallenge, "hcBits", hashcashBits));
        }
        return page(Fixtures.json(Map.of("direct", direct)));
    }

    /** Account data as {@code accountLogin} and {@code validate} answer it. */
    public static String accountData(boolean trusted, boolean challengeRequired) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("dsInfo", Map.of("dsid", "1234567", "hsaVersion", 2));
        data.put("webservices", Map.of("findme", Map.of("url", "https://p12-fmipweb.icloud.com:443")));
        data.put("hsaTrustedBrowser", trusted);
        data.put("hsaChallengeRequired", challengeRequired);
        data.put("termsUpdateNeeded", false);
        data.put("isRepairNeeded", false);
        return json(data);
    }

    /** An answer of {@code signin/init} for {@link #PASSWORD}, with a valid server value. */
    public static String signInInit(@Nullable Integer iteration) {
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        BigInteger n = SRP6StandardGroups.rfc5054_2048.getN();
        BigInteger g = SRP6StandardGroups.rfc5054_2048.getG();
        BigInteger b = g.modPow(new BigInteger(256, random), n);
        byte[] padded = new byte[256];
        byte[] raw = b.toByteArray();
        int length = Math.min(raw.length, 256);
        System.arraycopy(raw, raw.length - length, padded, 256 - length, length);
        Map<String, Object> init = new LinkedHashMap<>();
        init.put("salt", Base64.toBase64String(salt));
        init.put("protocol", "s2k");
        init.put("b", Base64.toBase64String(padded));
        init.put("c", "synthetic-challenge");
        if (iteration != null) {
            init.put("iteration", iteration);
        }
        return json(init);
    }

    private static String json(Object value) {
        return String.valueOf(JsonUtils.toJson(value));
    }

    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
