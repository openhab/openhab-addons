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
 * Result of submitting a 2-FA code.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public sealed interface CodeResult {

    /** The code was validated (from a challenge) or the session is trusted and signed in (from the flow). */
    record Accepted() implements CodeResult {
    }

    /** Apple rejected the code, or the bridge reported an error, a timeout, a failed confirmation or decryption. */
    record WrongCode() implements CodeResult {
    }

    /** The bridge connection was closed or the challenge was already used. */
    record ChallengeEnded() implements CodeResult {
    }

    /** Network error, timeout or HTTP 5xx while validating. */
    record Temporary() implements CodeResult {
    }

    /**
     * Code delivery or entry is locked.
     *
     * @param reason why
     */
    record Locked(LockReason reason) implements CodeResult {
    }

    /** HTTP 412. */
    record RepairRequired() implements CodeResult {
    }

    /** The code was accepted but the account login reports an untrusted session. */
    record Untrusted() implements CodeResult {
    }

    /**
     * Any other HTTP failure that is not 5xx.
     *
     * @param status the HTTP status
     */
    record ApiError(int status) implements CodeResult {
    }

    /** The code was entered for a challenge that is no longer the open one. */
    record Stale() implements CodeResult {
    }
}
