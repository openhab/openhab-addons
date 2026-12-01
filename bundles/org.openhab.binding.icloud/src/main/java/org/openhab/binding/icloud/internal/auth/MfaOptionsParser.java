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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.auth.MfaOptions.Phone;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Reads the 2-FA options from the {@code boot_args} of Apple's sign-in page, or from the JSON answer the binding used
 * before. Pure functions, no state.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class MfaOptionsParser {

    private static final Pattern BOOT_ARGS = Pattern
            .compile("<script[^>]*\\bclass\\s*=\\s*[\"']boot_args[\"'][^>]*>(.*?)</script>", Pattern.DOTALL);

    private MfaOptionsParser() {
    }

    /**
     * @param html a page
     * @return the parsed {@code boot_args} script, empty if the page has none or it is not a JSON object
     */
    static Optional<JsonObject> bootArgs(String html) {
        Matcher matcher = BOOT_ARGS.matcher(html);
        if (!matcher.find()) {
            return Optional.empty();
        }
        try {
            return Optional.of(JsonParser.parseString(matcher.group(1).trim()).getAsJsonObject());
        } catch (JsonParseException | IllegalStateException e) {
            return Optional.empty();
        }
    }

    /**
     * Reads the options from the HTML page of {@code GET /appleauth/auth}.
     *
     * @param html the page
     * @return the options, empty if the page has no readable {@code boot_args}
     */
    public static Optional<MfaOptions> fromHtml(String html) {
        Matcher matcher = BOOT_ARGS.matcher(html);
        if (!matcher.find()) {
            return Optional.empty();
        }
        try {
            JsonObject root = JsonParser.parseString(matcher.group(1).trim()).getAsJsonObject();
            JsonObject direct = object(root, "direct");
            if (direct == null) {
                JsonObject wrapped = object(root, "boot_args");
                direct = wrapped == null ? null : object(wrapped, "direct");
            }
            if (direct == null) {
                return Optional.empty();
            }
            JsonObject bridge = object(direct, "bridge");
            JsonObject twoSV = merged(object(direct, "twoSV"));
            JsonObject verification = object(twoSV, "phoneNumberVerification");
            return Optional.of(build(string(direct, "authInitialRoute"),
                    bridge == null ? null : string(bridge, "proverWorkerScriptTag"),
                    bridge == null ? null : string(bridge, "bridgeScriptTag"), string(twoSV, "apnsEnvironment"),
                    string(twoSV, "apnsTopic"), bool(direct, "hasTrustedDevices"), verification,
                    bool(twoSV, "securityCodeLocked"), strings(twoSV, "authFactors")));
        } catch (JsonParseException | IllegalStateException e) {
            return Optional.empty();
        }
    }

    /**
     * Reads the options from the JSON answer of {@code GET /appleauth/auth} with {@code Accept: application/json}.
     * That answer has the phone numbers at the top level and no bridge data.
     *
     * @param json the answer
     * @return the options, empty if the answer is not a JSON object
     */
    public static Optional<MfaOptions> fromJson(String json) {
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject verification = object(root, "phoneNumberVerification");
            // Apple sent the code to the trusted devices of the account unless it says there are none.
            boolean hasDevices = verification == null || !bool(verification, "noTrustedDevices");
            return Optional.of(build(null, null, null, null, null, hasDevices, verification,
                    bool(root, "securityCodeLocked"), List.of()));
        } catch (JsonParseException | IllegalStateException e) {
            return Optional.empty();
        }
    }

    private static MfaOptions build(@Nullable String route, @Nullable String proverTag, @Nullable String bridgeTag,
            @Nullable String environment, @Nullable String topic, boolean hasTrustedDevices,
            @Nullable JsonObject verification, boolean securityCodeLocked, List<String> authFactors) {
        List<Phone> phones = new ArrayList<>();
        boolean enableNonFTEU = false;
        int length = 0;
        boolean sent = false;
        boolean validated = false;
        boolean locked = securityCodeLocked;
        if (verification != null) {
            // The preferred number comes first, the list repeats it.
            addPhone(phones, object(verification, "trustedPhoneNumber"));
            JsonElement list = verification.get("trustedPhoneNumbers");
            if (list != null && list.isJsonArray()) {
                JsonArray numbers = list.getAsJsonArray();
                numbers.forEach(n -> addPhone(phones, n.isJsonObject() ? n.getAsJsonObject() : null));
            }
            enableNonFTEU = bool(verification, "enableNonFTEU");
            JsonObject code = object(verification, "securityCode");
            if (code != null) {
                length = integer(code, "length");
                sent = bool(code, "tooManyCodesSent");
                validated = bool(code, "tooManyCodesValidated");
                locked = locked || bool(code, "securityCodeLocked");
            }
        }
        return new MfaOptions(route, proverTag, bridgeTag, environment, topic, hasTrustedDevices, List.copyOf(phones),
                enableNonFTEU, length, sent, validated, locked, authFactors);
    }

    private static void addPhone(List<Phone> phones, @Nullable JsonObject entry) {
        if (entry == null || !entry.has("id") || !entry.get("id").isJsonPrimitive()) {
            return;
        }
        int id = entry.get("id").getAsInt();
        if (phones.stream().anyMatch(p -> p.id() == id)) {
            return;
        }
        JsonElement nonFTEU = entry.get("nonFTEU");
        phones.add(new Phone(id, string(entry, "obfuscatedNumber"), string(entry, "pushMode"),
                nonFTEU != null && nonFTEU.isJsonPrimitive() ? nonFTEU.getAsBoolean() : null));
    }

    /** {@code twoSV} with the members of {@code twoSV.bridgeInitiateData} on top; the bridge copy wins. */
    private static JsonObject merged(@Nullable JsonObject twoSV) {
        JsonObject result = new JsonObject();
        if (twoSV != null) {
            twoSV.entrySet().forEach(e -> result.add(e.getKey(), e.getValue()));
            JsonObject bridgeData = object(twoSV, "bridgeInitiateData");
            if (bridgeData != null) {
                bridgeData.entrySet().forEach(e -> result.add(e.getKey(), e.getValue()));
            }
        }
        return result;
    }

    private static @Nullable JsonObject object(@Nullable JsonObject parent, String name) {
        JsonElement element = parent == null ? null : parent.get(name);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static @Nullable String string(JsonObject parent, String name) {
        JsonElement element = parent.get(name);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }

    private static boolean bool(JsonObject parent, String name) {
        JsonElement element = parent.get(name);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean()
                && element.getAsBoolean();
    }

    private static int integer(JsonObject parent, String name) {
        JsonElement element = parent.get(name);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()
                ? element.getAsInt()
                : 0;
    }

    private static List<String> strings(JsonObject parent, String name) {
        List<String> result = new ArrayList<>();
        JsonElement element = parent.get(name);
        if (element != null && element.isJsonArray()) {
            element.getAsJsonArray().forEach(e -> {
                if (e.isJsonPrimitive()) {
                    result.add(e.getAsString());
                }
            });
        }
        return List.copyOf(result);
    }
}
