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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeApiException;
import org.openhab.binding.tedee.internal.api.TedeeLock;
import org.openhab.binding.tedee.internal.configuration.TedeeLockConfiguration;
import org.openhab.core.i18n.TimeZoneProvider;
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
 * Tests the action dispatching performed by {@link TedeeLockHandler}.
 *
 * @author Alexander Goll - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
class TedeeLockHandlerTest {

    private static final int DEVICE_ID = 12345;

    private final TedeeTransportProvider provider = mock(TedeeTransportProvider.class);
    private final Thing thing = mock(Thing.class);
    private static final TimeZoneProvider TIME_ZONE_PROVIDER = () -> ZoneId.of("Europe/Berlin");

    private final TedeeLockHandler handler = new TedeeLockHandler(thing, TIME_ZONE_PROVIDER);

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
        when(oldProvider.ready()).thenReturn(true).thenAnswer(invocation -> {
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

        verify(oldProvider, never()).unlock(123);
        verify(oldProvider, never()).unlock(456);
        verify(newProvider, never()).unlock(123);
        verify(newProvider, never()).unlock(456);
        testHandler.dispose();
    }

    @Test
    void shouldNotExecuteQueuedPinCreationAfterDispose() throws Exception {
        TedeeBridgeHandler commandProvider = mock(TedeeBridgeHandler.class);
        Bridge bridge = mock(Bridge.class);
        ChannelUID channel = mock(ChannelUID.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = mock(ThingUID.class);
        TedeeLockConfiguration configuration = configuration(123);
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration);
        CountDownLatch readinessStarted = new CountDownLatch(1);
        CountDownLatch releaseReadiness = new CountDownLatch(1);
        CountDownLatch readinessReturned = new CountDownLatch(1);
        CountDownLatch initialPollFinished = new CountDownLatch(1);

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(commandProvider);
        when(channel.getId()).thenReturn(TedeeBindingConstants.C_PIN_COMMAND);
        testHandler.setCallback(callback);
        when(commandProvider.ready()).thenAnswer(invocation -> {
            initialPollFinished.countDown();
            return false;
        });
        testHandler.initialize();
        // The first poll runs asynchronously; it must not see the readiness answer configured below.
        assertTrue(initialPollFinished.await(5, TimeUnit.SECONDS));

        reset(commandProvider);
        when(commandProvider.ready()).thenAnswer(invocation -> {
            readinessStarted.countDown();
            try {
                releaseReadiness.await(5, TimeUnit.SECONDS);
            } finally {
                readinessReturned.countDown();
            }
            return true;
        });
        testHandler.handleCommand(channel, new StringType("{\"pin\":\"12345\"}"));

        assertTrue(readinessStarted.await(5, TimeUnit.SECONDS));
        testHandler.dispose();
        releaseReadiness.countDown();
        assertTrue(readinessReturned.await(5, TimeUnit.SECONDS));

        verify(commandProvider, never()).createPin(anyInt(), any());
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
        when(commandProvider.ready()).thenReturn(true).thenAnswer(invocation -> {
            readinessStarted.countDown();
            releaseReadiness.await(5, TimeUnit.SECONDS);
            return true;
        });
        doAnswer(invocation -> {
            actionExecuted.countDown();
            return null;
        }).when(commandProvider).unlock(123);
        // The action schedules follow-up refreshes; a real transport returns the lock or throws, never null.
        TedeeLock refreshedLock = new TedeeLock();
        refreshedLock.id = 123;
        lenient().when(commandProvider.getLock(123)).thenReturn(refreshedLock);

        testHandler.handleCommand(channel, new StringType("UNLOCK"));

        assertTrue(readinessStarted.await(5, TimeUnit.SECONDS));
        configuration.deviceId = 456;
        releaseReadiness.countDown();

        assertTrue(actionExecuted.await(5, TimeUnit.SECONDS));
        verify(commandProvider).unlock(123);
        verify(commandProvider, never()).unlock(456);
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
    void shouldRejectPinRequestWithUnsupportedField() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_COMMAND),
                new StringType("{\"pin\":\"12345\",\"accessLevel\":2}"));

        assertEquals(new StringType("ERROR: invalid PIN request: unsupported field accessLevel"),
                testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        verify(pinProvider, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldRejectPinRequestWithNumericWeekdays() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_COMMAND),
                new StringType("{\"pin\":\"12345\",\"weekDays\":127}"));

        assertEquals(new StringType("ERROR: invalid PIN request: weekDays must be a list of day numbers from 1 to 7"),
                testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        verify(pinProvider, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldForwardOnlyAllowedPinRequestFields() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        ArgumentCaptor<JsonObject> request = ArgumentCaptor.forClass(JsonObject.class);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_COMMAND), new StringType(
                "{\"action\":\"create\",\"pin\":\"827364\",\"alias\":\"Cleaner\",\"startDate\":null,\"weekDays\":\"1,2,3,4,5,6,7\"}"));

        verify(pinProvider, timeout(5000)).createPin(anyInt(), request.capture());
        JsonObject expected = new JsonObject();
        expected.addProperty("pin", "827364");
        expected.addProperty("alias", "Cleaner");
        expected.addProperty("weekDays", 127);
        assertEquals(expected, request.getValue());
        testHandler.dispose();
    }

    @Test
    void shouldNotReusePinInputForSecondCreateCommand() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        ChannelUID pinCommand = channel(TedeeBindingConstants.C_PIN_COMMAND);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN), new StringType("12345"));
        testHandler.handleCommand(pinCommand, new StringType("CREATE"));
        verify(pinProvider, timeout(5000)).createPin(anyInt(), any());

        testHandler.handleCommand(pinCommand, new StringType("CREATE"));

        assertEquals(new StringType("ERROR: invalid PIN request: the PIN must contain 5 to 8 digits"),
                testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        verify(pinProvider).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldIgnoreUnsupportedPinCommand() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        ChannelUID pinCommand = channel(TedeeBindingConstants.C_PIN_COMMAND);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN), new StringType("12345"));
        testHandler.handleCommand(pinCommand, new StringType("CRAETE"));
        testHandler.handleCommand(pinCommand, new StringType("DELETE"));
        testHandler.handleCommand(pinCommand, new StringType(""));

        verify(pinProvider, after(1000).never()).createPin(anyInt(), any());
        assertNull(testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));

        // A dropped command does not consume the staged PIN.
        testHandler.handleCommand(pinCommand, new StringType(" create "));
        verify(pinProvider, timeout(5000)).createPin(anyInt(), any());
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

    @Test
    void shouldSendWeekdayChannelListAsBitmask() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        ArgumentCaptor<JsonObject> request = ArgumentCaptor.forClass(JsonObject.class);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN), new StringType("12345"));
        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_WEEKDAYS), new StringType("1,2,5"));
        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_COMMAND), new StringType("CREATE"));

        verify(pinProvider, timeout(5000)).createPin(anyInt(), request.capture());
        assertEquals(0b0010011, request.getValue().get("weekDays").getAsInt());
        testHandler.dispose();
    }

    @Test
    void shouldConvertStagedAccessWindowForLocalBridge() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        ArgumentCaptor<JsonObject> request = ArgumentCaptor.forClass(JsonObject.class);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN), new StringType("12345"));
        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_START_DATE), new StringType("2025-05-28T02:00"));
        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_DAY_START_TIME), new StringType("08:00"));
        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_DAY_END_TIME), new StringType("16:00"));
        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_COMMAND), new StringType("CREATE"));

        verify(pinProvider, timeout(5000)).createPin(anyInt(), request.capture());
        assertEquals(1748390400L, request.getValue().get("startDate").getAsLong());
        assertEquals(28800, request.getValue().get("dayStartTime").getAsInt());
        assertEquals(57600, request.getValue().get("dayEndTime").getAsInt());
        testHandler.dispose();
    }

    @Test
    void shouldConvertWeekdayListInJsonRequest() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);
        ArgumentCaptor<JsonObject> request = ArgumentCaptor.forClass(JsonObject.class);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_COMMAND),
                new StringType("{\"pin\":\"12345\",\"weekDays\":\"1,2,5\"}"));

        verify(pinProvider, timeout(5000)).createPin(anyInt(), request.capture());
        assertEquals(0b0010011, request.getValue().get("weekDays").getAsInt());
        testHandler.dispose();
    }

    @Test
    void shouldApplyCloudRulesWhenLockUsesCloudBridge() throws Exception {
        TedeeCloudBridgeHandler pinProvider = mock(TedeeCloudBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_COMMAND),
                new StringType("{\"pin\":\"918273\",\"startDate\":1748390400}"));

        assertEquals(new StringType("ERROR: invalid PIN request: an alias is required by the Tedee Cloud API"),
                testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        verify(pinProvider, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    @Test
    void shouldApplyLocalRulesWhenLockUsesLocalBridge() throws Exception {
        TedeeBridgeHandler pinProvider = mock(TedeeBridgeHandler.class);
        TestableTedeeLockHandler testHandler = pinTestHandler(pinProvider);

        testHandler.handleCommand(channel(TedeeBindingConstants.C_PIN_COMMAND),
                new StringType("{\"pin\":\"918273\",\"startDate\":\"2040-01-01T00:00:00Z\"}"));

        assertEquals(
                new StringType(
                        "ERROR: invalid PIN request: startDate must be between 1970 and 2038 for the Tedee Bridge API"),
                testHandler.states.get(TedeeBindingConstants.C_PIN_RESULT));
        verify(pinProvider, never()).createPin(anyInt(), any());
        testHandler.dispose();
    }

    private <P extends BridgeHandler & TedeeTransportProvider> TestableTedeeLockHandler pinTestHandler(P pinProvider) {
        Bridge bridge = mock(Bridge.class);
        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        ThingUID bridgeUid = new ThingUID(TedeeBindingConstants.BRIDGE, "bridge");
        TestableTedeeLockHandler testHandler = new TestableTedeeLockHandler(thing, configuration(DEVICE_ID));

        when(thing.getBridgeUID()).thenReturn(bridgeUid);
        when(callback.getBridge(bridgeUid)).thenReturn(bridge);
        when(bridge.getHandler()).thenReturn(pinProvider);
        when(pinProvider.ready()).thenReturn(true);
        lenient().when(thing.getUID()).thenReturn(new ThingUID(TedeeBindingConstants.LOCK, "bridge", "lock"));
        testHandler.setCallback(callback);
        return testHandler;
    }

    private static ChannelUID channel(String channelId) {
        return new ChannelUID(new ThingUID(TedeeBindingConstants.LOCK, "bridge", "lock"), channelId);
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
