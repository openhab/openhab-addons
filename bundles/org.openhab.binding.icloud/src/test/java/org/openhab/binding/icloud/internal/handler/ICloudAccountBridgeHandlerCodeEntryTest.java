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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.icloud.internal.ICloudApiAuthenticationException;
import org.openhab.binding.icloud.internal.auth.AuthResult;
import org.openhab.binding.icloud.internal.auth.CodeResult;
import org.openhab.binding.icloud.internal.auth.Delivery;
import org.openhab.binding.icloud.internal.auth.LockReason;
import org.openhab.binding.icloud.internal.auth.PendingInfo;
import org.openhab.binding.icloud.internal.auth.SignInException;
import org.openhab.binding.icloud.internal.auth.SignInFailure;
import org.openhab.binding.icloud.internal.testing.LogCapture;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

/**
 * Tests that a code is submitted to the open challenge without re-initialization, and what follows the answer.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class ICloudAccountBridgeHandlerCodeEntryTest extends HandlerTestSupport {

    private static final AuthResult SMS_PENDING = new AuthResult.CodeRequired(
            new PendingInfo(Delivery.SMS, "(•••) 42"));

    private void thingUpdatedWithCode(String code) {
        Configuration config = new Configuration(handler.getThing().getConfiguration().getProperties());
        config.put("code", code);
        handler.thingUpdated(BridgeBuilder.create(BRIDGE_TYPE, bridge.getUID()).withConfiguration(config).build());
    }

    private void waitForOnline() {
        verify(callback, timeout(10_000)).statusUpdated(any(), eq(ONLINE));
    }

    @Test
    void whenCodeOnlyChangeThroughThingUpdatedThenCodeIsSubmittedWithoutReinitialization() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.submitCode(challenge, "123456")).thenReturn(new CodeResult.Accepted());
        initAndWait();

        thingUpdatedWithCode("123456");

        waitForOnline();
        verify(service, times(1)).authenticate();
        verify(service, never()).close();
        assertEquals("", handler.getThing().getConfiguration().get("code"));
        assertEquals("123456", storage.get("AUTH_CODE"));
        assertTrue(statuses().contains(UNKNOWN), "UNKNOWN until the refresh succeeded");
    }

    @Test
    void whenCodeOnlyChangeThroughConfigurationUpdateThenCodeIsSubmittedWithoutReinitialization() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.submitCode(challenge, "654321")).thenReturn(new CodeResult.Accepted());
        initAndWait();

        handler.handleConfigurationUpdate(Map.of("code", "654321"));

        waitForOnline();
        verify(service, times(1)).authenticate();
        verify(service, never()).close();
        assertEquals("", handler.getThing().getConfiguration().get("code"));
    }

    @Test
    void whenAcceptedThenOwnClearingOfCodeStartsNoLogin() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.submitCode(challenge, "123456")).thenReturn(new CodeResult.Accepted());
        initAndWait();

        thingUpdatedWithCode("123456");
        waitForOnline();

        verify(service, times(1)).authenticate();
    }

    @Test
    void whenOtherConfigurationChangeThenChallengeIsClosedAndHandlerReinitializes() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        initAndWait();
        Configuration config = new Configuration(handler.getThing().getConfiguration().getProperties());
        config.put("password", "changed");

        handler.thingUpdated(BridgeBuilder.create(BRIDGE_TYPE, bridge.getUID()).withConfiguration(config).build());
        waitForInit();

        verify(service).close();
        verify(service, times(2)).authenticate();
        verify(service, never()).submitCode(any(), anyString());
    }

    @Test
    void whenBlankCodeThenNothingIsSubmittedAndChallengeStaysOpen() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        initAndWait();

        thingUpdatedWithCode("  ");
        handler.handleConfigurationUpdate(Map.of("code", ""));

        verify(service, never()).submitCode(any(), anyString());
        verify(service, never()).close();
        assertEquals(1, mockingDetails(service).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("authenticate")).count());
    }

    @Test
    void whenCodeEnteredWithoutOpenChallengeThenHandlerReinitializesAndCodeIsNotSent() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenReturn(DEVICE_PENDING);
        initAndWait();
        // nothing is open: openChallenge() answers null

        thingUpdatedWithCode("111111");
        waitForInit();

        verify(service, never()).submitCode(any(), anyString());
        verify(service, times(2)).authenticate();
        assertTrue(lastText().contains("new code was sent"), lastText());
    }

    @Test
    void whenCodeRejectedThenOneNewChallengeThenInvalidCode() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.startNewChallenge()).thenReturn(SMS_PENDING);
        when(service.submitCode(eq(challenge), anyString())).thenReturn(new CodeResult.WrongCode());
        initAndWait();

        thingUpdatedWithCode("111111");
        verify(service, timeout(10_000)).startNewChallenge();
        awaitTrue(() -> lastText().contains("invalid or has expired"));
        assertTrue(lastText().contains("new code was sent by SMS to (•••) 42"), lastText());

        handler.handleConfigurationUpdate(Map.of("code", "222222"));
        verify(service, timeout(10_000)).submitCode(challenge, "222222");
        awaitTrue(() -> lastText().startsWith("Invalid 2-FA code."));

        verify(service, times(1)).startNewChallenge();
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
        handler.refreshData();
        verify(service, times(1)).authenticate();
    }

    @Test
    void whenLoginSucceededThenBudgetOfTheAutomaticChallengeIsRestored() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.startNewChallenge()).thenReturn(DEVICE_PENDING);
        when(service.submitCode(eq(challenge), anyString())).thenReturn(new CodeResult.WrongCode())
                .thenReturn(new CodeResult.Accepted()).thenReturn(new CodeResult.WrongCode());
        // The first refresh after the accepted code finds the session expired and signs in again.
        when(devices.refreshClient()).thenThrow(new ICloudApiAuthenticationException("https://x", 421, ""))
                .thenReturn(DEVICE_DATA);
        initAndWait();
        thingUpdatedWithCode("111111");
        verify(service, timeout(10_000)).startNewChallenge();
        handler.handleConfigurationUpdate(Map.of("code", "222222"));
        verify(service, timeout(10_000).times(2)).authenticate();
        awaitTrue(() -> lastText().contains("Code parameter"));

        handler.handleConfigurationUpdate(Map.of("code", "333333"));

        verify(service, timeout(10_000).times(2)).startNewChallenge();
    }

    @Test
    void whenCodeLocksThenNoRetryAndStatusNamesLock() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.submitCode(challenge, "111111")).thenReturn(new CodeResult.Locked(LockReason.TOO_MANY_CODES_SENT));
        initAndWait();

        thingUpdatedWithCode("111111");

        awaitTrue(() -> lastText().contains("Too many 2-FA codes were sent"));
        verify(service, never()).startNewChallenge();
        verify(service).closeChallenge();
        handler.refreshData();
        verify(service, times(1)).authenticate();
    }

    @Test
    void whenValidationHasNetworkErrorThenCommunicationErrorThenNewChallenge() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.startNewChallenge()).thenReturn(DEVICE_PENDING);
        when(service.submitCode(challenge, "111111")).thenReturn(new CodeResult.Temporary());
        initAndWait();

        thingUpdatedWithCode("111111");

        verify(service, timeout(10_000)).startNewChallenge();
        awaitTrue(() -> lastText().contains("new code was sent"));
        assertTrue(statuses()
                .contains(offline(ThingStatusDetail.COMMUNICATION_ERROR, "Error while validating 2-FA code.")));
    }

    @Test
    void whenValidationFailsAgainAfterTheNewChallengeThenCommunicationErrorStays() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.startNewChallenge()).thenReturn(DEVICE_PENDING);
        when(service.submitCode(eq(challenge), anyString())).thenReturn(new CodeResult.Temporary());
        initAndWait();
        thingUpdatedWithCode("111111");
        verify(service, timeout(10_000)).startNewChallenge();

        handler.handleConfigurationUpdate(Map.of("code", "222222"));

        awaitTrue(() -> lastStatus()
                .equals(offline(ThingStatusDetail.COMMUNICATION_ERROR, "Error while validating 2-FA code.")));
        verify(service, times(1)).startNewChallenge();
        assertNull(storage.get("AUTH_CODE"), "a code without an answer is not remembered");
    }

    @Test
    void whenReplacementChallengeCannotBeStartedThenStatusSaysHowToRetry() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.startNewChallenge())
                .thenThrow(new SignInException(SignInFailure.CHALLENGE_NOT_STARTED, null, null, true));
        when(service.submitCode(challenge, "111111")).thenReturn(new CodeResult.WrongCode());
        initAndWait();

        thingUpdatedWithCode("111111");

        awaitTrue(() -> lastStatus().getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR);
        assertTrue(
                lastText().toLowerCase(java.util.Locale.ROOT).contains("disable") && lastText().contains("re-enable"),
                lastText());
    }

    @Test
    void whenOtherOutcomesThenTheUnchangedTextsAreReported() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        when(service.submitCode(challenge, "111111")).thenReturn(new CodeResult.Untrusted());
        initAndWait();

        thingUpdatedWithCode("111111");

        awaitTrue(() -> lastText().contains("did not trust this session"));
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
        verify(service, never()).startNewChallenge();
    }

    @Test
    void whenChallengeStaysOpenTooLongThenItIsClosedAndNoNewChallengeStarts() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        handler.challengeTtl = Duration.ofMillis(100);

        initAndWait();

        awaitTrue(() -> lastText().toLowerCase(java.util.Locale.ROOT).contains("disable")
                && lastText().contains("re-enable"));
        verify(service).closeChallenge();
        verify(service, never()).startNewChallenge();
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
    }

    @Test
    void whenDisposedWhileSubmittingThenChallengeIsClosedAndLateResultIsDropped() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        CountDownLatch inSubmit = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(service.submitCode(challenge, "123456")).thenAnswer(invocation -> {
            inSubmit.countDown();
            release.await(10, TimeUnit.SECONDS);
            return new CodeResult.Accepted();
        });
        initAndWait();
        thingUpdatedWithCode("123456");
        assertTrue(inSubmit.await(10, TimeUnit.SECONDS));
        int statusesBefore = statuses().size();

        handler.dispose();
        release.countDown();
        // findMyDevice takes the lock that the submit task holds, so it returns after the late result was processed
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> handler.findMyDevice("device"));

        verify(service).close();
        assertEquals(statusesBefore, statuses().size(), "no status after dispose");
        assertNull(storage.get("AUTH_CODE"));
        assertNull(handler.refreshJob);
    }

    @Test
    void whenDisposedDuringTheInitialLoginThenTheTaskIsCancelledAndNothingIsReported() throws Exception {
        createHandler("secret", null);
        CountDownLatch inLogin = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        when(service.authenticate()).thenAnswer(invocation -> {
            inLogin.countDown();
            try {
                new CountDownLatch(1).await(10, TimeUnit.SECONDS);
            } finally {
                finished.countDown();
            }
            return new AuthResult.Authenticated();
        });
        handler.initialize();
        assertTrue(inLogin.await(10, TimeUnit.SECONDS));
        int statusesBefore = statuses().size();

        handler.dispose();

        assertTrue(finished.await(10, TimeUnit.SECONDS), "the blocked login was interrupted");
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> handler.findMyDevice("device"));
        assertEquals(statusesBefore, statuses().size());
        assertNull(handler.refreshJob);
        assertNull(handler.initTask);
        verify(service).close();
    }

    @Test
    void whenTaskOfADisposedLifecycleFinishesAfterTheNextInitializeThenItReportsNothing() throws Exception {
        createHandler("secret", null);
        CountDownLatch inLogin = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(service.authenticate()).thenAnswer(invocation -> {
            inLogin.countDown();
            // the old task ignores the interrupt of dispose() and fails only when released
            boolean released = false;
            while (!released) {
                try {
                    released = release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // keep waiting
                }
            }
            throw new IOException("stale failure of the old lifecycle");
        }).thenReturn(new AuthResult.Authenticated());
        handler.initialize();
        assertTrue(inLogin.await(10, TimeUnit.SECONDS));

        handler.dispose();
        handler.initialize();
        release.countDown();
        waitForInit();
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> handler.findMyDevice("device"));

        assertTrue(
                statuses().stream()
                        .noneMatch(s -> s.getDescription() != null && s.getDescription().contains("stale failure")),
                statuses()::toString);
        verify(service, times(2)).authenticate();
    }

    @Test
    void whenTaskOfADisposedLifecycleEndsClassifiedAfterTheNextInitializeThenStateAndChallengeStay() throws Exception {
        createHandler("secret", null);
        CountDownLatch inLogin = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(service.authenticate()).thenAnswer(invocation -> {
            inLogin.countDown();
            boolean released = false;
            while (!released) {
                try {
                    released = release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // the old task ignores the interrupt of dispose()
                }
            }
            throw new SignInException(SignInFailure.INVALID_CREDENTIALS, null);
        }).thenReturn(DEVICE_PENDING);
        when(service.openChallenge()).thenReturn(challenge);
        handler.initialize();
        assertTrue(inLogin.await(10, TimeUnit.SECONDS));

        handler.dispose();
        handler.initialize();
        release.countDown();
        waitForInit();
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> handler.findMyDevice("device"));

        // the new lifecycle waits for a code, the stale credentials error changed nothing
        assertTrue(lastText().contains("Apple device"), lastText());
        assertTrue(statuses().stream().noneMatch(s -> "Invalid credentials.".equals(s.getDescription())));
        verify(service, never()).closeChallenge();
        handler.handleConfigurationUpdate(Map.of("code", "123456"));
        verify(service, timeout(10_000)).submitCode(challenge, "123456");
    }

    @Test
    void whenInitializedAndDisposedRepeatedlyThenNoJobOrServiceIsLeft() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenReturn(new AuthResult.Authenticated());

        for (int i = 0; i < 3; i++) {
            initAndWait();
            handler.dispose();
        }

        assertNull(handler.refreshJob);
        assertNull(handler.initTask);
        assertNull(handler.challengeTtlJob);
        verify(service, times(3)).close();
    }

    @Test
    void whenDisposedWithIdleOpenChallengeThenChallengeAndTtlJobAreEnded() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        initAndWait();
        java.util.concurrent.ScheduledFuture<?> ttl = handler.challengeTtlJob;
        java.util.concurrent.ScheduledFuture<?> refresh = handler.refreshJob;
        assertNotNull(ttl);
        assertNotNull(refresh);

        handler.dispose();

        assertTrue(ttl.isCancelled());
        assertTrue(refresh.isCancelled());
        assertNull(handler.challengeTtlJob);
        assertNull(handler.refreshJob);
        verify(service).close();
        verify(service, never()).submitCode(any(), anyString());
    }

    @Test
    void whenTraceIsEnabledThenNoResponseBodyIsLogged() throws Exception {
        try (LogCapture capture = new LogCapture("org.openhab.binding.icloud")) {
            createHandler("secret", null);
            when(service.authenticate()).thenReturn(new AuthResult.Authenticated());
            when(devices.refreshClient()).thenReturn(DEVICE_DATA.replace("Phone", "SecretDeviceName"));

            initAndWait();
            handler.refreshData();

            String log = capture.text();
            assertTrue(log.contains("iCloud bridge refreshing data"), "the refresh was logged");
            assertFalse(log.contains("SecretDeviceName"), log);
            assertFalse(log.contains("device-1"), log);
        }
    }

    @Test
    void whenIoErrorAtRefreshThenStillNoLoginOrChallenge() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenReturn(new AuthResult.Authenticated());
        when(devices.refreshClient()).thenThrow(new IOException("down"));

        initAndWait();
        handler.refreshData();

        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, lastStatus().getStatusDetail());
        verify(service, never()).startNewChallenge();
    }
}
