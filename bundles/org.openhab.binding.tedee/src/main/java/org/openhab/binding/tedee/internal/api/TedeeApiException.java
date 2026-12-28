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

package org.openhab.binding.tedee.internal.api;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Represents an error encountered when communicating with the Tedee API or
 * processing an API response.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public class TedeeApiException extends Exception {
    private static final long serialVersionUID = 1L;
    private final int status;
    private final long retryAfterSeconds;

    /**
     * Creates an exception with a message and an associated status code.
     *
     * @param message a description of the error
     * @param status the HTTP status code or corresponding status code associated with the error
     */
    public TedeeApiException(String message, int status) {
        this(message, status, 0);
    }

    /**
     * Creates an exception for a request that the API asked to repeat later.
     *
     * @param message a description of the error
     * @param status the HTTP status code associated with the error
     * @param retryAfterSeconds the time to wait before the next request in seconds, or 0 if the API gave none
     */
    public TedeeApiException(String message, int status, long retryAfterSeconds) {
        super(message);
        this.status = status;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    /**
     * Creates an exception with a message, an associated status code, and the
     * underlying cause.
     *
     * @param message a description of the error
     * @param status the HTTP status code or corresponding status code associated with the error
     * @param cause the underlying cause of the error
     */
    public TedeeApiException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.retryAfterSeconds = 0;
    }

    /**
     * Returns the status code associated with this error.
     *
     * @return the HTTP status code or corresponding status code associated with the error
     */
    public int getStatus() {
        return status;
    }

    /**
     * Returns the time the API asked to wait before the next request.
     *
     * @return the time in seconds, or 0 if the API gave none
     */
    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
