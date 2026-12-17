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
package org.openhab.binding.icloud.internal.handler;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.icloud.internal.auth.Delivery;
import org.openhab.binding.icloud.internal.auth.LockReason;
import org.openhab.binding.icloud.internal.auth.PendingInfo;
import org.openhab.binding.icloud.internal.auth.SignInException;
import org.openhab.binding.icloud.internal.utilities.JsonUtils;
import org.openhab.core.thing.ThingStatusDetail;

/**
 * Builds the status descriptions of the account Thing that are translatable: {@code @text/<key>} with the arguments as
 * JSON array. Other status descriptions are plain English literals in the handler. This class knows all keys; the
 * English texts are in {@code iCloud.properties}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public final class StatusTexts {

    static final String PENDING_DEVICE = "offline.conf-error.pending-device";
    static final String PENDING_SMS = "offline.conf-error.pending-sms";
    static final String PENDING_DEVICE_NO_PUSH = "offline.conf-error.pending-device-no-push";
    static final String PENDING_SMS_NO_PUSH = "offline.conf-error.pending-sms-no-push";
    static final String NUMBER_UNKNOWN = "offline.conf-error.number-unknown";
    static final String NEW_CODE_DEVICE = "offline.conf-error.new-code-device";
    static final String NEW_CODE_SMS = "offline.conf-error.new-code-sms";
    static final String CHALLENGE_ENDED = "offline.conf-error.challenge-ended";
    static final String LOCK_TOO_MANY_SENT = "offline.conf-error.lock-too-many-sent";
    static final String LOCK_CODE_ENTRY = "offline.conf-error.lock-code-entry";
    static final String LOCK_TOO_MANY_VALIDATED = "offline.conf-error.lock-too-many-validated";
    static final String NO_DELIVERY = "offline.conf-error.no-delivery";
    static final String CHALLENGE_START_FAILED = "offline.comm-error.challenge-start-failed";
    static final String OPTIONS_UNREADABLE = "offline.conf-error.options-unreadable";
    static final String ACCOUNT_LOCKED = "offline.conf-error.account-locked";
    static final String REPAIR_REQUIRED = "offline.conf-error.repair-required";
    static final String UNSUPPORTED_FLOW = "offline.conf-error.unsupported-flow";
    static final String INVALID_CODE = "offline.conf-error.invalid-code";
    static final String TRUST_FAILED = "offline.conf-error.trust-failed";
    static final String UNSUPPORTED_CHALLENGE = "offline.conf-error.unsupported-challenge";

    /** All keys this class can produce. */
    public static final List<String> KEYS = List.of(PENDING_DEVICE, PENDING_SMS, PENDING_DEVICE_NO_PUSH,
            PENDING_SMS_NO_PUSH, NUMBER_UNKNOWN, NEW_CODE_DEVICE, NEW_CODE_SMS, CHALLENGE_ENDED, LOCK_TOO_MANY_SENT,
            LOCK_CODE_ENTRY, LOCK_TOO_MANY_VALIDATED, NO_DELIVERY, CHALLENGE_START_FAILED, OPTIONS_UNREADABLE,
            ACCOUNT_LOCKED, REPAIR_REQUIRED, UNSUPPORTED_FLOW, UNSUPPORTED_CHALLENGE, INVALID_CODE, TRUST_FAILED);

    /**
     * Status detail and description of a status update.
     *
     * @param detail the detail of the {@code OFFLINE} status
     * @param description the description
     */
    public record Status(ThingStatusDetail detail, String description) {
    }

    private StatusTexts() {
    }

    static String key(String key) {
        return "@text/" + key;
    }

    static String key(String key, String... args) {
        return "@text/" + key + " " + JsonUtils.toJson(args);
    }

    /**
     * @param pending where the code was delivered
     * @return description while the Thing waits for the code
     */
    public static String pending(PendingInfo pending) {
        if (pending.pushSkipped()) {
            return pending.delivery() == Delivery.SMS ? key(PENDING_SMS_NO_PUSH, number(pending))
                    : key(PENDING_DEVICE_NO_PUSH);
        }
        return pending.delivery() == Delivery.SMS ? key(PENDING_SMS, number(pending)) : key(PENDING_DEVICE);
    }

    /**
     * @param pending where the new code was delivered
     * @return description after a rejected or expired code
     */
    public static String newCode(PendingInfo pending) {
        return pending.delivery() == Delivery.SMS ? key(NEW_CODE_SMS, number(pending)) : key(NEW_CODE_DEVICE);
    }

    /**
     * @return description of an ended challenge
     */
    public static String challengeEnded() {
        return key(CHALLENGE_ENDED);
    }

    /**
     * @param reason why Apple locked code entry
     * @return description of the lock
     */
    public static String lock(@Nullable LockReason reason) {
        if (reason == null) {
            return key(LOCK_CODE_ENTRY);
        }
        return switch (reason) {
            case TOO_MANY_CODES_SENT -> key(LOCK_TOO_MANY_SENT);
            case CODE_ENTRY_LOCKED -> key(LOCK_CODE_ENTRY);
            case TOO_MANY_CODES_VALIDATED -> key(LOCK_TOO_MANY_VALIDATED);
        };
    }

    /**
     * @return description of a code that Apple rejected after the automatic new challenge
     */
    public static String invalidCode() {
        return key(INVALID_CODE);
    }

    /**
     * @return description when the session is not trusted after an accepted code
     */
    public static String trustFailed() {
        return key(TRUST_FAILED);
    }

    /**
     * @return description when the repair or terms of the account need attention
     */
    public static String repairRequired() {
        return key(REPAIR_REQUIRED);
    }

    /**
     * @param e classified sign-in outcome
     * @return the status to report
     */
    public static Status of(SignInException e) {
        String detail = e.getDetail();
        return switch (e.getFailure()) {
            case UNSUPPORTED_FLOW -> conf(key(UNSUPPORTED_FLOW, detail == null ? "" : detail));
            case UNSUPPORTED_CHALLENGE -> conf(key(UNSUPPORTED_CHALLENGE));
            case INVALID_CREDENTIALS -> conf("Invalid credentials.");
            case ACCOUNT_LOCKED -> conf(key(ACCOUNT_LOCKED));
            case REPAIR_REQUIRED -> conf(repairRequired());
            case REJECTED -> conf("iCloud login rejected with HTTP status " + detail);
            case TRUST_FAILED -> conf(trustFailed());
            case OPTIONS_UNREADABLE -> conf(key(OPTIONS_UNREADABLE));
            case NO_DELIVERY -> conf(key(NO_DELIVERY));
            case CHALLENGE_NOT_STARTED ->
                new Status(ThingStatusDetail.COMMUNICATION_ERROR, key(CHALLENGE_START_FAILED));
            case CODE_LOCKED -> conf(lock(e.getLock()));
        };
    }

    private static Status conf(String description) {
        return new Status(ThingStatusDetail.CONFIGURATION_ERROR, description);
    }

    private static String number(PendingInfo pending) {
        String number = pending.maskedNumber();
        return number == null || number.isBlank() ? key(NUMBER_UNKNOWN) : number;
    }
}
