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
package org.openhab.binding.icloud.internal;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 *
 * Exception for errors during calls of the iCloud API.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public class ICloudApiResponseException extends Exception {

    private static final long serialVersionUID = 1L;
    protected int statusCode;
    protected String body;

    /**
     * The constructor.
     *
     * @param url URL for which the exception occurred
     * @param statusCode HTTP status code which was reported
     */
    public ICloudApiResponseException(String url, int statusCode, String body) {
        super(String.format("Request %s failed with %s.", LogSafe.url(url), statusCode));
        this.statusCode = statusCode;
        this.body = body;
    }

    @Override
    public String toString() {
        // The body is not printed, it may contain tokens. Use getBody() in code.
        return "ICloudApiResponseException [statusCode=" + statusCode + "]";
    }

    /**
     * @return statusCode HTTP status code of failed request.
     */
    public int getStatusCode() {
        return this.statusCode;
    }

    /**
     * @return response body of the failed request. Never log it.
     */
    public String getBody() {
        return this.body;
    }

    /**
     * @return the numeric {@code serviceErrors[].code} values of the response body
     */
    public List<Integer> getServiceErrorCodes() {
        return SessionResponse.parseServiceErrorCodes(body);
    }
}
