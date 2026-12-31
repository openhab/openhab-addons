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

package org.openhab.binding.tedee.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeApiException;
import org.openhab.binding.tedee.internal.api.TedeeClient;
import org.openhab.binding.tedee.internal.api.TedeeLock;
import org.openhab.binding.tedee.internal.api.TedeePin;
import org.openhab.binding.tedee.internal.configuration.TedeeLockConfiguration;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.State;

import com.google.gson.JsonObject;

/**
 * Tests the action dispatching and PIN creation performed by {@link TedeeLockHandler} and {@link TedeeLockActions}.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
class TedeeLockHandlerTest {

    private static final int DEVICE_ID = 12345;

    private final TedeeTransportProvider provider = mock(TedeeTransportProvider.class);
    private final Thing thing = mock(Thing.class);
    private final TedeeClient pinSession = mock(TedeeClient.class);
    private static final TimeZoneProvider TIME_ZONE_PROVIDER = () -> ZoneId.of("Europe/Berlin");

    private final TedeeLockHandler handler = new TedeeLockHandler(thing, TIME_ZONE_PROVIDER);
    private @Nullable TedeeLockHandler startedHandler;

    /**
     * Verifies that the {@code UNLOCK} action invokes the unlock operation.
     *
     * @throws TedeeApiException if the action execution fails
     */
    @Test
    void shouldUseUnlock() throws TedeeApiException {
        handler.executeAction(provider, DEVICE_ID, "UNLOCK");

        verify(provider).unlock(DEVICE_ID);
    }

    /**
     * Verifies that the {@code UNLOCK_OR_PULL} action invokes the unlock-or-pull operation.
     *
     * @throws TedeeApiException if the action execution fails
     */
    @Test
    void shouldUseUnlockOrPull() throws TedeeApiException {
        handler.executeAction(provider, DEVICE_ID, "UNLOCK_OR_PULL");

        verify(provider).unlockOrPull(DEVICE_ID);
    }

    /**
     * Verifies that the {@code UNLOCK_NO_PULL} action invokes the unlock-without-pull operation.
     *
     * @throws TedeeApiException if the action execution fails
     */
    @Test
    void shouldUseUnlockWithoutPull() throws TedeeApiException {
        handler.executeAction(provider, DEVICE_ID, "UNLOCK_NO_PULL");

        verify(provider).unlockWithoutPull(DEVICE_ID);
    }

    /**
     * Verifies that the {@code PULL} action invokes the pull operation.
     *
     * @throws TedeeApiException if the action execution fails
     */
    @Test
    void shouldUsePull() throws TedeeApiException {
        handler.executeAction(provider, DEVICE_ID, "PULL");

        verify(provider).pull(DEVICE_ID);
    }

    /**
     * Verifies that the {@code LOCK} action invokes the lock operation.
     *
     * @throws TedeeApiException if the action execution fails
     */
    @Test
    void shouldUseLock() throws TedeeApiException {
        handler.executeAction(provider, DEVICE_ID, "LOCK");

        verify(provider).lock(DEVICE_ID);
    }

    /**
     * Verifies that an unsupported action does not invoke any provider operation.
     *
     * @throws TedeeApiException if the action execution fails
     */
    @Test
    void shouldIgnoreUnsupportedAction() throws TedeeApiException {
        handler.executeAction(provider, DEVICE_ID, "INVALID");

        verifyNoInteractions(provider);
    }

    @Test
    void shouldNotExecuteQueuedActionAfterDispose() throws Exception {
        TedeeBridgeHandler oldProvider = mock(TedeeBridgeHandler.class);
        TedeeBridgeHandler newProvider = mock(TedeeBridgeHandler.class);
        AtomicReference<TedeeBridgeHandler> currentProvider = new AtomicReference<>(oldProvider);
        Bridge bridge = mock(Bridge.class);
        ChannelUID channel = mock(ChannelUID.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = mock(ThingUID.class);
        TedeeLockConfiguration configuration = configuration(123);
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration);
        CountDownLatch initialPollStarted = new CountDownLatch(1);
        CountDownLatch initialPollFinished = new CountDownLatch(1);
        CountDownLatch readinessStarted = new CountDownLatch(1);
        CountDownLatch releaseReadiness = new CountDownLatch(1);
        CountDownLatch readinessReturned = new CountDownLatch(1);

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenAnswer(invocation -> currentProvider.get());
        when(channel.getId()).thenReturn(TedeeBindingConstants.C_ACTION);
        testHandler.setCallback(callback);
        when(oldProvider.ready()).thenAnswer(invocation -> {
            initialPollStarted.countDown();
            try {
                return false;
            } finally {
                initialPollFinished.countDown();
            }
        });
        testHandler.initialize();
        assertTrue(initialPollStarted.await(5, TimeUnit.SECONDS));
        assertTrue(initialPollFinished.await(5, TimeUnit.SECONDS));

        reset(oldProvider);
        TedeeClient oldSession = mock(TedeeClient.class);
        when(oldProvider.session()).thenReturn(oldSession);
        lenient().when(oldProvider.isCurrentSession(oldSession)).thenReturn(true);
        when(oldProvider.ready()).thenAnswer(invocation -> {
            readinessStarted.countDown();
            try {
                releaseReadiness.await(5, TimeUnit.SECONDS);
            } finally {
                readinessReturned.countDown();
            }
            return true;
        });
        testHandler.handleCommand(channel, new StringType("UNLOCK"));

        assertTrue(readinessStarted.await(5, TimeUnit.SECONDS));

        testHandler.dispose();
        configuration.deviceId = 456;
        currentProvider.set(newProvider);
        testHandler.initialize();
        releaseReadiness.countDown();
        assertTrue(readinessReturned.await(5, TimeUnit.SECONDS));

        verify(oldSession, never()).unlock(anyInt());
        verify(oldProvider, never()).unlock(anyInt());
        verify(newProvider, never()).unlock(anyInt());
        testHandler.dispose();
    }

    @Test
    void shouldExecuteQueuedActionForDeviceCapturedWhenCommandWasAccepted() throws Exception {
        TedeeBridgeHandler commandProvider = mock(TedeeBridgeHandler.class);
        CountDownLatch readinessStarted = new CountDownLatch(1);
        CountDownLatch releaseReadiness = new CountDownLatch(1);
        CountDownLatch actionExecuted = new CountDownLatch(1);
        Bridge bridge = mock(Bridge.class);
        ChannelUID channel = mock(ChannelUID.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = mock(ThingUID.class);
        TedeeLockConfiguration configuration = configuration(123);
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration);
        CountDownLatch initialPollStarted = new CountDownLatch(1);
        CountDownLatch initialPollFinished = new CountDownLatch(1);

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(commandProvider);
        when(channel.getId()).thenReturn(TedeeBindingConstants.C_ACTION);
        testHandler.setCallback(callback);
        when(commandProvider.ready()).thenAnswer(invocation -> {
            initialPollStarted.countDown();
            try {
                return false;
            } finally {
                initialPollFinished.countDown();
            }
        });
        testHandler.initialize();
        assertTrue(initialPollStarted.await(5, TimeUnit.SECONDS));
        assertTrue(initialPollFinished.await(5, TimeUnit.SECONDS));

        reset(commandProvider);
        TedeeClient commandSession = mock(TedeeClient.class);
        when(commandProvider.session()).thenReturn(commandSession);
        when(commandProvider.isCurrentSession(commandSession)).thenReturn(true);
        when(commandProvider.ready()).thenAnswer(invocation -> {
            readinessStarted.countDown();
            releaseReadiness.await(5, TimeUnit.SECONDS);
            return true;
        });
        doAnswer(invocation -> {
            actionExecuted.countDown();
            return null;
        }).when(commandSession).unlock(123);
        // The action schedules follow-up refreshes; a real transport returns the lock or throws, never null.
        TedeeLock refreshedLock = new TedeeLock();
        refreshedLock.id = 123;
        lenient().when(commandProvider.getLock(123)).thenReturn(refreshedLock);

        testHandler.handleCommand(channel, new StringType("UNLOCK"));

        assertTrue(readinessStarted.await(5, TimeUnit.SECONDS));
        configuration.deviceId = 456;
        releaseReadiness.countDown();

        assertTrue(actionExecuted.await(5, TimeUnit.SECONDS));
        verify(commandSession).unlock(123);
        verify(commandSession, never()).unlock(456);
        verify(commandProvider, never()).unlock(anyInt());
        testHandler.dispose();
    }

    @Test
    void shouldNotExecuteActionForPreviousDeviceWhenReconfiguredDuringTransportLookup() throws Exception {
        TedeeBridgeHandler commandProvider = mock(TedeeBridgeHandler.class);
        TedeeClient session = mock(TedeeClient.class);
        Bridge bridge = mock(Bridge.class);
        ChannelUID channel = mock(ChannelUID.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = mock(ThingUID.class);
        TedeeLockConfiguration configuration = configuration(123);
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration);
        AtomicBoolean reconfigureOnLookup = new AtomicBoolean();
        CountDownLatch initialPollFinished = new CountDownLatch(1);
        TedeeLock refreshedLock = new TedeeLock();
        refreshedLock.id = 456;

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenAnswer(invocation -> {
            if (reconfigureOnLookup.getAndSet(false)) {
                testHandler.dispose();
                configuration.deviceId = 456;
                testHandler.initialize();
            }
            return commandProvider;
        });
        when(channel.getId()).thenReturn(TedeeBindingConstants.C_ACTION);
        when(commandProvider.session()).thenReturn(session);
        lenient().when(commandProvider.isCurrentSession(session)).thenReturn(true);
        // The initial poll sees an offline bridge; afterwards the bridge is ready, so only the lifecycle checks can
        // stop the action.
        when(commandProvider.ready()).thenAnswer(invocation -> {
            initialPollFinished.countDown();
            return false;
        }).thenReturn(true);
        lenient().when(commandProvider.getLock(456)).thenReturn(refreshedLock);
        testHandler.setCallback(callback);
        testHandler.initialize();
        assertTrue(initialPollFinished.await(5, TimeUnit.SECONDS));

        reconfigureOnLookup.set(true);
        testHandler.handleCommand(channel, new StringType("UNLOCK"));

        verify(session, after(1000).never()).unlock(anyInt());
        verify(commandProvider, never()).unlock(anyInt());
        testHandler.dispose();
    }

    @Test
    void shouldNotExecuteQueuedActionThroughReplacedBridgeSession() throws Exception {
        TedeeBridgeHandler commandProvider = mock(TedeeBridgeHandler.class);
        TedeeClient oldSession = mock(TedeeClient.class);
        Bridge bridge = mock(Bridge.class);
        ChannelUID channel = mock(ChannelUID.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = mock(ThingUID.class);
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration(123));
        CountDownLatch sessionChecked = new CountDownLatch(1);

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(commandProvider);
        when(channel.getId()).thenReturn(TedeeBindingConstants.C_ACTION);
        testHandler.setCallback(callback);
        when(commandProvider.session()).thenReturn(oldSession);
        when(commandProvider.ready()).thenReturn(true);
        // The bridge was initialized again after the command was accepted.
        when(commandProvider.isCurrentSession(oldSession)).thenAnswer(invocation -> {
            sessionChecked.countDown();
            return false;
        });

        testHandler.handleCommand(channel, new StringType("UNLOCK"));

        assertTrue(sessionChecked.await(5, TimeUnit.SECONDS));
        verify(oldSession, after(1000).never()).unlock(anyInt());
        verify(commandProvider, never()).unlock(anyInt());
        testHandler.dispose();
    }

    @Test
    void shouldDiscardRefreshResultAfterReinitialization() throws Exception {
        TedeeBridgeHandler oldProvider = mock(TedeeBridgeHandler.class);
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = mock(ThingUID.class);
        TedeeLockConfiguration configuration = configuration(123);
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration);
        CountDownLatch refreshStarted = new CountDownLatch(1);
        CountDownLatch releaseRefresh = new CountDownLatch(1);
        CountDownLatch refreshFinished = new CountDownLatch(1);
        TedeeLock lock = new TedeeLock();
        lock.id = 123;
        lock.state = 6;
        lock.isConnected = 1;

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(oldProvider);
        testHandler.setCallback(callback);
        when(oldProvider.ready()).thenReturn(true, false);
        when(oldProvider.getLock(anyInt())).thenAnswer(invocation -> {
            refreshStarted.countDown();
            try {
                releaseRefresh.await(5, TimeUnit.SECONDS);
                return lock;
            } finally {
                refreshFinished.countDown();
            }
        });
        testHandler.initialize();
        assertTrue(refreshStarted.await(5, TimeUnit.SECONDS));

        testHandler.dispose();
        configuration.deviceId = 456;
        testHandler.initialize();
        releaseRefresh.countDown();
        assertTrue(refreshFinished.await(5, TimeUnit.SECONDS));

        assertTrue(testHandler.stateUpdates == 0);
        assertTrue(testHandler.propertyUpdates == 0);
        assertTrue(testHandler.onlineUpdates == 0);
        testHandler.dispose();
    }

    @Test
    void shouldDiscardRefreshResultForDifferentDevice() throws Exception {
        TedeeBridgeHandler provider = mock(TedeeBridgeHandler.class);
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = mock(ThingUID.class);
        TedeeLockConfiguration configuration = configuration(123);
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration);
        CountDownLatch refreshFinished = new CountDownLatch(1);
        TedeeLock lock = new TedeeLock();
        lock.id = 456;
        lock.state = 6;

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(provider);
        testHandler.setCallback(callback);
        when(provider.ready()).thenReturn(true);
        when(provider.getLock(123)).thenAnswer(invocation -> {
            refreshFinished.countDown();
            return lock;
        });

        testHandler.initialize();
        assertTrue(refreshFinished.await(5, TimeUnit.SECONDS));

        assertTrue(testHandler.stateUpdates == 0);
        assertTrue(testHandler.propertyUpdates == 0);
        assertTrue(testHandler.onlineUpdates == 0);
        testHandler.dispose();
    }

    @Test
    void shouldCreatePinAndPublishResult() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        ArgumentCaptor<JsonObject> request = ArgumentCaptor.forClass(JsonObject.class);

        String result = testHandler.createPin("827364", "Cleaner", null, null, null, null, null);

        assertEquals(TedeeLockHandler.PIN_CREATED, result);
        assertEquals(new StringType(TedeeLockHandler.PIN_CREATED),
                testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        verify(pinSession).createPin(anyInt(), request.capture());
        JsonObject expected = new JsonObject();
        expected.addProperty("pin", "827364");
        expected.addProperty("alias", "Cleaner");
        assertEquals(expected, request.getValue());
        testHandler.dispose();
    }

    @Test
    void shouldConvertAccessWindowForLocalBridge() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        ArgumentCaptor<JsonObject> request = ArgumentCaptor.forClass(JsonObject.class);

        testHandler.createPin("12345", "", "2025-05-28T02:00", "", "08:00", "16:00", "1,2,5");

        verify(pinSession).createPin(anyInt(), request.capture());
        JsonObject sent = request.getValue();
        assertEquals(1748390400L, sent.get("startDate").getAsLong());
        assertFalse(sent.has("endDate"));
        assertEquals(28800, sent.get("dayStartTime").getAsInt());
        assertEquals(57600, sent.get("dayEndTime").getAsInt());
        assertEquals(0b0010011, sent.get("weekDays").getAsInt());
        testHandler.dispose();
    }

    @Test
    void shouldApplyCloudRulesWhenLockUsesCloudBridge() throws Exception {
        TedeeCloudBridgeHandler pinProvider = mock(TedeeCloudBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);

        String result = testHandler.createPin("918273", null, null, null, null, null, null);

        assertEquals("ERROR: invalid PIN request: an alias is required by the Tedee Cloud API", result);
        assertEquals(new StringType(result), testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        verify(pinSession, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldApplyLocalRulesWhenLockUsesLocalBridge() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);

        String result = testHandler.createPin("918273", null, "2040-01-01T00:00:00Z", null, null, null, null);

        assertEquals("ERROR: invalid PIN request: startDate must be between 1970 and 2038 for the Tedee Bridge API",
                result);
        verify(pinSession, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldRejectInvalidPinRequestWithoutQuotingThePin() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);

        String missingPin = testHandler.createPin(null, "Cleaner", null, null, null, null, null);
        String invalidWeekdays = testHandler.createPin("918273", "Cleaner", null, null, null, null, "mon");

        assertEquals("ERROR: invalid PIN request: the PIN must contain 5 to 8 digits", missingPin);
        assertEquals("ERROR: invalid PIN request: weekdays must be day numbers from 1 to 7", invalidWeekdays);
        assertFalse(invalidWeekdays.contains("918273"));
        verify(pinSession, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldReportApiErrorOfPinCreation() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        doThrow(new TedeeApiException("PIN already exists", 409)).when(pinSession).createPin(anyInt(), any());

        String result = testHandler.createPin("918273", "Cleaner", null, null, null, null, null);

        assertEquals("ERROR: PIN already exists", result);
        assertEquals(new StringType(result), testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        testHandler.dispose();
    }

    @Test
    void shouldNotCreatePinWhileBridgeIsOffline() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        when(pinProvider.session()).thenReturn(null);

        String result = testHandler.createPin("918273", "Cleaner", null, null, null, null, null);

        assertEquals("ERROR: the Tedee bridge is offline", result);
        verify(pinSession, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldNotCreatePinWhenLockIsReconfiguredBeforeDispatch() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        when(pinProvider.session()).thenAnswer(invocation -> {
            testHandler.dispose();
            return pinSession;
        });

        String result = testHandler.createPin("918273", "Cleaner", null, null, null, null, null);

        assertEquals(TedeeLockHandler.PIN_LOCK_RECONFIGURED, result);
        verify(pinSession, never()).createPin(anyInt(), any());
        assertNull(testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
    }

    @Test
    void shouldNotCreatePinWhenBridgeIsReconfiguredBeforeDispatch() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        when(pinProvider.isCurrentSession(pinSession)).thenReturn(false);

        String result = testHandler.createPin("918273", "Cleaner", null, null, null, null, null);

        assertEquals(TedeeLockHandler.PIN_BRIDGE_RECONFIGURED, result);
        assertEquals(new StringType(result), testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        verify(pinSession, never()).createPin(anyInt(), any());
        verify(pinProvider, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldNotCreatePinAfterDispose() throws Exception {
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration(DEVICE_ID));
        testHandler.dispose();

        String result = testHandler.createPin("918273", "Cleaner", null, null, null, null, null);

        assertEquals("ERROR: the lock handler is not initialized", result);
        verify(pinSession, never()).createPin(anyInt(), any());
        assertNull(testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
    }

    @Test
    void shouldDelegatePinCreationFromThingAction() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        TedeeLockActions actions = new TedeeLockActions();
        actions.setThingHandler(testHandler);

        assertEquals(TedeeLockHandler.PIN_CREATED, actions.createPin("918273", "Cleaner"));
        // The static overloads are the entry points of Rules DSL, where getActions returns ThingActions.
        assertEquals(TedeeLockHandler.PIN_CREATED, TedeeLockActions.createPin(actions, "918273", "Cleaner"));
        assertEquals(TedeeLockHandler.PIN_CREATED,
                TedeeLockActions.createPin(actions, "918273", "Cleaner", null, null, "08:00", "18:00", "1,2,3,4,5"));
        verify(pinSession, times(3)).createPin(anyInt(), any());
        testHandler.dispose();

        actions.setThingHandler(null);
        assertEquals("ERROR: the lock handler is not available", actions.createPin("918273", "Cleaner"));
    }

    @Test
    void shouldApplyUnlockModeToLockChannelOnly() throws Exception {
        TedeeLockConfiguration configuration = configuration(DEVICE_ID);
        TestableTedeeLockHandler testHandler = initializedHandler(configuration);
        ChannelUID channel = new ChannelUID(new ThingUID(TedeeBindingConstants.LOCK, "bridge", "lock"),
                TedeeBindingConstants.C_LOCK);

        testHandler.handleCommand(channel, OnOffType.OFF);
        verify(pinSession, timeout(5000)).unlock(DEVICE_ID);

        configuration.unlockMode = TedeeBindingConstants.ACTION_UNLOCK_NO_PULL;
        testHandler.handleCommand(channel, OnOffType.OFF);
        verify(pinSession, timeout(5000)).unlockWithoutPull(DEVICE_ID);

        configuration.unlockMode = TedeeBindingConstants.ACTION_UNLOCK_OR_PULL;
        testHandler.handleCommand(channel, OnOffType.OFF);
        verify(pinSession, timeout(5000)).unlockOrPull(DEVICE_ID);

        testHandler.handleCommand(channel, OnOffType.ON);
        verify(pinSession, timeout(5000)).lock(DEVICE_ID);
        testHandler.handleCommand(new ChannelUID(channel.getThingUID(), TedeeBindingConstants.C_ACTION),
                new StringType(TedeeBindingConstants.ACTION_UNLOCK));
        verify(pinSession, timeout(5000).times(2)).unlock(DEVICE_ID);
        verifyNoMoreInteractions(pinSession);
    }

    /** Creates a handler that finished its first poll, so that no background task uses the mocks unexpectedly. */
    private TestableTedeeLockHandler initializedHandler(TedeeLockConfiguration configuration) throws Exception {
        TedeeBridgeHandler bridgeHandler = mock(TedeeBridgeHandler.class);
        CountDownLatch initialPollFinished = new CountDownLatch(1);
        TedeeLock lock = new TedeeLock();
        lock.id = configuration.deviceId;
        lenient().when(bridgeHandler.getLock(configuration.deviceId)).thenReturn(lock);
        when(bridgeHandler.ready()).thenAnswer(invocation -> {
            initialPollFinished.countDown();
            return true;
        });
        TestableTedeeLockHandler testHandler = pinTestHandler(bridgeHandler, configuration);
        startedHandler = testHandler;
        testHandler.initialize();
        assertTrue(initialPollFinished.await(5, TimeUnit.SECONDS));
        return testHandler;
    }

    @AfterEach
    void disposeStartedHandler() {
        TedeeLockHandler started = startedHandler;
        if (started != null) {
            started.dispose();
        }
    }

    @Test
    void shouldListAndDeletePinsFromThingAction() throws Exception {
        TestableTedeeLockHandler testHandler = initializedHandler(configuration(DEVICE_ID));
        TedeeLockActions actions = new TedeeLockActions();
        actions.setThingHandler(testHandler);
        when(pinSession.getPins(DEVICE_ID)).thenReturn(List.of(new TedeePin(1, "Cleaner"), new TedeePin(7, "Guest")))
                .thenReturn(List.of());

        assertEquals("1: Cleaner, 7: Guest", actions.listPins());
        assertEquals(TedeeLockHandler.NO_PINS, TedeeLockActions.listPins(actions));
        assertEquals(TedeeLockHandler.PIN_DELETED, actions.deletePin(7));
        assertEquals(TedeeLockHandler.PIN_DELETED, TedeeLockActions.deletePin(actions, 1));
        verify(pinSession).deletePin(DEVICE_ID, 7);
        verify(pinSession).deletePin(DEVICE_ID, 1);
        testHandler.dispose();
    }

    @Test
    void shouldReportFailedPinListAndDeletion() throws Exception {
        TestableTedeeLockHandler testHandler = initializedHandler(configuration(DEVICE_ID));
        when(pinSession.getPins(DEVICE_ID)).thenThrow(new TedeeApiException("busy", 409));
        doThrow(new TedeeApiException("not found", 404)).when(pinSession).deletePin(DEVICE_ID, 7);

        assertEquals("ERROR: busy", testHandler.listPins());
        assertEquals("ERROR: not found", testHandler.deletePin(7));
        assertEquals(TedeeLockHandler.PIN_ID_INVALID, testHandler.deletePin(null));
        assertEquals(TedeeLockHandler.PIN_ID_INVALID, testHandler.deletePin(-1));
        testHandler.dispose();
        assertEquals(TedeeLockHandler.PIN_TARGET_OFFLINE, testHandler.listPins());
        assertEquals(TedeeLockHandler.PIN_TARGET_OFFLINE, testHandler.deletePin(7));
        verify(pinSession).getPins(anyInt());
        verify(pinSession).deletePin(anyInt(), anyInt());
    }

    @Test
    void shouldNotDeletePinWhenReconfiguredBeforeDispatch() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        when(pinProvider.isCurrentSession(pinSession)).thenReturn(false);

        assertEquals(TedeeLockHandler.PIN_TARGET_CHANGED, testHandler.deletePin(7));

        when(pinProvider.session()).thenAnswer(invocation -> {
            testHandler.dispose();
            return pinSession;
        });
        assertEquals(TedeeLockHandler.PIN_TARGET_CHANGED, testHandler.deletePin(7));
        verify(pinSession, never()).deletePin(anyInt(), anyInt());
    }

    @Test
    void shouldDiscardPinListWhenLockIsReconfiguredWhileReading() throws Exception {
        TestableTedeeLockHandler testHandler = initializedHandler(configuration(DEVICE_ID));
        when(pinSession.getPins(DEVICE_ID)).thenAnswer(invocation -> {
            testHandler.dispose();
            return List.of(new TedeePin(1, "Cleaner"));
        });

        assertEquals(TedeeLockHandler.PIN_TARGET_CHANGED, testHandler.listPins());
    }

    @Test
    void shouldCreatePinWithAccessWindowAndRejectUnusableLimits() throws Exception {
        TestableTedeeLockHandler testHandler = pinTestHandler(mock(TedeeBridgeHandler.class));
        TedeeLockActions actions = new TedeeLockActions();
        actions.setThingHandler(testHandler);
        ArgumentCaptor<JsonObject> request = ArgumentCaptor.forClass(JsonObject.class);

        assertEquals(TedeeLockHandler.PIN_CREATED,
                actions.createPin("918273", "Cleaner", "2025-05-28T02:00", " ", "08:00", null, "1,2,5"));

        verify(pinSession).createPin(anyInt(), request.capture());
        JsonObject sent = request.getValue();
        assertEquals(1748390400L, sent.get("startDate").getAsLong());
        assertFalse(sent.has("endDate"));
        assertEquals(28800, sent.get("dayStartTime").getAsInt());
        assertFalse(sent.has("dayEndTime"));
        // An unusable limit must be reported instead of creating a PIN without it.
        assertEquals("ERROR: invalid PIN request: startDate must be an ISO-8601 date-time such as 2026-01-01T08:00",
                actions.createPin("918273", "Cleaner", "28.05.2025", null, null, null, null));
        assertEquals("ERROR: invalid PIN request: endDate must be an ISO-8601 date-time such as 2026-01-01T08:00",
                actions.createPin("918273", "Cleaner", null, "2025-05-28", null, null, null));
        assertEquals("ERROR: invalid PIN request: dayStartTime must be a time of day such as 08:00",
                actions.createPin("918273", "Cleaner", null, null, "8:00", null, null));
        verify(pinSession).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldConvertWeekdayListsToBitmask() {
        assertEquals(0b0010011, TedeeLockHandler.weekdaysMask("1,2,5"));
        assertEquals(0b1000101, TedeeLockHandler.weekdaysMask(" 1, 3 ,7 "));
        assertEquals(0b1111111, TedeeLockHandler.weekdaysMask("1,2,3,4,5,6,7"));
        assertThrows(IllegalArgumentException.class, () -> TedeeLockHandler.weekdaysMask("0"));
        assertThrows(IllegalArgumentException.class, () -> TedeeLockHandler.weekdaysMask("8"));
        assertThrows(IllegalArgumentException.class, () -> TedeeLockHandler.weekdaysMask("mon,tue"));
        assertThrows(IllegalArgumentException.class, () -> TedeeLockHandler.weekdaysMask("1,,2"));
        assertThrows(IllegalArgumentException.class, () -> TedeeLockHandler.weekdaysMask("127"));
    }

    private <P extends BridgeHandler & TedeeTransportProvider> TestableTedeeLockHandler pinTestHandler(P pinProvider) {
        return pinTestHandler(pinProvider, configuration(DEVICE_ID));
    }

    private <P extends BridgeHandler & TedeeTransportProvider> TestableTedeeLockHandler pinTestHandler(P pinProvider,
            TedeeLockConfiguration configuration) {
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = new ThingUID(TedeeBindingConstants.BRIDGE, "bridge");
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration);

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(pinProvider);
        when(pinProvider.session()).thenReturn(pinSession);
        lenient().when(pinProvider.isCurrentSession(pinSession)).thenReturn(true);
        lenient().when(thing.getUID()).thenReturn(new ThingUID(TedeeBindingConstants.LOCK, "bridge", "lock"));
        testHandler.setCallback(callback);
        return testHandler;
    }

    private static TedeeLockConfiguration configuration(int deviceId) {
        TedeeLockConfiguration configuration = new TedeeLockConfiguration();
        configuration.deviceId = deviceId;
        return configuration;
    }

    private static final class TestableTedeeLockHandler extends TedeeLockHandler {
        private final TedeeLockConfiguration configuration;
        private int stateUpdates;
        private int propertyUpdates;
        private int onlineUpdates;
        private final Map<String, State> states = new ConcurrentHashMap<>();

        TestableTedeeLockHandler(Thing thing, TedeeLockConfiguration configuration) {
            super(thing, TIME_ZONE_PROVIDER);
            this.configuration = configuration;
        }

        @Override
        protected <T> T getConfigAs(Class<T> configClass) {
            return configClass.cast(configuration);
        }

        @Override
        protected void updateState(ChannelUID channelUID, State state) {
            stateUpdates++;
            states.put(channelUID.getId(), state);
        }

        @Override
        public void updateThing(Thing thing) {
            propertyUpdates++;
        }

        @Override
        protected void updateStatus(ThingStatus status, ThingStatusDetail detail) {
        }

        @Override
        protected void updateStatus(ThingStatus status) {
            if (status == ThingStatus.ONLINE) {
                onlineUpdates++;
            }
        }
    }
}
