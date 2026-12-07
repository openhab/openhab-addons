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
package org.openhab.binding.verisure.internal.api.exception;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Base exception for Verisure API communication and GraphQL errors.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureApiException extends Exception {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final @Nullable String errorCode;

    public VerisureApiException(String message) {
        this(message, -1, null, null);
    }

    public VerisureApiException(String message, @Nullable Throwable cause) {
        this(message, -1, null, cause);
    }

    public VerisureApiException(String message, int httpStatus, @Nullable String errorCode) {
        this(message, httpStatus, errorCode, null);
    }

    public VerisureApiException(String message, int httpStatus, @Nullable String errorCode, @Nullable Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.errorCode = errorCode;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public @Nullable String getErrorCode() {
        return errorCode;
    }
}
