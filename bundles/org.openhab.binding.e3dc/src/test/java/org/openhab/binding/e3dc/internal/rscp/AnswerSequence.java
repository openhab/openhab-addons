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
package org.openhab.binding.e3dc.internal.rscp;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Stamps a response with the order the client gives a received answer, so a test can feed answers in a chosen
 * order to the code that consumes them.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public final class AnswerSequence {

    private AnswerSequence() {
    }

    /** Stamps the response and returns it, so it can be used inline. */
    public static RscpValue stamp(RscpValue response, long sequence) {
        response.setSequence(sequence);
        return response;
    }
}
