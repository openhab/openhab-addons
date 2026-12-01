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
package org.openhab.binding.icloud.internal.auth;

import java.io.IOException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;

/**
 * One delivery of a 2-FA code. A challenge is single use: after {@link #submit(String)} a following code needs a new
 * challenge.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public sealed interface TwoFactorChallenge permits BridgeChallenge, TrustedDeviceChallenge, SmsChallenge {

    /**
     * @return where the code was delivered, for the status text
     */
    PendingInfo pendingInfo();

    /**
     * Validates the code. Blocks, the bridge waits for pushes. Does neither trust the session nor sign in.
     *
     * @param code the code the user entered
     * @return {@link CodeResult.Accepted} if the code was validated, otherwise the reason it was not
     * @throws InterruptedException if the thread was interrupted
     */
    CodeResult submit(String code) throws InterruptedException;

    /**
     * Step that follows trusting the session.
     *
     * @throws IOException if an I/O error occurred
     * @throws InterruptedException if the thread was interrupted
     * @throws ICloudApiResponseException if Apple answered with a failure
     */
    default void afterTrust() throws IOException, InterruptedException, ICloudApiResponseException {
    }

    /**
     * Ends the challenge. Idempotent, thread-safe and never blocks. Wakes a blocked {@link #submit(String)}.
     */
    void close();
}
