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

/**
 * Result of a sign-in that did not fail.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public sealed interface AuthResult {

    /** The session is signed in and trusted. */
    record Authenticated() implements AuthResult {
    }

    /**
     * Apple asked for a 2-FA code and a challenge is open.
     *
     * @param pending where the code was delivered
     */
    record CodeRequired(PendingInfo pending) implements AuthResult {
    }
}
