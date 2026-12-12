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
 * Exception thrown when authentication with the Verisure API fails (invalid credentials,
 * expired session, invalid OTP, etc.).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureAuthException extends VerisureApiException {

    private static final long serialVersionUID = 1L;

    public VerisureAuthException(String message) {
        super(message);
    }

    public VerisureAuthException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }

    public VerisureAuthException(String message, int httpStatus, @Nullable String errorCode) {
        super(message, httpStatus, errorCode);
    }
}
