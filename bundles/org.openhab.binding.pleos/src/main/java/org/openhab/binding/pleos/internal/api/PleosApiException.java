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
package org.openhab.binding.pleos.internal.api;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Exception for Pleos API errors.
 *
 * @author Stephan Sandmann - Initial contribution
 */
@NonNullByDefault
public class PleosApiException extends Exception {

    public static final Set<String> RETRYABLE_TOKEN_CODES = Set.of("40003", "40004", "4011");
    public static final Set<String> TEMPORARY_ERROR_CODES = Set.of("429", "50001", "5001", "50201");
    public static final Set<String> FATAL_AUTH_CODES = Set.of("401", "403", "4009", "40404");
    public static final Set<String> INVALID_PARAMETER_CODES = Set.of("40001", "4002");

    private static final long serialVersionUID = 1L;
    private final @Nullable String errorCode;
    private final boolean authError;

    public PleosApiException(String message) {
        this(message, null, false);
    }

    public PleosApiException(String message, @Nullable String errorCode, boolean authError) {
        super(message);
        this.errorCode = errorCode;
        this.authError = authError;
    }

    public PleosApiException(String message, Throwable cause) {
        super(message, cause);
        this.errorCode = null;
        this.authError = false;
    }

    public @Nullable String getErrorCode() {
        return errorCode;
    }

    public boolean isAuthError() {
        return authError;
    }

    public boolean isTokenExpiredOrInvalid() {
        return errorCode != null && RETRYABLE_TOKEN_CODES.contains(errorCode);
    }

    public boolean isTemporaryError() {
        return errorCode != null && TEMPORARY_ERROR_CODES.contains(errorCode);
    }

    public boolean isPermissionDenied() {
        return "5006".equals(errorCode) || "403".equals(errorCode);
    }

    /**
     * Checks whether the request failed due to an invalid parameter (code 40001, 4002).
     */
    public boolean isInvalidParameter() {
        return errorCode != null && INVALID_PARAMETER_CODES.contains(errorCode);
    }

    /**
     * Checks whether the VIN is not registered for data sharing (code 4101).
     */
    public boolean isUnregisteredVehicle() {
        return "4101".equals(errorCode);
    }

    /**
     * Check whether there is simply no telematics data available yet for this VIN (code 4045).
     */
    public boolean isNoDataAvailable() {
        return "4045".equals(errorCode);
    }
}
