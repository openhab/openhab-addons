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
package org.openhab.io.unifiedpush.internal.registry;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Thrown when a device registration is refused. The message is meant for the client and never contains secrets.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class RegistrationException extends Exception {

    private static final long serialVersionUID = 1L;

    public enum Reason {
        /** A value of the registration is missing or invalid. */
        INVALID,
        /** The user already has the maximum number of devices. */
        LIMIT_EXCEEDED,
        /** The registration cannot be checked right now, e.g. because DNS resolution failed; try again later. */
        UNAVAILABLE
    }

    private final Reason reason;

    public RegistrationException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
