/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.freeathome.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.BINDING_ID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.BRIDGE_TYPE_UID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.DEVICE_TYPE_UID;
import static org.openhab.binding.freeathome.internal.handler.FreeAtHomeDeviceHandler.BLIND_TOTAL_TIMEOUT;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.type.FreeAtHomeChannelTypeProvider;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.types.RefreshType;

import com.google.gson.JsonParser;

/**
 * Tests that only the current initialization run reaches the outside world, because a run left over from a previous
 * configuration would otherwise keep the old device id registered on the bridge, and a later devicesRemoved event for
 * that id then marks the reconfigured thing GONE. Also tests that missing values are read again and that an unanswered
 * command leaves the thing ONLINE.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class FreeAtHomeDeviceHandlerInitializationTest {

    private static final ThingUID BRIDGE_UID = new ThingUID(BRIDGE_TYPE_UID, "bridge");
    private static final ThingUID DEVICE_UID = new ThingUID(DEVICE_TYPE_UID, "test");
    private static final String DEVICE_ID = "ABB0001";
    private static final ChannelUID FIRST_SWITCH = new ChannelUID(DEVICE_UID, "ch0000", "switch-on-off");
    private static final ChannelUID SECOND_SWITCH = new ChannelUID(DEVICE_UID, "ch0001", "switch-on-off");
    private static final FreeAtHomeHttpCommunicationException UNANSWERED = new FreeAtHomeHttpCommunicationException(0,
            "Idle timeout expired: 15000/15000 ms");

    private final List<Runnable> submittedJobs = new ArrayList<>();
    private final List<Runnable> retries = new ArrayList<>();
    private @Mock @NonNullByDefault({}) ScheduledExecutorService sharedPool;
    private @Mock @NonNullByDefault({}) ScheduledExecutorService scheduler;
    private @Mock @NonNullByDefault({}) ScheduledFuture<?> scheduledRetry;
    private @NonNullByDefault({}) Thing thing;
    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler bridgeHandler;
    private @NonNullByDefault({}) FreeAtHomeDeviceHandler handler;

    @BeforeEach
    @SuppressWarnings("null")
    public void setUp() throws FreeAtHomeHttpCommunicationException {
        thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(DEVICE_UID);
        when(thing.getThingTypeUID()).thenReturn(DEVICE_TYPE_UID);
        when(thing.getBridgeUID()).thenReturn(BRIDGE_UID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("deviceId", DEVICE_ID)));
        when(thing.getChannels()).thenReturn(List.of());
        when(thing.getStatus()).thenReturn(ThingStatus.UNKNOWN);
        when(thing.getLabel()).thenReturn("test");

        FreeAtHomeDeviceDescription descriptionWithoutChannels = new FreeAtHomeDeviceDescription();
        descriptionWithoutChannels.deviceId = DEVICE_ID;

        bridgeHandler = mock(FreeAtHomeBridgeHandler.class);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenReturn(descriptionWithoutChannels);

        Bridge bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(BRIDGE_UID);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridge.getHandler()).thenReturn(bridgeHandler);

        callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);

        LocaleProvider localeProvider = mock(LocaleProvider.class);
        when(localeProvider.getLocale()).thenReturn(Locale.GERMAN);

        doAnswer(invocation -> {
            submittedJobs.add(invocation.getArgument(0));
            return null;
        }).when(scheduler).submit(any(Runnable.class));
        doAnswer(invocation -> {
            retries.add(invocation.getArgument(0));
            return scheduledRetry;
        }).when(scheduler).schedule(any(Runnable.class), anyLong(), any());

        try (MockedStatic<ThreadPoolManager> threadPools = mockStatic(ThreadPoolManager.class)) {
            threadPools.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(sharedPool);
            threadPools.when(() -> ThreadPoolManager.getScheduledPool(BINDING_ID)).thenReturn(scheduler);
            handler = new FreeAtHomeDeviceHandler(thing, mock(FreeAtHomeChannelTypeProvider.class),
                    mock(TranslationProvider.class), localeProvider);
        }
        handler.setCallback(callback);
    }

    @Test
    public void deviceIdFromAnEnvironmentVariableIsCompared() {
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("deviceId", "${ENV:PATH}")));

        assertTrue(handler.isConfiguredFor(Objects.requireNonNull(System.getenv("PATH"))));
        assertFalse(handler.isConfiguredFor("${ENV:PATH}"));
    }

    @Test
    public void staleInitializationRunNeitherRegistersNorPublishesStatus() {
        long staleGeneration = handler.currentInitializationGeneration() - 1;

        handler.initializeDevice(staleGeneration);

        verify(bridgeHandler, never()).registerDeviceStateListener(any(), any());
        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    public void bridgeGoingOfflineOutdatesTheRunningInitialization() {
        long generation = handler.currentInitializationGeneration();

        handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));
        handler.initializeDevice(generation);

        verify(bridgeHandler, never()).registerDeviceStateListener(any(), any());
        verify(callback, never()).statusUpdated(eq(thing),
                argThat(statusInfo -> statusInfo.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    public void currentInitializationRunRegistersOnceAndGoesOnline() {
        handler.initializeDevice(handler.currentInitializationGeneration());

        verify(bridgeHandler, times(1)).registerDeviceStateListener(DEVICE_ID, handler);
        verify(callback).statusUpdated(eq(thing), argThat(statusInfo -> statusInfo.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    public void initializationRunAfterDisposeNeitherRegistersNorPublishesStatus() {
        handler.dispose();

        handler.initializeDevice(handler.currentInitializationGeneration());

        verify(bridgeHandler, never()).registerDeviceStateListener(any(), any());
        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    public void deviceTheSysApDoesNotDescribeYetIsReadAgain() throws FreeAtHomeHttpCommunicationException {
        failToDescribeTheDevice(2);

        handler.initialize();
        runSubmittedJob();
        verifyStatus(1, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        runRetry(1);
        verifyStatus(2, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        runRetry(2);

        verifyStatus(1, ThingStatus.ONLINE, ThingStatusDetail.NONE);
        verifyStatus(1, ThingStatus.UNKNOWN, ThingStatusDetail.NONE);
        verify(bridgeHandler).registerDeviceStateListener(DEVICE_ID, handler);
        assertEquals(2, retries.size(), "An initialized device must not be read again");
        verify(scheduler, times(2)).schedule(any(Runnable.class), eq(30L), eq(TimeUnit.SECONDS));
        verifyNoInteractions(sharedPool);
    }

    @ParameterizedTest
    @MethodSource("eventsThatStartReadingAgain")
    public void deviceThatIsNeverDescribedIsGivenUpUntilTheNextEvent(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        failToDescribeTheDevice(122);
        when(thing.getStatus()).thenReturn(ThingStatus.OFFLINE);
        handler.initialize();
        runSubmittedJob();

        for (int retry = 1; retry <= 120; retry++) {
            runRetry(retry);
        }
        assertEquals(120, retries.size(), "The device must be given up after 120 retries");

        event.accept(handler);
        runSubmittedJob();
        runRetry(121);

        verifyStatus(1, ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    static List<Consumer<FreeAtHomeDeviceHandler>> eventsThatStartReadingAgain() {
        return List.of(FreeAtHomeDeviceHandler::onDeviceAdded, handler -> handler
                .bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null)));
    }

    @ParameterizedTest
    @MethodSource("eventsThatOutdateARetry")
    @SuppressWarnings("null")
    public void outdatedRetryLeavesTheDeviceAlone(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        failToDescribeTheDevice(1);
        handler.initialize();
        runSubmittedJob();

        event.accept(handler);
        verify(scheduledRetry).cancel(anyBoolean());
        runRetry(1);

        verifyStatus(0, ThingStatus.ONLINE, ThingStatusDetail.NONE);
        verify(bridgeHandler, never()).registerDeviceStateListener(any(), any());
    }

    static List<Consumer<FreeAtHomeDeviceHandler>> eventsThatOutdateARetry() {
        return List.of(FreeAtHomeDeviceHandler::initialize, FreeAtHomeDeviceHandler::dispose,
                FreeAtHomeDeviceHandler::onDeviceRemoved, handler -> handler
                        .bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null)));
    }

    @ParameterizedTest
    @MethodSource("eventsThatOutdateARetry")
    public void outdatedRequestThatFailsIsNotRepeated(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenAnswer(invocation -> {
            event.accept(handler);
            throw new FreeAtHomeHttpCommunicationException(0, "interrupted");
        });

        handler.initialize();
        runSubmittedJob();

        verify(scheduler, never()).schedule(any(Runnable.class), anyLong(), any());
        verifyStatus(0, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
    }

    @Test
    @SuppressWarnings("null")
    public void unansweredValueIsReadAgainWhileTheDeviceStaysOnline() throws FreeAtHomeHttpCommunicationException {
        describeASwitchWithTwoLinkedChannels();
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED).thenReturn("1");

        handler.initialize();
        runSubmittedJob();
        verify(callback, never()).stateUpdated(eq(FIRST_SWITCH), any());
        verify(callback).stateUpdated(SECOND_SWITCH, OnOffType.ON);
        runRetry(1);

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
        verify(bridgeHandler, times(3)).getDatapoint(any(), any(), any());
        verify(bridgeHandler).getFreeatHomeDeviceDescription(DEVICE_ID);
        verifyStatus(0, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
        assertEquals(1, retries.size(), "An answered value must not be read again");
    }

    @Test
    @SuppressWarnings("null")
    public void valueThatStaysUnansweredIsReadAgainAndAgain() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED);

        handler.initialize();
        runSubmittedJob();
        runRetry(1);
        runRetry(2);

        verify(scheduler, times(3)).schedule(any(Runnable.class), eq(30L), eq(TimeUnit.SECONDS));
        verifyStatus(0, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
    }

    @Test
    @SuppressWarnings("null")
    public void valueThatIsNeverAnsweredIsGivenUpUntilTheNextRefresh() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED);
        handler.initialize();
        runSubmittedJob();

        for (int retry = 1; retry <= 120; retry++) {
            runRetry(retry);
        }
        assertEquals(120, retries.size(), "The value must be given up after 120 retries");

        handler.handleCommand(FIRST_SWITCH, RefreshType.REFRESH);
        runRetry(121);
        assertEquals(122, retries.size(), "A refresh must start the retries again");
    }

    @Test
    @SuppressWarnings("null")
    public void disposeCancelsAValueThatIsBeingReadAgain() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED).thenAnswer(invocation -> {
            handler.dispose();
            throw UNANSWERED;
        });
        handler.initialize();
        runSubmittedJob();

        runRetry(1);

        verify(scheduledRetry).cancel(true);
        assertEquals(1, retries.size(), "A disposed device must not be read again");
    }

    @ParameterizedTest
    @ValueSource(ints = { HttpStatus.BAD_REQUEST_400, HttpStatus.NOT_FOUND_404 })
    @SuppressWarnings("null")
    public void valueIsNotReadAgainAfterAPermanentError(int httpStatus) throws FreeAtHomeHttpCommunicationException {
        describeASwitchWithTwoLinkedChannels();
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenReturn("1")
                .thenThrow(new FreeAtHomeHttpCommunicationException(httpStatus, "No value"));

        handler.initialize();
        runSubmittedJob();

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
        assertEquals(0, retries.size(), "Asking again would not help");
        assertEquals(ThingStatus.ONLINE, lastStatus());
    }

    @Test
    @SuppressWarnings("null")
    public void valueIsReadAgainAfterATemporaryError() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any()))
                .thenThrow(new FreeAtHomeHttpCommunicationException(HttpStatus.SERVICE_UNAVAILABLE_503, "Busy"))
                .thenReturn("1");

        handler.initialize();
        runSubmittedJob();
        runRetry(1);

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
        assertEquals(1, retries.size(), "An answered value must not be read again");
        assertEquals(ThingStatus.ONLINE, lastStatus());
    }

    @Test
    @SuppressWarnings("null")
    public void failureFromBeforeANewReadingCausesNoFurtherReading() throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenAnswer(invocation -> {
            handler.initialize();
            submittedJobs.getLast().run();
            throw UNANSWERED;
        });

        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);

        assertEquals(0, retries.size(), "The new reading already has the value");
    }

    @Test
    @SuppressWarnings("null")
    public void unreadableReportKeepsTheWaitingRetry() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED).thenReturn("1");
        handler.initialize();
        runSubmittedJob();

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/odp0000", "invalid");
        runRetry(1);

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
    }

    @Test
    @SuppressWarnings("null")
    public void reportedValueEndsTheWaitingRetry() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED);
        handler.initialize();
        runSubmittedJob();

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/odp0000", "1");

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
        verify(scheduledRetry).cancel(false);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    @SuppressWarnings("null")
    public void valueReportedDuringARetryIsKept(boolean answered) throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED).thenAnswer(invocation -> {
            handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/odp0000", "1");
            if (answered) {
                return "0";
            }
            throw UNANSWERED;
        });
        handler.initialize();
        runSubmittedJob();

        runRetry(1);

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
        verify(callback, never()).stateUpdated(FIRST_SWITCH, OnOffType.OFF);
        assertEquals(1, retries.size(), "The reported value is newer");
    }

    @Test
    @SuppressWarnings("null")
    public void retryOfARemovedDeviceDoesNotSetItOnline() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED).thenReturn("1");
        handler.initialize();
        runSubmittedJob();

        when(callback.isChannelLinked(any())).thenAnswer(invocation -> {
            handler.onDeviceRemoved();
            return true;
        });
        runRetry(1);

        assertEquals(ThingStatus.OFFLINE, lastStatus());
    }

    @Test
    @SuppressWarnings("null")
    public void readingAgainWhileTheDeviceIsDisposedReportsNoError() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED);
        handler.initialize();
        runSubmittedJob();
        clearInvocations(callback, bridgeHandler);

        when(callback.isChannelLinked(any())).thenAnswer(invocation -> {
            handler.dispose();
            return true;
        });
        runRetry(1);

        verify(callback, never()).statusUpdated(any(), any());
        verify(bridgeHandler, never()).getDatapoint(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, HttpStatus.NOT_FOUND_404 })
    @SuppressWarnings("null")
    public void failedCommandsReadTheValueBackOnce(int httpStatus) throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any()))
                .thenThrow(new FreeAtHomeHttpCommunicationException(httpStatus, "Not switched"));

        when(scheduledRetry.getDelay(any())).thenReturn(1L);

        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);
        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);
        verify(scheduledRetry, never()).cancel(anyBoolean());
        runRetry(1);

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.OFF);
        verify(bridgeHandler, times(2)).setDatapoint(any(), any(), any(), any());
        assertEquals(1, retries.size(), "The value was read");
        verifyStatus(0, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
    }

    @Test
    public void stopWithoutAReadableMovementReadsTheValueBack() throws FreeAtHomeHttpCommunicationException {
        FreeAtHomeDeviceDescription shutter = new FreeAtHomeDeviceDescription(JsonParser.parseString("""
                { "%s": { "interface": "TP", "displayName": "device", "channels": { "ch0000": {
                    "functionID": "9", "displayName": "Shutter",
                    "inputs": { "idp0000": { "pairingID": 32 }, "idp0001": { "pairingID": 33 } },
                    "outputs": { "odp0001": { "pairingID": 288 } } } } } }
                """.formatted(DEVICE_ID)).getAsJsonObject(), DEVICE_ID);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenReturn(shutter);
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT)).thenThrow(UNANSWERED);
        handler.initialize();
        runSubmittedJob();

        handler.handleCommand(new ChannelUID(DEVICE_UID, "ch0000", "move-up-down"), StopMoveType.STOP);

        assertEquals(1, retries.size());
    }

    @Test
    @SuppressWarnings("null")
    public void failedStartOfASceneReadsNothingBack() throws FreeAtHomeHttpCommunicationException {
        ChannelUID scene = new ChannelUID(DEVICE_UID, "ch0000", "scene-control");
        String sceneId = "FFFF48000004";
        FreeAtHomeDeviceDescription description = new FreeAtHomeDeviceDescription(JsonParser.parseString("""
                { "%s": { "displayName": "Morning", "channels": { "ch0000": { "functionID": "4800",
                "displayName": "Morning", "inputs": {}, "outputs": { "odp0000": { "pairingID": 4 } } } } } }
                """.formatted(sceneId)).getAsJsonObject(), sceneId);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenReturn(description);
        when(bridgeHandler.setDatapoint(eq(sceneId), any(), any(), any())).thenThrow(UNANSWERED);
        handler.initialize();
        runSubmittedJob();

        handler.handleCommand(scene, OnOffType.ON);

        verify(bridgeHandler).setDatapoint(sceneId, "ch0000", "odp0000", "1");
        assertEquals(0, retries.size(), "A scene has no value to read back");
    }

    @Test
    @SuppressWarnings("null")
    public void failedCommandToAVirtualDeviceEndsTheWaitingRetry() throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "vdev:installer@example.org");
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED);
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenThrow(UNANSWERED);

        handler.handleCommand(FIRST_SWITCH, RefreshType.REFRESH);
        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);

        verifyRetryEndsBeforeTheSysApIsTold();
        assertEquals(1, retries.size(), "The SysAP would report the previous value");
    }

    @Test
    @SuppressWarnings("null")
    public void valueSetByASceneEndsTheWaitingRetry() throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "vdev:installer@example.org");
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED);
        handler.handleCommand(FIRST_SWITCH, RefreshType.REFRESH);

        handler.onSceneTriggered(JsonParser.parseString("""
                { "ch0000": { "outputs": { "odp0000": { "value": "1" } } } }
                """).getAsJsonObject());

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
        verifyRetryEndsBeforeTheSysApIsTold();
    }

    @Test
    @SuppressWarnings("null")
    public void answeredValueStartsCountingTheRetriesAgain() throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        FreeAtHomeHttpCommunicationException[] failures = new FreeAtHomeHttpCommunicationException[120];
        Arrays.fill(failures, UNANSWERED);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(failures).thenReturn("1")
                .thenThrow(UNANSWERED);

        handler.handleCommand(FIRST_SWITCH, RefreshType.REFRESH);
        for (int retry = 1; retry <= 120; retry++) {
            runRetry(retry);
        }
        handler.handleCommand(FIRST_SWITCH, RefreshType.REFRESH);

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
        assertEquals(121, retries.size(), "The value must be read again after the next failure");
    }

    @Test
    @SuppressWarnings("null")
    public void virtualDeviceKeepsItsValueWhenTheSysApDoesNotAnswer() throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "vdev:installer@example.org");
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenThrow(UNANSWERED);

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/idp0000", "1");
        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);

        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
        verify(bridgeHandler, times(2)).setDatapoint(any(), any(), any(), any());
        assertEquals(0, retries.size(), "The SysAP would report the previous value");
        verifyStatus(0, ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR);
    }

    @Test
    @SuppressWarnings("null")
    public void valueWithoutALinkIsNotReadAgain() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenThrow(UNANSWERED);
        handler.initialize();
        runSubmittedJob();

        when(callback.isChannelLinked(any())).thenReturn(false);
        runRetry(1);

        verify(bridgeHandler).getDatapoint(any(), any(), any());
        assertEquals(1, retries.size(), "Nobody needs the value");
    }

    @ParameterizedTest
    @MethodSource("eventsThatOutdateACommand")
    @SuppressWarnings("null")
    public void missingValueIsNotReadAgainOnceItIsOutdated(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        clearInvocations(bridgeHandler);
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenThrow(UNANSWERED);
        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);

        event.accept(handler);
        runRetry(1);

        verify(scheduledRetry).cancel(anyBoolean());
        verify(bridgeHandler, never()).getDatapoint(any(), any(), any());
    }

    @ParameterizedTest
    @MethodSource("eventsThatEndTheReading")
    @SuppressWarnings("null")
    public void unansweredCommandToAnUnreadDeviceCausesNoReading(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenThrow(UNANSWERED);
        event.accept(handler);

        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);

        assertEquals(0, retries.size(), "The device is read when it or the gateway comes back");
        assertEquals(ThingStatus.OFFLINE, lastStatus());
    }

    static List<Consumer<FreeAtHomeDeviceHandler>> eventsThatEndTheReading() {
        return List.of(FreeAtHomeDeviceHandler::onDeviceRemoved, handler -> handler
                .bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null)));
    }

    @ParameterizedTest
    @MethodSource("eventsThatOutdateACommand")
    @SuppressWarnings("null")
    public void unansweredCommandIsIgnoredOnceItIsOutdated(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenAnswer(invocation -> {
            event.accept(handler);
            throw UNANSWERED;
        });

        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);

        assertEquals(0, retries.size(), "An outdated command must not cause another reading");
    }

    @ParameterizedTest
    @MethodSource("eventsThatEndTheReading")
    @SuppressWarnings("null")
    public void lateAnswerDoesNotSetTheDeviceOnlineAgain(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenAnswer(invocation -> {
            event.accept(handler);
            return true;
        });

        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);

        assertEquals(ThingStatus.OFFLINE, lastStatus());
    }

    @ParameterizedTest
    @MethodSource("eventsThatOutdateACommand")
    @SuppressWarnings("null")
    public void lateAnswerToACommandDoesNotChangeTheItem(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenAnswer(invocation -> {
            event.accept(handler);
            return true;
        });

        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);

        verify(callback, never()).stateUpdated(any(), any());
    }

    @ParameterizedTest
    @MethodSource("eventsThatOutdateACommand")
    @SuppressWarnings("null")
    public void lateValueDoesNotChangeTheItem(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "TP");
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenAnswer(invocation -> {
            event.accept(handler);
            return "1";
        });

        handler.handleCommand(FIRST_SWITCH, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(any(), any());
    }

    @ParameterizedTest
    @MethodSource("eventsThatEndTheReading")
    @SuppressWarnings("null")
    public void lateConfirmationLeavesAVirtualDeviceOffline(Consumer<FreeAtHomeDeviceHandler> event)
            throws FreeAtHomeHttpCommunicationException {
        readTheDeviceWithValue("0", "vdev:installer@example.org");
        when(bridgeHandler.setDatapoint(eq(DEVICE_ID), any(), any(), any())).thenAnswer(invocation -> {
            event.accept(handler);
            return true;
        });

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/idp0000", "1");

        assertEquals(ThingStatus.OFFLINE, lastStatus());
        verify(callback).stateUpdated(FIRST_SWITCH, OnOffType.ON);
    }

    static List<Consumer<FreeAtHomeDeviceHandler>> eventsThatOutdateACommand() {
        return List.of(FreeAtHomeDeviceHandler::dispose, FreeAtHomeDeviceHandler::onDeviceRemoved,
                FreeAtHomeDeviceHandler::initialize);
    }

    @Test
    public void removedDeviceComesBackWhenItIsAdded() {
        handler.initialize();
        runSubmittedJob();
        handler.onDeviceRemoved();
        verifyStatus(1, ThingStatus.OFFLINE, ThingStatusDetail.GONE);
        when(thing.getStatus()).thenReturn(ThingStatus.OFFLINE);

        handler.onDeviceAdded();
        runSubmittedJob();

        verifyStatus(2, ThingStatus.ONLINE, ThingStatusDetail.NONE);
    }

    @Test
    public void addedDeviceThatIsOnlineIsLeftAlone() {
        handler.initialize();
        runSubmittedJob();
        when(thing.getStatus()).thenReturn(ThingStatus.ONLINE);

        handler.onDeviceAdded();

        assertEquals(0, submittedJobs.size(), "The device was already read");
    }

    @ParameterizedTest
    @MethodSource("interruptions")
    @SuppressWarnings("null")
    public void deviceIsReadAgainAlthoughACommandSetItOnline(Consumer<FreeAtHomeDeviceHandler> end,
            Consumer<FreeAtHomeDeviceHandler> comeback) throws FreeAtHomeHttpCommunicationException {
        FreeAtHomeDeviceDescription switchActuator = new FreeAtHomeDeviceDescription(JsonParser.parseString("""
                { "ABB0001": { "interface": "TP", "displayName": "device", "channels": { "ch0000": {
                    "functionID": "7", "displayName": "Switch",
                    "inputs": { "idp0000": { "pairingID": 1 } }, "outputs": { "odp0000": { "pairingID": 256 } } } } } }
                """).getAsJsonObject(), DEVICE_ID);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenReturn(switchActuator);
        doAnswer(invocation -> {
            invocation.getArgument(0, Thing.class).setStatusInfo(invocation.getArgument(1));
            return null;
        }).when(callback).statusUpdated(any(), any());
        handler.initialize();
        runSubmittedJob();

        end.accept(handler);
        handler.handleCommand(FIRST_SWITCH, OnOffType.ON);
        assertEquals(ThingStatus.ONLINE, handler.getThing().getStatus());
        comeback.accept(handler);
        runSubmittedJob();

        verify(bridgeHandler, times(2)).registerDeviceStateListener(DEVICE_ID, handler);
    }

    static List<Arguments> interruptions() {
        Consumer<FreeAtHomeDeviceHandler> removed = FreeAtHomeDeviceHandler::onDeviceRemoved;
        Consumer<FreeAtHomeDeviceHandler> added = FreeAtHomeDeviceHandler::onDeviceAdded;
        Consumer<FreeAtHomeDeviceHandler> bridgeOffline = handler -> handler
                .bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));
        Consumer<FreeAtHomeDeviceHandler> bridgeOnline = handler -> handler
                .bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));
        return List.of(Arguments.of(removed, added), Arguments.of(bridgeOffline, bridgeOnline));
    }

    @Test
    @SuppressWarnings("null")
    public void addedDeviceIsIgnoredAfterDispose() {
        handler.dispose();

        handler.onDeviceAdded();

        verify(callback, never()).statusUpdated(any(), any());
    }

    @SuppressWarnings("null")
    private void readTheDeviceWithValue(String value, String interfaceName)
            throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches(interfaceName, FIRST_SWITCH);
        when(bridgeHandler.getDatapoint(eq(DEVICE_ID), any(), any())).thenReturn(value);
        handler.initialize();
        runSubmittedJob();
        clearInvocations(callback);
    }

    private void describeASwitchWithTwoLinkedChannels() throws FreeAtHomeHttpCommunicationException {
        describeLinkedSwitches("TP", FIRST_SWITCH, SECOND_SWITCH);
    }

    @SuppressWarnings("null")
    private void describeLinkedSwitches(String interfaceName, ChannelUID... switches)
            throws FreeAtHomeHttpCommunicationException {
        String channels = Arrays.stream(switches).map(uid -> """
                "%s": { "functionID": "7", "displayName": "Switch", "inputs": { "idp0000": { "pairingID": 1 } },
                "outputs": { "odp0000": { "pairingID": 256 } } }""".formatted(uid.getGroupId()))
                .collect(Collectors.joining(","));
        FreeAtHomeDeviceDescription description = new FreeAtHomeDeviceDescription(JsonParser.parseString("""
                { "%s": { "interface": "%s", "displayName": "device", "channels": { %s } } }
                """.formatted(DEVICE_ID, interfaceName, channels)).getAsJsonObject(), DEVICE_ID);

        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenReturn(description);
        when(thing.getChannels())
                .thenReturn(Arrays.stream(switches).map(uid -> ChannelBuilder.create(uid).build()).toList());
        when(callback.isChannelLinked(any())).thenReturn(true);
    }

    private void failToDescribeTheDevice(int times) throws FreeAtHomeHttpCommunicationException {
        FreeAtHomeDeviceDescription description = bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID);
        FreeAtHomeHttpCommunicationException[] failures = new FreeAtHomeHttpCommunicationException[times];
        Arrays.fill(failures, new FreeAtHomeHttpCommunicationException(HttpStatus.NOT_FOUND_404, "Not Found"));

        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenThrow(failures).thenReturn(description);
    }

    private void runSubmittedJob() {
        assertEquals(1, submittedJobs.size(), "Number of submitted jobs");
        submittedJobs.removeFirst().run();
    }

    @SuppressWarnings("null")
    private void verifyRetryEndsBeforeTheSysApIsTold() throws FreeAtHomeHttpCommunicationException {
        InOrder order = inOrder(scheduledRetry, bridgeHandler);
        order.verify(scheduledRetry).cancel(false);
        order.verify(bridgeHandler).setDatapoint(eq(DEVICE_ID), any(), any(), any());
    }

    private void runRetry(int number) {
        assertEquals(number, retries.size(), "Number of scheduled retries");
        retries.get(number - 1).run();
    }

    @SuppressWarnings("null")
    private ThingStatus lastStatus() {
        ArgumentCaptor<ThingStatusInfo> statuses = ArgumentCaptor.forClass(ThingStatusInfo.class);
        verify(callback, atLeastOnce()).statusUpdated(eq(thing), statuses.capture());
        return statuses.getValue().getStatus();
    }

    @SuppressWarnings("null")
    private void verifyStatus(int times, ThingStatus status, ThingStatusDetail detail) {
        verify(callback, times(times)).statusUpdated(eq(thing),
                argThat(statusInfo -> statusInfo.getStatus() == status && statusInfo.getStatusDetail() == detail));
    }
}
