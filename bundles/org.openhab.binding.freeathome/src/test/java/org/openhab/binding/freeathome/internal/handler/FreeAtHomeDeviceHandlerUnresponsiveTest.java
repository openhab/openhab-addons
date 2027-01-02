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

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.BRIDGE_TYPE_UID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.DEVICE_TYPE_UID;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.type.FreeAtHomeChannelTypeProvider;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;

import com.google.gson.JsonParser;

/**
 * Tests that the thing status follows the unresponsive flag of the device in free@home.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeDeviceHandlerUnresponsiveTest {

    private static final ThingUID BRIDGE_UID = new ThingUID(BRIDGE_TYPE_UID, "bridge");
    private static final ThingUID DEVICE_UID = new ThingUID(DEVICE_TYPE_UID, "switch");
    private static final String DEVICE_ID = "ABB700000001";
    private static final ChannelUID SWITCH_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000", "switch-on-off");
    private static final ThingStatusInfo ONLINE = new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
    private static final ThingStatusInfo UNRESPONSIVE = new ThingStatusInfo(ThingStatus.OFFLINE,
            ThingStatusDetail.COMMUNICATION_ERROR, "@text/comm-error.device-unresponsive");
    private static final ThingStatusInfo COMMUNICATION_FAILED = new ThingStatusInfo(ThingStatus.OFFLINE,
            ThingStatusDetail.COMMUNICATION_ERROR, "@text/comm-error.error-in-sysap-com");
    private static final ThingStatusInfo GONE = new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.GONE, null);
    private static final int TIMEOUT_MS = 10_000;

    private volatile ThingStatusInfo statusInfo = new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE,
            null);
    private @NonNullByDefault({}) Thing thing;
    private @NonNullByDefault({}) Bridge bridge;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler bridgeHandler;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler eventSource;
    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) FreeAtHomeDeviceHandler handler;

    @BeforeEach
    @SuppressWarnings("null")
    public void setUp() {
        thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(DEVICE_UID);
        when(thing.getThingTypeUID()).thenReturn(DEVICE_TYPE_UID);
        when(thing.getBridgeUID()).thenReturn(BRIDGE_UID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("deviceId", DEVICE_ID)));
        when(thing.getStatusInfo()).thenAnswer(invocation -> statusInfo);
        when(thing.getStatus()).thenAnswer(invocation -> statusInfo.getStatus());
        when(thing.getChannels()).thenReturn(List.of(ChannelBuilder.create(SWITCH_CHANNEL).build()));

        bridgeHandler = mock(FreeAtHomeBridgeHandler.class);

        bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(BRIDGE_UID);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridge.getHandler()).thenReturn(bridgeHandler);

        callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);
        when(callback.isChannelLinked(SWITCH_CHANNEL)).thenReturn(true);
        doAnswer(invocation -> statusInfo = invocation.getArgument(1)).when(callback).statusUpdated(eq(thing), any());

        LocaleProvider localeProvider = mock(LocaleProvider.class);
        when(localeProvider.getLocale()).thenReturn(Locale.GERMAN);

        handler = new FreeAtHomeDeviceHandler(thing, mock(FreeAtHomeChannelTypeProvider.class),
                mock(TranslationProvider.class), localeProvider);
        handler.setCallback(callback);
        when(thing.getHandler()).thenReturn(handler);
        when(bridge.getThings()).thenReturn(List.of(thing));

        eventSource = new FreeAtHomeBridgeHandler(bridge, mock(HttpClient.class));
        doAnswer(invocation -> {
            eventSource.registerDeviceStateListener(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(bridgeHandler).registerDeviceStateListener(any(), any());
        doAnswer(invocation -> {
            eventSource.unregisterDeviceStateListener(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(bridgeHandler).unregisterDeviceStateListener(any(), any());
    }

    @AfterEach
    public void tearDown() {
        handler.dispose();
    }

    private void initialize(boolean unresponsive) throws FreeAtHomeHttpCommunicationException {
        initialize("RF", unresponsive);
    }

    private void initialize(String interfaceType, boolean unresponsive) throws FreeAtHomeHttpCommunicationException {
        describeDevice(interfaceType, unresponsive);
        handler.initializeDevice(handler.currentInitializationGeneration());
    }

    private void initializeInTheBackground(boolean unresponsive) throws FreeAtHomeHttpCommunicationException {
        describeDevice("RF", unresponsive);
        handler.initialize();
        awaitTheEndOfTheRead();
    }

    private void awaitTheEndOfTheRead() {
        verify(callback, timeout(TIMEOUT_MS)).stateUpdated(SWITCH_CHANNEL, OnOffType.ON);
    }

    private void describeDevice(String interfaceType, boolean unresponsive)
            throws FreeAtHomeHttpCommunicationException {
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0000")).thenReturn("1");
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID))
                .thenReturn(describedDevice(interfaceType, unresponsive));
    }

    private FreeAtHomeDeviceDescription describedDevice(String interfaceType, boolean unresponsive) {
        return describedDevice(interfaceType, "\"unresponsive\": %b,".formatted(unresponsive));
    }

    private FreeAtHomeDeviceDescription describedDevice(String interfaceType, String flag) {
        return new FreeAtHomeDeviceDescription(JsonParser.parseString("""
                { "%s": { "interface": "%s", "displayName": "Switch", %s
                  "channels": { "ch0000": { "functionID": "7", "displayName": "Switch",
                    "inputs": { "idp0000": { "pairingID": 1 } },
                    "outputs": { "odp0000": { "pairingID": 256 } } } } } }
                """.formatted(DEVICE_ID, interfaceType, flag)).getAsJsonObject(), DEVICE_ID);
    }

    private void outdateTheAnswer(Runnable duringTheRead) throws FreeAtHomeHttpCommunicationException {
        FreeAtHomeDeviceDescription outdatedDescription = describedDevice("RF", true);
        doAnswer(invocation -> {
            duringTheRead.run();
            return outdatedDescription;
        }).when(bridgeHandler).getFreeatHomeDeviceDescription(DEVICE_ID);
    }

    private void changeBridgeStatus(ThingStatus status) {
        handler.bridgeStatusChanged(new ThingStatusInfo(status, ThingStatusDetail.NONE, null));
    }

    private void receiveDeviceUpdate(String properties) {
        eventSource.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": {
                    "datapoints": {}, "devices": { "%s": { %s } }, "devicesRemoved": [] } }
                """.formatted(DEVICE_ID, properties));
    }

    @Test
    public void unresponsiveDeviceStaysOfflineAfterInitialization() throws FreeAtHomeHttpCommunicationException {
        initialize(true);

        verify(callback).stateUpdated(SWITCH_CHANNEL, OnOffType.ON);
        verify(callback, atLeastOnce()).statusUpdated(thing, UNRESPONSIVE);
        verify(callback, never()).statusUpdated(thing, ONLINE);

        receiveDeviceUpdate("\"unresponsive\": false");
        verify(callback).statusUpdated(thing, ONLINE);
    }

    @Test
    public void statusFollowsTheEventsOfTheDevice() throws FreeAtHomeHttpCommunicationException {
        initialize(false);
        clearInvocations(callback);

        receiveDeviceUpdate("\"unresponsive\": true");
        verify(callback).statusUpdated(thing, UNRESPONSIVE);

        receiveDeviceUpdate("\"unresponsive\": false");
        verify(callback).statusUpdated(thing, ONLINE);
    }

    @Test
    public void eventsWithoutAChangeDoNotTouchTheStatus() throws FreeAtHomeHttpCommunicationException {
        initialize(false);
        clearInvocations(callback);

        receiveDeviceUpdate("\"unresponsive\": false, \"unresponsiveCounter\": 3");
        receiveDeviceUpdate("\"displayName\": \"Switch\"");

        verifyNoInteractions(callback);
    }

    @ParameterizedTest
    @ValueSource(strings = { "null", "0", "\"no\"", "{}" })
    public void unknownFlagKeepsTheDeviceOffline(String flag) throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        clearInvocations(callback);

        receiveDeviceUpdate("\"unresponsive\": " + flag);

        verifyNoInteractions(callback);
    }

    @Test
    public void commandReachesAnUnresponsiveDeviceWithoutSettingItOnline() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        clearInvocations(callback);

        handler.handleCommand(SWITCH_CHANNEL, OnOffType.OFF);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0000", "0");
        verify(callback).statusUpdated(thing, UNRESPONSIVE);
        verify(callback, never()).statusUpdated(thing, ONLINE);
    }

    @Test
    public void confirmationOfAnUnresponsiveVirtualDeviceDoesNotSetItOnline()
            throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:installer@busch-jaeger.de", true);
        clearInvocations(callback);

        eventSource.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": {
                    "datapoints": { "%s/ch0000/idp0000": "1" }, "devices": {}, "devicesRemoved": [] } }
                """.formatted(DEVICE_ID));

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "odp0000", "1");
        verify(callback).statusUpdated(thing, UNRESPONSIVE);
        verify(callback, never()).statusUpdated(thing, ONLINE);
    }

    @Test
    public void eventsDoNotReplaceTheStatusWhileTheBridgeIsOffline() throws FreeAtHomeHttpCommunicationException {
        initializeInTheBackground(true);
        changeBridgeStatus(ThingStatus.OFFLINE);
        clearInvocations(callback);

        receiveDeviceUpdate("\"unresponsive\": false");
        receiveDeviceUpdate("\"unresponsive\": true");
        verifyNoInteractions(callback);

        describeDevice("RF", false);
        changeBridgeStatus(ThingStatus.ONLINE);
        verify(callback, timeout(TIMEOUT_MS).atLeastOnce()).statusUpdated(thing, ONLINE);
    }

    @Test
    public void removedDeviceDoesNotGoOnline() throws FreeAtHomeHttpCommunicationException {
        initializeInTheBackground(true);
        eventSource.markDeviceRemovedOnWebsocketFeedback("""
                { "00000000-0000-0000-0000-000000000000": { "devicesRemoved": [ "%s" ] } }
                """.formatted(DEVICE_ID));
        verify(callback).statusUpdated(thing, GONE);
        clearInvocations(callback);

        receiveDeviceUpdate("\"unresponsive\": false");

        verifyNoInteractions(callback);
    }

    @Test
    public void returnedDeviceStaysOfflineWhileUnresponsive() throws FreeAtHomeHttpCommunicationException {
        initialize(false);
        handler.onDeviceRemoved();
        describeDevice("RF", true);
        clearInvocations(callback);

        handler.onDeviceAdded();

        awaitTheEndOfTheRead();
        verify(callback, atLeastOnce()).statusUpdated(thing, UNRESPONSIVE);
        verify(callback, never()).statusUpdated(thing, ONLINE);
    }

    @Test
    @SuppressWarnings("null")
    public void commandAfterAFailedReadKeepsTheStatus() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID))
                .thenThrow(new FreeAtHomeHttpCommunicationException(503, "Service Unavailable"));
        handler.initialize();
        verify(callback, timeout(TIMEOUT_MS)).statusUpdated(thing, COMMUNICATION_FAILED);
        clearInvocations(callback);

        handler.handleCommand(SWITCH_CHANNEL, OnOffType.OFF);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0000", "0");
        verify(callback, never()).statusUpdated(any(), any());
    }

    @Test
    public void eventDuringTheFirstReadWinsOverTheAnswer() throws FreeAtHomeHttpCommunicationException {
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0000")).thenReturn("1");
        outdateTheAnswer(() -> receiveDeviceUpdate("\"unresponsive\": false"));

        handler.initialize();

        awaitTheEndOfTheRead();
        verify(callback, atLeastOnce()).statusUpdated(thing, ONLINE);
        verify(callback, never()).statusUpdated(thing, UNRESPONSIVE);
    }

    @Test
    public void eventDuringALaterReadWinsOverTheAnswer() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        clearInvocations(callback);
        outdateTheAnswer(() -> receiveDeviceUpdate("\"unresponsive\": false"));

        handler.initialize();

        awaitTheEndOfTheRead();
        verify(callback, atLeastOnce()).statusUpdated(thing, ONLINE);
        verify(callback, never()).statusUpdated(thing, UNRESPONSIVE);
    }

    @Test
    public void eventFromAnEarlierReadDoesNotOutliveIt() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        handler.onDeviceRemoved();
        receiveDeviceUpdate("\"unresponsive\": false");
        clearInvocations(callback);

        handler.onDeviceAdded();

        awaitTheEndOfTheRead();
        verify(callback, atLeastOnce()).statusUpdated(thing, UNRESPONSIVE);
        verify(callback, never()).statusUpdated(thing, ONLINE);
    }

    @Test
    public void eventAfterACommandDuringTheReadWinsOverTheAnswer() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        clearInvocations(callback);
        outdateTheAnswer(() -> {
            handler.handleCommand(SWITCH_CHANNEL, OnOffType.OFF);
            receiveDeviceUpdate("\"unresponsive\": false");
        });

        handler.initialize();

        awaitTheEndOfTheRead();
        verify(bridgeHandler, times(2)).getFreeatHomeDeviceDescription(DEVICE_ID);
        verify(callback, never()).statusUpdated(thing, UNRESPONSIVE);
    }

    @Test
    public void eventDuringTheRetryWinsOverTheAnswer() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID))
                .thenThrow(new FreeAtHomeHttpCommunicationException(503, "Service Unavailable"));
        handler.initialize();
        verify(callback, timeout(TIMEOUT_MS)).statusUpdated(thing, COMMUNICATION_FAILED);
        clearInvocations(callback);
        outdateTheAnswer(() -> receiveDeviceUpdate("\"unresponsive\": false"));

        handler.initializeDevice(handler.currentInitializationGeneration());

        awaitTheEndOfTheRead();
        verify(callback, atLeastOnce()).statusUpdated(thing, ONLINE);
        verify(callback, never()).statusUpdated(thing, UNRESPONSIVE);
    }

    @Test
    public void confirmationInTheSameMessageDoesNotSetTheDeviceOnline() throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:installer@busch-jaeger.de", false);
        clearInvocations(callback);

        eventSource.onWebSocketText("""
                { "00000000-0000-0000-0000-000000000000": {
                    "datapoints": { "%1$s/ch0000/idp0000": "1" },
                    "devices": { "%1$s": { "unresponsive": true } }, "devicesRemoved": [] } }
                """.formatted(DEVICE_ID));

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "odp0000", "1");
        verify(callback, never()).statusUpdated(thing, ONLINE);
    }

    @ParameterizedTest
    @ValueSource(strings = { "null", "1", "\"true\"", "{}" })
    public void unreadableFlagInTheDescriptionKeepsTheDeviceOffline(String flag)
            throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        clearInvocations(callback);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID))
                .thenReturn(describedDevice("RF", "\"unresponsive\": %s,".formatted(flag)));

        handler.initializeDevice(handler.currentInitializationGeneration());

        verify(callback, atLeastOnce()).statusUpdated(thing, UNRESPONSIVE);
        verify(callback, never()).statusUpdated(thing, ONLINE);
    }

    @Test
    public void unreadableFlagAfterTheDisposalSetsTheDeviceOnline() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        handler.dispose();
        clearInvocations(callback);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID))
                .thenReturn(describedDevice("RF", "\"unresponsive\": null,"));

        handler.initialize();

        verify(callback, timeout(TIMEOUT_MS).atLeastOnce()).statusUpdated(thing, ONLINE);
    }

    @Test
    public void descriptionWithoutTheFlagSetsTheDeviceOnline() throws FreeAtHomeHttpCommunicationException {
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0000")).thenReturn("1");
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenReturn(describedDevice("RF", ""));

        handler.initializeDevice(handler.currentInitializationGeneration());

        verify(callback, atLeastOnce()).statusUpdated(thing, ONLINE);
    }

    @Test
    public void eventsAfterTheDisposalDoNotTouchTheStatus() throws FreeAtHomeHttpCommunicationException {
        initialize(false);
        handler.dispose();
        clearInvocations(callback);

        receiveDeviceUpdate("\"unresponsive\": true");

        verifyNoInteractions(callback);
    }

    @Test
    public void commandAfterTheDisposalDoesNotSetTheDeviceOnline() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        handler.dispose();
        clearInvocations(callback);

        handler.handleCommand(SWITCH_CHANNEL, OnOffType.OFF);

        verify(callback, never()).statusUpdated(thing, ONLINE);
    }

    @Test
    public void deviceGoesOnlineAgainAfterARejectedCommand() throws FreeAtHomeHttpCommunicationException {
        initialize(true);
        doThrow(new FreeAtHomeHttpCommunicationException(502, "Bad Gateway")).when(bridgeHandler)
                .setDatapoint(DEVICE_ID, "ch0000", "idp0000", "0");
        handler.handleCommand(SWITCH_CHANNEL, OnOffType.OFF);
        verify(callback).statusUpdated(thing, COMMUNICATION_FAILED);

        receiveDeviceUpdate("\"unresponsive\": false");

        verify(callback).statusUpdated(thing, ONLINE);
    }
}
