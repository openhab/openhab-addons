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
package org.openhab.binding.worxlandroid.internal.cloud;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.api.WebApiException;

/**
 * Exception representing an HTTP or transport failure when communicating with the Positec cloud API.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class PositecApiException extends WebApiException {
    private static final long serialVersionUID = 1L;

    private final int httpStatus;

    public PositecApiException(String message) {
        super(message);
        this.httpStatus = -1;
    }

    public PositecApiException(String message, int httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public PositecApiException(String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = -1;
    }

    public PositecApiException(@Nullable Throwable cause) {
        super(cause != null ? cause : new RuntimeException("Unknown API error"));
        this.httpStatus = -1;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public boolean isAuthError() {
        return httpStatus == 400 || httpStatus == 401 || httpStatus == 403;
    }

    public boolean isUnauthorized() {
        return httpStatus == 401;
    }

    public boolean isNotFound() {
        return httpStatus == 404;
    }

    public boolean isRateLimited() {
        return httpStatus == 429;
    }
}
