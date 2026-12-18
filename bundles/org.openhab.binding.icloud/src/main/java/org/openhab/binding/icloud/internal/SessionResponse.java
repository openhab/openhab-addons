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

import java.net.http.HttpHeaders;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

/**
 * Status, headers and body of an answered request. HTTP statuses are data here, not exceptions.
 *
 * @param statusCode HTTP status code
 * @param headers response headers
 * @param body response body, empty if none
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public record SessionResponse(int statusCode, HttpHeaders headers, String body) {

    /**
     * @return {@code true} for status 200 to 299
     */
    public boolean isSuccess() {
        return statusCode >= 200 && statusCode < 300;
    }

    /**
     * @return first value of the header, {@code null} if absent
     */
    public @Nullable String header(String name) {
        return headers.firstValue(name).orElse(null);
    }

    /**
     * @return the {@code serviceErrors[].code} values of the body that are numbers
     */
    public List<Integer> serviceErrorCodes() {
        return parseServiceErrorCodes(body);
    }

    /**
     * Reads {@code serviceErrors[].code} from a JSON body. Never reads message texts.
     *
     * @param body response body
     * @return numeric codes, empty if the body has none or is not JSON
     */
    public static List<Integer> parseServiceErrorCodes(String body) {
        List<Integer> codes = new ArrayList<>();
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonObject()) {
                return codes;
            }
            JsonObject object = root.getAsJsonObject();
            JsonElement errors = object.get("serviceErrors");
            if (errors != null && errors.isJsonArray()) {
                JsonArray array = errors.getAsJsonArray();
                for (JsonElement error : array) {
                    JsonElement code = error.isJsonObject() ? error.getAsJsonObject().get("code") : null;
                    if (code != null && code.isJsonPrimitive()) {
                        try {
                            codes.add(Integer.parseInt(code.getAsString().trim()));
                        } catch (NumberFormatException e) {
                            // not a numeric code, nothing to classify
                        }
                    }
                }
            }
        } catch (JsonSyntaxException e) {
            // not JSON: no codes
        }
        return codes;
    }

    /**
     * Builds the exception that {@link ICloudSession#post}, {@code get} and {@code put} throw for this response.
     *
     * @param url requested URL
     * @return exception for statuses of 300 and above
     */
    public ICloudApiResponseException toException(String url) {
        return ICloudApiAuthenticationException.isAuthError(statusCode)
                ? new ICloudApiAuthenticationException(url, statusCode, body)
                : new ICloudApiResponseException(url, statusCode, body);
    }
}
