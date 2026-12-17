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
package org.openhab.binding.icloud.internal.handler;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Enum to mark state during iCloud authentication.
 *
 * @author Simon Spielmann - Initial contribution
 *
 */
@NonNullByDefault
public enum AuthState {

    /**
     * Authentication was not tried yet, or has to be repeated.
     */
    INITIAL,

    /**
     * Apple rejected the login, e.g. because the entered credentials (apple id / password) are invalid. The login is
     * not retried before the Thing is re-initialized. This also holds for a locked account or code entry, a required
     * repair, an unsupported flow and a challenge that ended or could not be started.
     */
    USER_PW_INVALID,

    /**
     * Waiting for user to provide 2-FA code in thing configuration.
     */
    WAIT_FOR_CODE,

    /**
     * Find My refused the session (HTTP 450). The next login signs in again without restoring the session.
     */
    SESSION_INVALID,

    /**
     * Successfully authenticated.
     */
    AUTHENTICATED

}
