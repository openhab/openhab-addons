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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.icloud.internal.SessionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Maps the answer to a code validation to a {@link CodeResult}, for the trusted-device and the SMS code.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
final class CodeValidation {

    private static final Logger LOGGER = LoggerFactory.getLogger(CodeValidation.class);

    private CodeValidation() {
    }

    /**
     * 200, 204, 250 and 409 validate the code (409 asks for a further step, not for another code), 400 is a wrong
     * code, 423 a lock, 412 with a {@code Location} header a repair (without it an API error), 5xx a temporary error.
     *
     * @param response answer to the validation request
     * @return {@link CodeResult.Accepted} if the code was validated
     */
    static CodeResult classify(SessionResponse response) {
        int status = response.statusCode();
        if (status == 409 && (response.header("X-Apple-EDP") != null || response.header("X-Apple-PDP") != null)) {
            // The binding does not send the additional password proof after a code. Logged so that it shows up if an
            // account needs it here.
            LOGGER.debug("Apple answered the code with a request for an additional password proof, which is not sent.");
        }
        if (status == 200 || status == 204 || status == 250 || status == 409) {
            return new CodeResult.Accepted();
        }
        if (status == 400) {
            return new CodeResult.WrongCode();
        }
        if (status == 423) {
            return new CodeResult.Locked(lockReason(response.body()));
        }
        if (status == 412 && response.header("Location") != null) {
            return new CodeResult.RepairRequired();
        }
        if (status >= 500) {
            return new CodeResult.Temporary();
        }
        return new CodeResult.ApiError(status);
    }

    /**
     * Reads the lock reason from the structured keys, at the top level or under {@code securityCode}. An answer
     * without a known key means that code entry is locked.
     *
     * @param body body of a 423 answer
     * @return the reason
     */
    static LockReason lockReason(String body) {
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonElement nested = root.get("securityCode");
            JsonObject[] candidates = nested != null && nested.isJsonObject()
                    ? new JsonObject[] { root, nested.getAsJsonObject() }
                    : new JsonObject[] { root };
            for (JsonObject candidate : candidates) {
                if (flag(candidate, "tooManyCodesSent") || tooManySecurityCodes(candidate)) {
                    return LockReason.TOO_MANY_CODES_SENT;
                }
            }
            for (JsonObject candidate : candidates) {
                if (flag(candidate, "tooManyCodesValidated")) {
                    return LockReason.TOO_MANY_CODES_VALIDATED;
                }
            }
        } catch (JsonParseException | IllegalStateException e) {
            // not JSON: unknown reason
        }
        return LockReason.CODE_ENTRY_LOCKED;
    }

    private static boolean flag(JsonObject object, String name) {
        JsonElement element = object.get(name);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean()
                && element.getAsBoolean();
    }

    private static boolean tooManySecurityCodes(JsonObject object) {
        JsonElement element = object.get("tooManyCodesLock");
        return element != null && element.isJsonPrimitive() && "tooManySecurityCodes".equals(element.getAsString());
    }
}
