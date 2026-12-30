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
package org.openhab.binding.tedee.internal.api;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * An entry of the PIN list of a lock. The list of both Tedee APIs does not contain the PIN codes.
 *
 * @param id the identifier assigned by the lock
 * @param alias the name of the PIN, empty if it has none
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
public record TedeePin(int id, String alias) {

    private static final String PINS = "pins";
    private static final String ID = "id";
    private static final String ALIAS = "alias";

    /**
     * Reads the PIN list object that both Tedee APIs use.
     *
     * @param list the PIN list object
     * @return the PINs of the lock
     * @throws TedeeApiException if the list or one of its entries is malformed
     */
    static List<TedeePin> parseList(@Nullable JsonElement list) throws TedeeApiException {
        if (list == null || !list.isJsonObject() || !(list.getAsJsonObject().get(PINS) instanceof JsonElement pins)
                || !pins.isJsonArray()) {
            throw new TedeeApiException("Invalid Tedee PIN list response", HttpStatus.INTERNAL_SERVER_ERROR_500);
        }
        List<TedeePin> result = new ArrayList<>();
        try {
            for (JsonElement element : pins.getAsJsonArray()) {
                JsonObject pin = element.getAsJsonObject();
                JsonElement id = pin.get(ID);
                if (id == null) {
                    throw new IllegalArgumentException("Missing PIN ID");
                }
                JsonElement alias = pin.get(ALIAS);
                result.add(new TedeePin(id.getAsInt(), alias == null || alias.isJsonNull() ? "" : alias.getAsString()));
            }
        } catch (RuntimeException e) {
            throw new TedeeApiException("Invalid Tedee PIN list data", HttpStatus.INTERNAL_SERVER_ERROR_500, e);
        }
        return result;
    }
}
