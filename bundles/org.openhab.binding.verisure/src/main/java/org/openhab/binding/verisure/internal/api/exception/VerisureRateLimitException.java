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
 * Exception thrown when the Verisure API signals rate limiting (HTTP 429, AUT_00021, ACC_00002).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureRateLimitException extends VerisureApiException {

    private static final long serialVersionUID = 1L;

    private final long retryAfterSeconds;

    public VerisureRateLimitException(String message, int httpStatus, @Nullable String errorCode,
            long retryAfterSeconds) {
        super(message, httpStatus, errorCode);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
