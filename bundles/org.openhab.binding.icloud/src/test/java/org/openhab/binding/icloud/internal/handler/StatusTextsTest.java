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

import static org.junit.jupiter.api.Assertions.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.openhab.binding.icloud.internal.auth.Delivery;
import org.openhab.binding.icloud.internal.auth.LockReason;
import org.openhab.binding.icloud.internal.auth.PendingInfo;
import org.openhab.binding.icloud.internal.auth.SignInException;
import org.openhab.binding.icloud.internal.auth.SignInFailure;

/**
 * Tests {@link StatusTexts} against the English default texts.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class StatusTextsTest {

    @Test
    void whenKeysUsedThenAllExistInTheDefaultFileAndTextsHaveNoApostrophe() {
        for (String key : StatusTexts.KEYS) {
            assertTrue(StatusTextResolver.hasKey(key), key);
            String text = StatusTextResolver.resolve("@text/" + key + (text(key).contains("{0}") ? " [\"x\"]" : ""));
            assertFalse(text.contains("'"), key);
        }
    }

    private static String text(String key) {
        return StatusTextResolver.resolve("@text/" + key + " [\"{0}\"]");
    }

    @Test
    void whenPendingThenDeviceAndSmsTextsHaveTheRequiredWords() {
        String device = StatusTextResolver.resolve(StatusTexts.pending(new PendingInfo(Delivery.APPLE_DEVICE, null)));
        String sms = StatusTextResolver.resolve(StatusTexts.pending(new PendingInfo(Delivery.SMS, "(•) 42")));

        assertTrue(device.contains("Apple device") && device.contains("Code parameter"), device);
        assertTrue(sms.contains("SMS") && sms.contains("(•) 42") && sms.contains("Code parameter"), sms);
    }

    @Test
    void whenPushWasSkippedThenPendingTextsPointToTheReadme() {
        String device = StatusTextResolver
                .resolve(StatusTexts.pending(new PendingInfo(Delivery.APPLE_DEVICE, null, true)));
        String sms = StatusTextResolver.resolve(StatusTexts.pending(new PendingInfo(Delivery.SMS, "(•) 42", true)));

        for (String text : new String[] { device, sms }) {
            assertTrue(text.contains("Code parameter") && text.contains("crypto policy") && text.contains("README"),
                    text);
        }
        assertTrue(sms.contains("SMS") && sms.contains("(•) 42"), sms);
    }

    @Test
    void whenNewCodeThenTextsSayInvalidOrExpiredAndNewCodeWasSent() {
        String device = StatusTextResolver.resolve(StatusTexts.newCode(new PendingInfo(Delivery.APPLE_DEVICE, null)));
        String sms = StatusTextResolver.resolve(StatusTexts.newCode(new PendingInfo(Delivery.SMS, "(•) 42")));

        for (String text : new String[] { device, sms }) {
            assertTrue(text.contains("invalid or has expired") && text.contains("new code was sent"), text);
        }
        assertTrue(sms.contains("(•) 42"));
    }

    @Test
    void whenChallengeEndedThenTextSaysHowToRequestANewCode() {
        String text = StatusTextResolver.resolve(StatusTexts.challengeEnded());

        assertTrue(text.contains("disable") && text.contains("re-enable"), text);
    }

    @ParameterizedTest
    @EnumSource(LockReason.class)
    void whenLockedThenTextHasReasonWaitAndRetryAdvice(LockReason reason) {
        String text = StatusTextResolver.resolve(StatusTexts.lock(reason));

        assertTrue(text.contains("Wait") && text.contains("disable") && text.contains("re-enable"), text);
    }

    @ParameterizedTest
    @EnumSource(SignInFailure.class)
    void whenAnyFailureThenItHasAResolvableDescription(SignInFailure failure) {
        StatusTexts.Status status = StatusTexts.of(new SignInException(failure, "EDP", LockReason.CODE_ENTRY_LOCKED,
                failure == SignInFailure.CHALLENGE_NOT_STARTED));

        assertFalse(StatusTextResolver.resolve(status.description()).isBlank());
    }
}
