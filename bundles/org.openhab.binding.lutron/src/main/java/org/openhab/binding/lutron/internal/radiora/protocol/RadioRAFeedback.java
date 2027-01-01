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
package org.openhab.binding.lutron.internal.radiora.protocol;

import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Base class for Feedback from RadioRA
 *
 * @author Jeff Lauterbach - Initial Contribution
 *
 */
@NonNullByDefault
public class RadioRAFeedback {

    /**
     * Splits a message into its prefix and fields. Empty fields are kept, so a line damaged to end in a comma still
     * has the field count it arrived with.
     *
     * @param numParams the number of fields the message always has
     * @param maxParams the most fields the message can have, including an optional system suffix
     * @throws IllegalStateException if the message has fewer or more fields
     */
    public String[] parse(String msg, int numParams, int maxParams) {
        String[] params = msg.split(",", -1);
        if (params.length < numParams + 1 || params.length > maxParams + 1) {
            throw new IllegalStateException("Invalid message format: " + msg);
        }

        return params;
    }

    /**
     * Parses the system suffix of a bridged installation, for a message that has one.
     *
     * @return 1 or 2
     * @throws IllegalArgumentException if the suffix is anything other than S1 or S2, blank included, because treating
     *             it as absent would apply the feedback to system 1
     */
    protected int parseSystem(String param) {
        return switch (param.trim().toUpperCase(Locale.ROOT)) {
            case "S1" -> 1;
            case "S2" -> 2;
            default -> throw new IllegalArgumentException("System is not S1 or S2: " + param);
        };
    }
}
