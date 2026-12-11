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
package org.openhab.binding.pihole.internal;

import java.io.Serial;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * @author Martin Grzeslowski - Initial contribution
 */
@NonNullByDefault
public class PiHoleException extends Exception {
    @Serial
    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final @Nullable String statusDescription;

    public PiHoleException(String message) {
        this(message, null);
    }

    public PiHoleException(String message, @Nullable Throwable cause) {
        super(message, cause);
        this.httpStatus = 0;
        this.statusDescription = null;
    }

    /**
     * @param httpStatus HTTP status of Pi-hole's answer, 0 if there was no answer
     * @param textKey key in pihole.properties; the text becomes the Thing status description
     */
    public PiHoleException(@Nullable Throwable cause, int httpStatus, String textKey, String... args) {
        super(textKey + " " + Arrays.toString(args), cause);
        this.httpStatus = httpStatus;
        this.statusDescription = "@text/" + textKey + " ["
                + Arrays.stream(args).map(PiHoleException::asArgument).collect(Collectors.joining(",")) + "]";
    }

    /**
     * Core splits the arguments of an @text status description on commas and removes all brackets and double quotes.
     */
    private static String asArgument(String text) {
        return "\"" + text.replace(',', ';').replace('[', '(').replace(']', ')').replace("\"", "") + "\"";
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String statusDescription() {
        String local = statusDescription;
        return local != null ? local : String.valueOf(getLocalizedMessage());
    }
}
