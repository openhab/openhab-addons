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
 * Terminal classification of a sign-in or challenge start that needs a user action.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public enum SignInFailure {
    /** Apple requested a sign-in flow that is not supported (detail: ODP, EDP or PDP). */
    UNSUPPORTED_FLOW,
    /** HTTP 401. */
    INVALID_CREDENTIALS,
    /** HTTP 403 with a service error that means a locked account. */
    ACCOUNT_LOCKED,
    /** HTTP 412, or terms or repair needed in the account data. */
    REPAIR_REQUIRED,
    /** Any other 4xx on sign-in (detail: status). */
    REJECTED,
    /** A code was accepted but the session is not trusted. */
    TRUST_FAILED,
    /** The 2-FA options could not be read. */
    OPTIONS_UNREADABLE,
    /** No route delivered a code. */
    NO_DELIVERY,
    /** No route delivered a code because of a network error or HTTP 5xx. */
    CHALLENGE_NOT_STARTED,
    /** Apple asked for a sign-in challenge (hashcash with too many bits) that is not supported. */
    UNSUPPORTED_CHALLENGE,
    /** Code delivery or code entry is locked by Apple. */
    CODE_LOCKED
}
