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
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.icloud.internal.ICloudApiResponseException;
import org.openhab.binding.icloud.internal.ICloudService;
import org.openhab.binding.icloud.internal.ICloudSession;
import org.openhab.binding.icloud.internal.auth.AuthResult;
import org.openhab.binding.icloud.internal.auth.CodeResult;
import org.openhab.binding.icloud.internal.auth.Delivery;
import org.openhab.binding.icloud.internal.auth.LockReason;
import org.openhab.binding.icloud.internal.auth.PendingInfo;
import org.openhab.binding.icloud.internal.auth.SignInException;
import org.openhab.binding.icloud.internal.auth.SignInFailure;
import org.openhab.core.storage.Storage;
import org.openhab.core.test.storage.VolatileStorage;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;

/**
 * Tests the status reporting of {@link ICloudAccountBridgeHandler} during login and 2-FA handling.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class ICloudAccountBridgeHandlerTest extends HandlerTestSupport {

    @Test
    void whenAppleRequiresTwoFactorOnADeviceThenStatusNamesDeviceAndThingConfiguration() throws Exception {
        createHandler("secret", null);
        requireTwoFa();

        initAndWait();

        assertEquals(UNKNOWN, statuses().get(0));
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
        assertTrue(lastText().contains("Apple device"), lastText());
        assertTrue(lastText().contains("Code parameter"), lastText());
        verify(service, never()).submitCode(any(), anyString());
    }

    @Test
    void whenCodeGoesBySmsThenStatusNamesSmsAndMaskedNumber() throws Exception {
        createHandler("secret", null);
        when(service.authenticate())
                .thenReturn(new AuthResult.CodeRequired(new PendingInfo(Delivery.SMS, "(•••) ••••-42")));
        when(service.openChallenge()).thenReturn(challenge);

        initAndWait();

        assertTrue(lastText().contains("SMS"), lastText());
        assertTrue(lastText().contains("(•••) ••••-42"), lastText());
        assertTrue(lastText().contains("Code parameter"), lastText());
    }

    @Test
    void whenAppleReportsNoNumberThenNumberIsOmittedAndSentenceRemains() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenReturn(new AuthResult.CodeRequired(new PendingInfo(Delivery.SMS, null)));
        when(service.openChallenge()).thenReturn(challenge);

        initAndWait();

        assertTrue(lastText().contains("SMS"), lastText());
        assertTrue(lastText().contains("your trusted phone number"), lastText());
    }

    @Test
    void whenReinitializedWhileWaitingThenStatusDoesNotFlap() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        initAndWait();
        clearInvocations(callback);

        initAndWait();

        assertEquals(2, statuses().size());
        assertEquals(UNKNOWN, statuses().get(0));
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, statuses().get(1).getStatusDetail());
        verify(service, never()).submitCode(any(), anyString());
    }

    @Test
    void whenCodeIsBlankThenPendingTextAndNothingIsSent() throws Exception {
        createHandler("secret", "   ");
        requireTwoFa();

        initAndWait();

        assertTrue(lastText().contains("Code parameter"), lastText());
        assertFalse(lastText().contains("new code was sent"), lastText());
        verify(service, never()).submitCode(any(), anyString());
    }

    @Test
    void whenStaleCodeAfterRestartThenItIsNotSentAndTextSaysExpired() throws Exception {
        createHandler("secret", "111111");
        requireTwoFa();

        initAndWait();

        verify(service, never()).submitCode(any(), anyString());
        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
        assertTrue(lastText().contains("expired"), lastText());
        assertTrue(lastText().contains("new code was sent"), lastText());
    }

    @Test
    void whenRejectedCodeIsStillConfiguredThenPendingTextIsShown() throws Exception {
        createHandler("secret", "111111");
        storage.put("AUTH_CODE", "111111");
        requireTwoFa();

        initAndWait();

        assertFalse(lastText().contains("expired"), lastText());
        assertTrue(lastText().contains("Apple device"), lastText());
        verify(service, never()).submitCode(any(), anyString());
    }

    @Test
    void whenPasswordMissingThenConfigurationError() throws Exception {
        createHandler(null, null);

        initAndWait();

        assertEquals(offline(ThingStatusDetail.CONFIGURATION_ERROR, "Apple ID or password is not set!"), lastStatus());
    }

    @Test
    void whenCredentialsInvalidThenUnchangedText() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new SignInException(SignInFailure.INVALID_CREDENTIALS, null));

        initAndWait();

        assertEquals(offline(ThingStatusDetail.CONFIGURATION_ERROR, "Invalid credentials."), lastStatus());
    }

    @Test
    void whenTrustFailsThenUnchangedText() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new SignInException(SignInFailure.TRUST_FAILED, null));

        initAndWait();

        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
        assertTrue(lastText().contains("did not trust this session"), lastText());
        assertTrue(lastText().contains("disable") || lastText().contains("Disable"), lastText());
    }

    @Test
    void whenUnexpectedExceptionThenItsMessageIsTheDescription() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new IllegalArgumentException("boom"));

        initAndWait();

        assertEquals(offline(ThingStatusDetail.CONFIGURATION_ERROR, "boom"), lastStatus());
    }

    @Test
    void whenLoginAnswers500ThenCommunicationErrorAndNoCredentialsError() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new ICloudApiResponseException("https://x", 500, ""));

        initAndWait();

        assertEquals(offline(ThingStatusDetail.COMMUNICATION_ERROR, "iCloud login failed with HTTP status 500"),
                lastStatus());
        assertNotNull(handler.refreshJob, "the next refresh retries the login");
    }

    @Test
    void whenOtherClientErrorThenRejectedTextAndNoRetry() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new ICloudApiResponseException("https://x", 404, ""));

        initAndWait();
        handler.refreshData();

        assertEquals(offline(ThingStatusDetail.CONFIGURATION_ERROR, "iCloud login rejected with HTTP status 404"),
                lastStatus());
        verify(service, times(1)).authenticate();
    }

    @Test
    void whenNetworkFailsThenCommunicationErrorAndRetried() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new IOException("down")).thenReturn(new AuthResult.Authenticated());

        initAndWait();
        assertEquals(offline(ThingStatusDetail.COMMUNICATION_ERROR, "down"), lastStatus());
        handler.refreshData();

        assertEquals(ONLINE, lastStatus());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { "UNSUPPORTED_FLOW|ODP|CONFIGURATION_ERROR|ODP",
            "ACCOUNT_LOCKED||CONFIGURATION_ERROR|iforgot.apple.com", "REPAIR_REQUIRED||CONFIGURATION_ERROR|icloud.com",
            "OPTIONS_UNREADABLE||CONFIGURATION_ERROR|could not be read", "NO_DELIVERY||CONFIGURATION_ERROR|re-enable",
            "REJECTED|403|CONFIGURATION_ERROR|HTTP status 403" })
    void whenSignInIsClassifiedThenStatusHasTheRequiredWords(SignInFailure failure, String detail,
            ThingStatusDetail expected, String word) throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new SignInException(failure, detail));

        initAndWait();

        assertEquals(expected, lastStatus().getStatusDetail());
        assertTrue(lastText().contains(word), lastText());
        handler.refreshData();
        verify(service, times(1)).authenticate();
    }

    @Test
    void whenChallengeCouldNotBeStartedBecauseOfServerErrorThenCommunicationError() throws Exception {
        createHandler("secret", null);
        when(service.authenticate())
                .thenThrow(new SignInException(SignInFailure.CHALLENGE_NOT_STARTED, null, null, true));

        initAndWait();

        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, lastStatus().getStatusDetail());
        assertTrue(
                lastText().toLowerCase(java.util.Locale.ROOT).contains("disable") && lastText().contains("re-enable"),
                lastText());
        handler.refreshData();
        verify(service, times(1)).authenticate();
    }

    @ParameterizedTest
    @CsvSource({ "TOO_MANY_CODES_SENT,Too many 2-FA codes were sent", "CODE_ENTRY_LOCKED,Apple has locked",
            "TOO_MANY_CODES_VALIDATED,Too many 2-FA codes were entered" })
    void whenCodeEntryIsLockedThenStatusNamesReasonWaitAndRetry(LockReason reason, String sentence) throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new SignInException(SignInFailure.CODE_LOCKED, null, reason, false));

        initAndWait();

        assertEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
        assertTrue(lastText().contains(sentence), lastText());
        assertTrue(lastText().contains("Wait"), lastText());
        assertTrue(
                lastText().toLowerCase(java.util.Locale.ROOT).contains("disable") && lastText().contains("re-enable"),
                lastText());
    }

    @Test
    void whenServerErrorDuringRefreshThenNoNewLoginIsTriggered() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenReturn(new AuthResult.Authenticated());
        when(devices.refreshClient()).thenThrow(new ICloudApiResponseException("https://x", 500, ""));

        initAndWait();
        handler.refreshData();

        assertEquals(offline(ThingStatusDetail.COMMUNICATION_ERROR, "iCloud request failed with HTTP status 500"),
                lastStatus());
        verify(service, times(1)).authenticate();
    }

    @Test
    void whenRemovedThenSessionDataAndRememberedCodeAreDeletedButDisposeKeepsThem() throws Exception {
        createHandler("secret", null);
        storage.put(ICloudSession.SESSION_DATA_KEY, "{}");
        storage.put("AUTH_CODE", "123456");
        when(service.authenticate()).thenReturn(new AuthResult.Authenticated());
        initAndWait();

        handler.dispose();
        assertNotNull(storage.get(ICloudSession.SESSION_DATA_KEY));
        assertNotNull(storage.get("AUTH_CODE"));

        handler.handleRemoval();
        assertNull(storage.get(ICloudSession.SESSION_DATA_KEY));
        assertNull(storage.get("AUTH_CODE"));
    }

    @Test
    void whenRemovedBeforeDisposeThenTheServiceStopsStoringTheSession() throws Exception {
        createHandler("secret", null);
        storage.put(ICloudSession.SESSION_DATA_KEY, "{}");
        when(service.authenticate()).thenReturn(new AuthResult.Authenticated());
        initAndWait();

        handler.handleRemoval();

        verify(service).deleteSessionData();
        assertNull(storage.get(ICloudSession.SESSION_DATA_KEY));
    }

    @Test
    void whenDisposedWhileAStatusIsPublishedThenDisposeWaitsForIt() throws Exception {
        createHandler("secret", null);
        when(service.authenticate()).thenThrow(new IOException("down"));
        CountDownLatch publishing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        handler = new ICloudAccountBridgeHandler(bridge, storage) {
            @Override
            ICloudService createICloudService(String appleId, String password) {
                return service;
            }

            // Blocks after the lifecycle check and before the framework call, where dispose() must not run.
            @Override
            @SuppressWarnings("removal")
            protected void updateStatus(ThingStatus status, ThingStatusDetail statusDetail,
                    @Nullable String description) {
                if (status == ThingStatus.OFFLINE) {
                    publishing.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                super.updateStatus(status, statusDetail, description);
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        assertTrue(publishing.await(10, TimeUnit.SECONDS));

        Thread disposing = new Thread(handler::dispose);
        disposing.start();
        awaitTrue(() -> disposing.getState() == Thread.State.BLOCKED);
        release.countDown();
        disposing.join(10_000);

        assertFalse(disposing.isAlive());
    }

    @Test
    void whenRemovedWhileTheServiceIsCreatedThenRemovalWaitsAndDeletesItsSession() throws Exception {
        createHandler("secret", null);
        CountDownLatch creating = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        handler = new ICloudAccountBridgeHandler(bridge, storage) {
            @Override
            ICloudService createICloudService(String appleId, String password) {
                creating.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return service;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        assertTrue(creating.await(10, TimeUnit.SECONDS));

        Thread removal = new Thread(handler::handleRemoval);
        removal.start();
        // creating the service stores session data, so removal must wait for it and then delete it
        awaitTrue(() -> removal.getState() == Thread.State.BLOCKED);
        release.countDown();
        removal.join(10_000);
        waitForInit();

        assertFalse(removal.isAlive());
        verify(service).deleteSessionData();
    }

    @Test
    void whenDisposedWhileTheServiceIsCreatedThenNoServiceOfTheEndedLifecycleStaysOpen() throws Exception {
        createHandler("secret", null);
        CountDownLatch creating = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        handler = new ICloudAccountBridgeHandler(bridge, storage) {
            @Override
            ICloudService createICloudService(String appleId, String password) {
                creating.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return service;
            }
        };
        handler.setCallback(callback);
        handler.initialize();
        assertTrue(creating.await(10, TimeUnit.SECONDS));

        Thread disposing = new Thread(handler::dispose);
        disposing.start();
        // dispose must wait for the creation, then take the new service and close it
        awaitTrue(() -> disposing.getState() == Thread.State.BLOCKED);
        release.countDown();
        disposing.join(10_000);

        assertFalse(disposing.isAlive());
        verify(service).close();
    }

    @Test
    void whenRemovedWhileTheCodeIsStoredThenRemovalWaitsAndTheCodeIsDeleted() throws Exception {
        CountDownLatch storing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Storage<String> blockingStorage = new VolatileStorage<>() {
            @Override
            public @Nullable String put(String key, @Nullable String value) {
                if ("AUTH_CODE".equals(key)) {
                    storing.countDown();
                    try {
                        release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return super.put(key, value);
            }
        };
        createHandler("secret", null);
        handler = new ICloudAccountBridgeHandler(bridge, blockingStorage) {
            @Override
            ICloudService createICloudService(String appleId, String password) {
                return service;
            }
        };
        handler.setCallback(callback);
        requireTwoFa();
        when(service.submitCode(challenge, "123456")).thenReturn(new CodeResult.WrongCode());
        initAndWait();
        handler.handleConfigurationUpdate(Map.of("code", "123456"));
        assertTrue(storing.await(10, TimeUnit.SECONDS));

        Thread removal = new Thread(handler::handleRemoval);
        removal.start();
        awaitTrue(() -> removal.getState() == Thread.State.BLOCKED);
        release.countDown();
        removal.join(10_000);

        assertFalse(removal.isAlive());
        assertNull(blockingStorage.get("AUTH_CODE"));
    }

    @Test
    void whenRemovedWhileACodeIsSubmittedThenTheCodeIsNotStoredAndNoStatusFollows() throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        CountDownLatch inSubmit = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(service.submitCode(challenge, "123456")).thenAnswer(invocation -> {
            inSubmit.countDown();
            release.await(10, TimeUnit.SECONDS);
            return new CodeResult.WrongCode();
        });
        initAndWait();
        handler.handleConfigurationUpdate(Map.of("code", "123456"));
        assertTrue(inSubmit.await(10, TimeUnit.SECONDS));

        handler.handleRemoval();
        release.countDown();
        // findMyDevice takes the lock that the submit task holds, so it returns after the late result was processed
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> handler.findMyDevice("device"));

        assertNull(storage.get("AUTH_CODE"));
        assertEquals(ThingStatus.REMOVED, lastStatus().getStatus());
        verify(service, never()).startNewChallenge();
    }

    @Test
    void whenAChallengeOfTheOldLifecycleOpensAfterReinitializationThenTheNewLifecycleRunsItsOwnLogin()
            throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(service.submitCode(challenge, "123456")).thenReturn(new CodeResult.WrongCode());
        when(service.startNewChallenge()).thenAnswer(invocation -> {
            starting.countDown();
            release.await(10, TimeUnit.SECONDS);
            return DEVICE_PENDING;
        });
        initAndWait();
        handler.handleConfigurationUpdate(Map.of("code", "123456"));
        assertTrue(starting.await(10, TimeUnit.SECONDS));

        handler.dispose();
        when(service.authenticate()).thenReturn(new AuthResult.Authenticated());
        handler.initialize();
        release.countDown();

        // the old task opens its challenge first; the new lifecycle must still sign in
        verify(service, timeout(10_000).times(2)).authenticate();
    }

    @Test
    void whenARejectedSignInOfTheOldLifecycleArrivesAfterReinitializationThenTheNewLifecycleRunsItsOwnLogin()
            throws Exception {
        createHandler("secret", null);
        requireTwoFa();
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(service.submitCode(challenge, "123456")).thenReturn(new CodeResult.WrongCode());
        when(service.startNewChallenge()).thenAnswer(invocation -> {
            starting.countDown();
            release.await(10, TimeUnit.SECONDS);
            throw new SignInException(SignInFailure.INVALID_CREDENTIALS, null);
        });
        initAndWait();
        handler.handleConfigurationUpdate(Map.of("code", "123456"));
        assertTrue(starting.await(10, TimeUnit.SECONDS));

        handler.dispose();
        when(service.authenticate()).thenReturn(new AuthResult.Authenticated());
        handler.initialize();
        release.countDown();

        verify(service, timeout(10_000).times(2)).authenticate();
        verify(devices, timeout(10_000)).refreshClient();
        assertNotEquals(ThingStatusDetail.CONFIGURATION_ERROR, lastStatus().getStatusDetail());
    }
}
