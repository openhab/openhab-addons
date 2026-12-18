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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.ICloudSession;
import org.openhab.binding.icloud.internal.SessionResponse;
import org.openhab.binding.icloud.internal.auth.MfaOptions.Phone;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;

/**
 * A code that Apple sends by SMS to a trusted phone number.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class SmsChallenge implements TwoFactorChallenge {

    private static final String PHONE_ENDPOINT = SignInFlow.AUTH_ENDPOINT + "/verify/phone";

    private final ICloudSession session;
    private final Map<String, Object> phonePayload;
    private final PendingInfo pending;
    private final AtomicBoolean consumed = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    private SmsChallenge(ICloudSession session, Phone phone) {
        this.session = session;
        // Only the ID and the entry's own nonFTEU value, as Apple's SMS endpoints expect them.
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", phone.id());
        Boolean nonFTEU = phone.nonFTEU();
        if (nonFTEU != null) {
            payload.put("nonFTEU", nonFTEU);
        }
        this.phonePayload = payload;
        this.pending = new PendingInfo(Delivery.SMS, phone.obfuscatedNumber());
    }

    /**
     * Asks Apple to send the code, unless Apple has already sent it.
     *
     * @param session the session that sends the request
     * @param phone the trusted phone number
     * @param alreadySent {@code true} if Apple sent the SMS by itself, no request is made then
     * @return the open challenge
     * @throws SignInException with {@link SignInFailure#CODE_LOCKED} if Apple blocks another code
     * @throws ICloudApiResponseException if Apple answered with another failure
     * @throws IOException if an I/O error occurred
     * @throws InterruptedException if the thread was interrupted
     */
    static SmsChallenge start(ICloudSession session, Phone phone, boolean alreadySent)
            throws IOException, InterruptedException, ICloudApiResponseException, SignInException {
        SmsChallenge challenge = new SmsChallenge(session, phone);
        if (alreadySent) {
            return challenge;
        }
        Map<String, Object> body = Map.of("phoneNumber", challenge.phonePayload, "mode", "sms");
        SessionResponse response = session.exchange("PUT", PHONE_ENDPOINT, JsonUtils.toJson(body), null);
        if (response.statusCode() == 423) {
            throw new SignInException(SignInFailure.CODE_LOCKED, null, CodeValidation.lockReason(response.body()),
                    false);
        }
        // Apple answers 409 here even though the SMS is sent (observed in the field).
        if (response.statusCode() >= 300 && response.statusCode() != 409) {
            throw response.toException(PHONE_ENDPOINT);
        }
        return challenge;
    }

    @Override
    public PendingInfo pendingInfo() {
        return pending;
    }

    @Override
    public CodeResult submit(String code) throws InterruptedException {
        if (closed.get() || !consumed.compareAndSet(false, true)) {
            return new CodeResult.ChallengeEnded();
        }
        try {
            Map<String, Object> body = Map.of("phoneNumber", phonePayload, "securityCode", Map.of("code", code), "mode",
                    "sms");
            return CodeValidation
                    .classify(session.exchange("POST", PHONE_ENDPOINT + "/securitycode", JsonUtils.toJson(body), null));
        } catch (IOException e) {
            return new CodeResult.Temporary();
        }
    }

    @Override
    public void close() {
        closed.set(true);
    }
}
