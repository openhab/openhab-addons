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
package org.openhab.binding.gowa.internal.api;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link GoWAApiException} signals a failed call to the GoWA API.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class GoWAApiException extends Exception {

    private static final long serialVersionUID = 1L;

    /** The kinds of failure that callers need to tell apart. */
    public enum Kind {
        /** The gateway could not be reached or timed out. */
        COMMUNICATION,
        /** The credentials were rejected. */
        AUTHENTICATION,
        /** The gateway asked to slow down (HTTP 429). */
        RATE_LIMITED,
        /** Sending is paused locally because the gateway asked the client to back off earlier. */
        PAUSED,
        /** The gateway refused or failed the request. */
        REQUEST
    }

    /** Pause requested by the gateway in seconds, 0 if unknown. */
    private final long retryAfterSeconds;
    private final Kind kind;

    public GoWAApiException(Kind kind, String message) {
        this(kind, message, 0);
    }

    public GoWAApiException(Kind kind, String message, long retryAfterSeconds) {
        super(message);
        this.kind = kind;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public GoWAApiException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.retryAfterSeconds = 0;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public Kind getKind() {
        return kind;
    }
}
