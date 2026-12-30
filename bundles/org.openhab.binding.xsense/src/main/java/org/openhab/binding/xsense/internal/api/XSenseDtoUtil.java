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
package org.openhab.binding.xsense.internal.api;

import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * The {@link XSenseDtoUtil} provides null-safe access helpers for {@link
 * org.openhab.binding.xsense.internal.api.dto.XSenseApiDto} fields, all of which are nullable
 * boxed types since the cloud API does not guarantee the presence of any field.
 *
 * Use these helpers for descriptive/optional fields where a fallback value is meaningful (e.g.
 * display names). Fields that drive control flow (ids used for lookups or as map keys) should
 * keep an explicit {@code null} check instead, since silently substituting a default there would
 * hide a malformed API response rather than surface it.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public final class XSenseDtoUtil {

    private static final Pattern TEXT_ARGUMENT_SEPARATORS = Pattern.compile("[\\[\\]\",]");

    private XSenseDtoUtil() {
    }

    /**
     * Returns the value, or {@code fallback} when it is null.
     */
    public static <T> T orDefault(@Nullable T value, T fallback) {
        return value != null ? value : fallback;
    }

    /**
     * Returns whether an inventory entry has no usable identifier. A list with such an entry is
     * incomplete, so it doesn't prove that a missing house, station or device has been removed.
     */
    public static boolean isMissingId(@Nullable String id) {
        return id == null || id.isBlank();
    }

    /**
     * Returns the text without the characters openHAB core uses to separate the arguments of
     * {@code @text/key [ "arg1", "arg2" ]}. Core has no escaping for them, a comma in a name would
     * shift all following arguments.
     */
    public static String toTextArgument(String text) {
        return TEXT_ARGUMENT_SEPARATORS.matcher(text).replaceAll(" ").replaceAll("\\s+", " ").trim();
    }

    /**
     * Same as {@link #toTextArgument(String)}, but returns the fallback for a missing or blank name.
     */
    public static String toTextArgument(@Nullable String name, String fallback) {
        String argument = name != null ? toTextArgument(name) : "";
        return argument.isEmpty() ? toTextArgument(fallback) : argument;
    }

    /**
     * Masks an email address for display/logging: first character + *** + domain.
     */
    public static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
