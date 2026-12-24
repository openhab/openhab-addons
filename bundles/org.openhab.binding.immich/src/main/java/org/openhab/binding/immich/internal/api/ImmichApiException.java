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
package org.openhab.binding.immich.internal.api;

import java.io.Serial;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;

/**
 * Communication or protocol failure talking to Immich.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichApiException extends Exception {

    @Serial
    private static final long serialVersionUID = 1L;

    private final boolean configurationError;
    private final int httpStatus;

    public ImmichApiException(String message) {
        this(message, null, false, 0);
    }

    public ImmichApiException(String message, boolean configurationError) {
        this(message, null, configurationError, 0);
    }

    public ImmichApiException(String message, int httpStatus) {
        this(message, null, false, httpStatus);
    }

    public ImmichApiException(String message, boolean configurationError, int httpStatus) {
        this(message, null, configurationError, httpStatus);
    }

    public ImmichApiException(String message, @Nullable Throwable cause) {
        this(message, cause, false, 0);
    }

    public ImmichApiException(String message, @Nullable Throwable cause, boolean configurationError) {
        this(message, cause, configurationError, 0);
    }

    private ImmichApiException(String message, @Nullable Throwable cause, boolean configurationError, int httpStatus) {
        super(message, cause);
        this.configurationError = configurationError;
        this.httpStatus = httpStatus;
    }

    public boolean isConfigurationError() {
        return configurationError;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /**
     * True when the asset itself cannot be previewed (missing thumbnail, unsupported file) and the slideshow
     * should skip it instead of going offline.
     */
    public boolean isSkippableAsset() {
        return httpStatus == HttpStatus.NOT_FOUND_404 || httpStatus == HttpStatus.GONE_410
                || httpStatus == HttpStatus.UNSUPPORTED_MEDIA_TYPE_415;
    }
}
