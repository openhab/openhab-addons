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
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.ICloudSession;
import org.openhab.binding.icloud.internal.SessionResponse;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * A code that a trusted Apple device shows. Also used when the bridge falls back to the legacy verifier.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class TrustedDeviceChallenge implements TwoFactorChallenge {

    private static final String ENDPOINT = SignInFlow.AUTH_ENDPOINT + "/verify/trusteddevice/securitycode";

    private final ICloudSession session;
    private final AtomicBoolean consumed = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    TrustedDeviceChallenge(ICloudSession session) {
        this.session = session;
    }

    /**
     * Asks Apple to show a code on the trusted devices.
     *
     * @param session the session that sends the request
     * @return the open challenge
     * @throws SignInException with {@link SignInFailure#CODE_LOCKED} if Apple blocks another code
     * @throws ICloudApiResponseException if Apple answered with another failure
     * @throws IOException if an I/O error occurred
     * @throws InterruptedException if the thread was interrupted
     */
    static TrustedDeviceChallenge start(ICloudSession session)
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        SessionResponse response = session.exchange("PUT", ENDPOINT, null, null);
        if (response.statusCode() == 423) {
            throw new SignInException(SignInFailure.CODE_LOCKED, null, CodeValidation.lockReason(response.body()),
                    false);
        }
        if (response.statusCode() != 200 && response.statusCode() != 202) {
            throw response.toException(ENDPOINT);
        }
        return new TrustedDeviceChallenge(session);
    }

    @Override
    public PendingInfo pendingInfo() {
        return new PendingInfo(Delivery.APPLE_DEVICE, null);
    }

    @Override
    public CodeResult submit(String code) throws InterruptedException {
        if (closed.get() || !consumed.compareAndSet(false, true)) {
            return new CodeResult.ChallengeEnded();
        }
        try {
            String body = String.valueOf(JsonUtils.toJson(Map.of("securityCode", Map.of("code", code))));
            return CodeValidation.classify(session.exchange("POST", ENDPOINT, body, null));
        } catch (IOException e) {
            return new CodeResult.Temporary();
        }
    }

    @Override
    public void close() {
        closed.set(true);
    }
}
