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
package org.openhab.binding.ecovacs.internal.api;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.ecovacs.internal.api.impl.EcovacsApiImpl;

/**
 * @author Danny Baumann - Initial contribution
 */
@NonNullByDefault
public interface EcovacsApi {
    static EcovacsApi create(HttpClient httpClient, EcovacsApiConfiguration configuration) {
        return new EcovacsApiImpl(httpClient, configuration);
    }

    public record Credentials(String userId, String resource, String token, long expiryTimestampMs) {
        public boolean isExpired() {
            return System.currentTimeMillis() > expiryTimestampMs;
        }
    }

    void testAndSetCredentials(Credentials creds) throws EcovacsApiException, InterruptedException;

    Credentials refreshCredentials() throws EcovacsApiException, InterruptedException;

    /**
     * Starts the login procedure. If the server requires verification of the login,
     * a verification code is sent via E-mail and {@code null} is returned.
     *
     * @return the credentials if no verification is required, {@code null} otherwise
     */
    @Nullable
    Credentials startLoginAndRequestVerificationCode() throws EcovacsApiException, InterruptedException;

    Credentials finishLogin(String verificationCode) throws EcovacsApiException, InterruptedException;

    List<EcovacsDevice> getDevices() throws EcovacsApiException, InterruptedException;
}
