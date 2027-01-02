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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.BRIDGE_TYPE_UID;
import static org.openhab.binding.freeathome.internal.FreeAtHomeBindingConstants.DEVICE_TYPE_UID;
import static org.openhab.binding.freeathome.internal.handler.FreeAtHomeDeviceHandler.BLIND_TOTAL_TIMEOUT;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.type.FreeAtHomeChannelTypeProvider;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.DefaultSystemChannelTypeProvider;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests that a state event reaches every channel built on its datapoint, for new and for existing things.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeDeviceHandlerStateEventTest {

    private static final ThingUID BRIDGE_UID = new ThingUID(BRIDGE_TYPE_UID, "bridge");
    private static final ThingUID DEVICE_UID = new ThingUID(DEVICE_TYPE_UID, "rtc");
    private static final String DEVICE_ID = "ABB700000001";
    private static final String STATUS_INDICATION_EVENT = DEVICE_ID + "/ch0000/odp0009";
    private static final ChannelUID STATUS_INDICATION_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000",
            "status-indication");
    private static final ChannelUID ECO_MODE_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000", "eco-mode-on-off-request");
    private static final String MOVEMENT_EVENT = DEVICE_ID + "/ch0000/odp0001";
    private static final ChannelUID POSITION_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000",
            "set-absolute-position-blinds");
    private static final String POSITION_ACTUATOR = """
            "functionID": "9", "displayName": "Shutter",
            "inputs": { "idp0000": { "pairingID": 32 }, "idp0001": { "pairingID": 33 },
                        "idp0002": { "pairingID": 35 } },
            "outputs": { "odp0001": { "pairingID": 288 }, "odp0002": { "pairingID": 289 } }
            """;
    private static final String SHUTTER_WITHOUT_STOP_INPUT = """
            "functionID": "9", "displayName": "Shutter",
            "inputs": { "idp0000": { "pairingID": 32 } }, "outputs": { "odp0001": { "pairingID": 288 } }
            """;
    private static final ChannelUID MOVE_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000", "move-up-down");
    private static final ChannelUID ADJUST_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000", "adjust-up-down");
    private static final String SWITCH_EVENT = DEVICE_ID + "/ch0000/odp0000";

    private static final String ROOM_TEMPERATURE_CONTROLLER = """
            "functionID": "23", "displayName": "RTC",
            "inputs": { "idp0011": { "pairingID": 58 } },
            "outputs": { "odp0009": { "pairingID": 54 } }
            """;
    private static final String SHUTTER_ACTUATOR = """
            "functionID": "9", "displayName": "Shutter",
            "inputs": { "idp0000": { "pairingID": 32 }, "idp0001": { "pairingID": 33 } },
            "outputs": { "odp0001": { "pairingID": 288 } }
            """;

    private static final String COLOR_TEMPERATURE_LAMP = """
            "functionID": "40", "displayName": "Lamp",
            "inputs": { "idp0007": { "pairingID": 22 } }, "outputs": { "odp0003": { "pairingID": 280 } }
            """;
    private static final ChannelUID COLOR_TEMPERATURE_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000",
            "color-temperature");
    private static final String SWITCH_ACTUATOR = """
            "functionID": "7", "displayName": "Switch",
            "inputs": { "idp0000": { "pairingID": 1 }, "idp0003": { "pairingID": 4 } },
            "outputs": { "odp0000": { "pairingID": 256 }, "odp0001": { "pairingID": 257 } }
            """;
    private static final ChannelUID SWITCH_CHANNEL = new ChannelUID(DEVICE_UID, "ch0000", "switch-on-off");

    private @NonNullByDefault({}) Thing thing;
    private @NonNullByDefault({}) Bridge bridge;
    private @NonNullByDefault({}) FreeAtHomeBridgeHandler bridgeHandler;
    private @NonNullByDefault({}) ThingHandlerCallback callback;
    private @NonNullByDefault({}) LocaleProvider localeProvider;
    private @NonNullByDefault({}) FreeAtHomeChannelTypeProvider channelTypeProvider;
    private @NonNullByDefault({}) TranslationProvider i18nProvider;
    private @NonNullByDefault({}) FreeAtHomeDeviceHandler handler;
    private long nanoTime;

    @BeforeEach
    public void setUp() {
        thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(DEVICE_UID);
        when(thing.getThingTypeUID()).thenReturn(DEVICE_TYPE_UID);
        when(thing.getBridgeUID()).thenReturn(BRIDGE_UID);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("deviceId", DEVICE_ID)));
        when(thing.getStatus()).thenReturn(ThingStatus.UNKNOWN);
        when(thing.getLabel()).thenReturn("rtc");

        bridgeHandler = mock(FreeAtHomeBridgeHandler.class);

        bridge = mock(Bridge.class);
        when(bridge.getUID()).thenReturn(BRIDGE_UID);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(bridge.getHandler()).thenReturn(bridgeHandler);

        callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(BRIDGE_UID)).thenReturn(bridge);

        localeProvider = mock(LocaleProvider.class);
        when(localeProvider.getLocale()).thenReturn(Locale.GERMAN);

        channelTypeProvider = mock(FreeAtHomeChannelTypeProvider.class);
        i18nProvider = mock(TranslationProvider.class);

        handler = new FreeAtHomeDeviceHandler(thing, channelTypeProvider, i18nProvider, localeProvider, () -> nanoTime);
        handler.setCallback(callback);
    }

    private void initialize(String channel, List<Channel> existingChannels)
            throws FreeAtHomeHttpCommunicationException {
        initialize("TP", channel, existingChannels);
    }

    private void initialize(String interfaceName, String channel, List<Channel> existingChannels)
            throws FreeAtHomeHttpCommunicationException {
        FreeAtHomeDeviceDescription description = new FreeAtHomeDeviceDescription(JsonParser.parseString("""
                { "%s": { "interface": "%s", "displayName": "device", "channels": { "ch0000": { %s } } } }
                """.formatted(DEVICE_ID, interfaceName, channel)).getAsJsonObject(), DEVICE_ID);
        when(bridgeHandler.getFreeatHomeDeviceDescription(DEVICE_ID)).thenReturn(description);
        when(thing.getChannels()).thenReturn(existingChannels);

        handler.initializeDevice(handler.currentInitializationGeneration());
    }

    @Test
    public void statusEventUpdatesStatusIndicationAndEcoMode() throws FreeAtHomeHttpCommunicationException {
        initialize(ROOM_TEMPERATURE_CONTROLLER, List.of());

        handler.onDeviceStateChanged(STATUS_INDICATION_EVENT, "68");

        verify(callback).stateUpdated(STATUS_INDICATION_CHANNEL, new DecimalType(68));
        verify(callback).stateUpdated(ECO_MODE_CHANNEL, OnOffType.ON);
    }

    @Test
    public void statusEventWithoutEcoBitSwitchesEcoModeOff() throws FreeAtHomeHttpCommunicationException {
        initialize(ROOM_TEMPERATURE_CONTROLLER, List.of());

        handler.onDeviceStateChanged(STATUS_INDICATION_EVENT, "65");

        verify(callback).stateUpdated(STATUS_INDICATION_CHANNEL, new DecimalType(65));
        verify(callback).stateUpdated(ECO_MODE_CHANNEL, OnOffType.OFF);
    }

    @Test
    public void existingThingRoutesStatusEventToEcoModeToo() throws FreeAtHomeHttpCommunicationException {
        initialize(ROOM_TEMPERATURE_CONTROLLER, List.of(ChannelBuilder.create(STATUS_INDICATION_CHANNEL).build(),
                ChannelBuilder.create(ECO_MODE_CHANNEL).build()));

        handler.onDeviceStateChanged(STATUS_INDICATION_EVENT, "68");

        verify(callback).stateUpdated(STATUS_INDICATION_CHANNEL, new DecimalType(68));
        verify(callback).stateUpdated(ECO_MODE_CHANNEL, OnOffType.ON);
    }

    @ParameterizedTest
    @ValueSource(strings = { "1f", "1e" })
    public void doorCallUpdatesOnlyOnLiveEvents(String functionId) throws FreeAtHomeHttpCommunicationException {
        ChannelUID call = new ChannelUID(DEVICE_UID, "ch0000", "timed-start-stop");
        when(callback.isChannelLinked(call)).thenReturn(true);
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0000")).thenReturn("1");

        initialize("""
                "functionID": "%s", "displayName": "Call",
                "inputs": {}, "outputs": { "odp0000": { "pairingID": 2 } }
                """.formatted(functionId), List.of(ChannelBuilder.create(call).build()));
        handler.handleCommand(call, RefreshType.REFRESH);

        verify(callback, never()).stateUpdated(eq(call), any());
        verify(bridgeHandler, never()).getDatapoint(DEVICE_ID, "ch0000", "odp0000");

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/odp0000", "1");

        verify(callback).stateUpdated(call, OnOffType.ON);
    }

    @Test
    public void doorOpenerRefreshReadsItsFeedback() throws FreeAtHomeHttpCommunicationException {
        ChannelUID opener = new ChannelUID(DEVICE_UID, "ch0000", "timed-start-stop");
        when(callback.isChannelLinked(opener)).thenReturn(true);
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0000")).thenReturn("0");

        initialize("""
                "functionID": "1a", "displayName": "Door opener",
                "inputs": { "idp0000": { "pairingID": 2 } }, "outputs": { "odp0000": { "pairingID": 256 } }
                """, List.of(ChannelBuilder.create(opener).build()));

        verify(callback).stateUpdated(opener, OnOffType.OFF);
    }

    @Test
    public void colorTemperatureUsesTheSystemChannelType() throws FreeAtHomeHttpCommunicationException {
        initialize(COLOR_TEMPERATURE_LAMP, List.of());

        assertEquals(DefaultSystemChannelTypeProvider.SYSTEM_CHANNEL_TYPE_UID_COLOR_TEMPERATURE,
                handler.getThing().getChannels().get(0).getChannelTypeUID());
    }

    @Test
    public void colorTemperatureEventIsReportedOnTheScaleOfOpenHab() throws FreeAtHomeHttpCommunicationException {
        initialize(COLOR_TEMPERATURE_LAMP, List.of());

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/odp0003", "13");

        verify(callback).stateUpdated(COLOR_TEMPERATURE_CHANNEL, new PercentType(87));
    }

    @Test
    public void colorTemperatureCommandIsSentOnTheScaleOfTheSysAp() throws FreeAtHomeHttpCommunicationException {
        initialize(COLOR_TEMPERATURE_LAMP, List.of());

        handler.handleCommand(COLOR_TEMPERATURE_CHANNEL, new PercentType(100));

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0007", "0");
        verify(callback).stateUpdated(COLOR_TEMPERATURE_CHANNEL, new PercentType(100));
    }

    @Test
    public void relativeColorTemperatureCommandIsIgnored() throws FreeAtHomeHttpCommunicationException {
        initialize(COLOR_TEMPERATURE_LAMP, List.of());
        clearInvocations(bridgeHandler);

        handler.handleCommand(COLOR_TEMPERATURE_CHANNEL, IncreaseDecreaseType.INCREASE);

        verifyNoInteractions(bridgeHandler);
    }

    @Test
    public void movementEventUpdatesBothShutterChannels() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());

        handler.onDeviceStateChanged(MOVEMENT_EVENT, "2");

        verify(callback).stateUpdated(MOVE_CHANNEL, UpDownType.UP);
        verify(callback).stateUpdated(ADJUST_CHANNEL, UpDownType.UP);
    }

    @ParameterizedTest
    @CsvSource({ "move-up-down, 2, 0", "move-up-down, 3, 1", "move-up-down, 2.0, 0", "move-up-down, 3.0, 1",
            "adjust-up-down, 2, 0", "adjust-up-down, 3, 1" })
    public void stopCommandKeepsTheReportedDirection(String channel, String movement, String value)
            throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        reportMovement(movement);

        handler.handleCommand(new ChannelUID(DEVICE_UID, "ch0000", channel), StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", value, BLIND_TOTAL_TIMEOUT);
    }

    @ParameterizedTest
    @CsvSource({ "move-up-down, idp0000", "adjust-up-down, idp0001" })
    public void commandToABlindIsGivenUpAsEarlyAsStop(String channel, String input)
            throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());

        handler.handleCommand(new ChannelUID(DEVICE_UID, "ch0000", channel), UpDownType.DOWN);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", input, "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void commandToABlindWithoutStopInputIsGivenUpAsEarlyAsStop() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_WITHOUT_STOP_INPUT, List.of());

        handler.handleCommand(MOVE_CHANNEL, UpDownType.UP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0000", "0", BLIND_TOTAL_TIMEOUT);
    }

    @ParameterizedTest
    @CsvSource({ "35, set-absolute-position-blinds", "36, set-absolute-position-slats" })
    public void positionCommandIsGivenUpAsEarlyAsStop(int pairingId, String channel)
            throws FreeAtHomeHttpCommunicationException {
        initialize("""
                "functionID": "9", "displayName": "Shutter",
                "inputs": { "idp0002": { "pairingID": %d } }, "outputs": {}
                """.formatted(pairingId), List.of());

        handler.handleCommand(new ChannelUID(DEVICE_UID, "ch0000", channel), new PercentType(80));

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0002", "80", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void existingThingSendsStopCommandToTheStopInput() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of(ChannelBuilder.create(MOVE_CHANNEL).build()));
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @ParameterizedTest
    @CsvSource({ "move-up-down, 0", "move-up-down, 1", "move-up-down, 4", "move-up-down, invalid",
            "move-up-down, '0,2'", "move-up-down, 4294967298", "adjust-up-down, 0", "adjust-up-down, 1" })
    public void stopCommandIsNotSentUnlessAMovementIsReported(String channel, String movement)
            throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        reportMovement(movement);

        handler.handleCommand(new ChannelUID(DEVICE_UID, "ch0000", channel), StopMoveType.STOP);

        verifyNoStopSent();
    }

    @ParameterizedTest
    @CsvSource({ "UP, 0", "DOWN, 1" })
    public void stopCommandIsSentBeforeTheMovementIsReported(UpDownType direction, String value)
            throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        reportMovement("0");

        handler.handleCommand(MOVE_CHANNEL, direction);
        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", value, BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void reportDecidesAfterAPositionCommand() throws FreeAtHomeHttpCommunicationException {
        initialize(POSITION_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.handleCommand(POSITION_CHANNEL, new PercentType(80));
        reportMovement("1");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void repeatedStopCommandDoesNotRestartTheBlind() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        handler.handleCommand(ADJUST_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void standstillOfAnEarlierStopDoesNotHoldBackTheNextOne() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "1");
        reportMovement("1");
        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @ParameterizedTest
    @CsvSource({ "2999, 1", "3000, 0" })
    public void commandCountsMoreThanTheReportForThreeSeconds(long milliseconds, int stops)
            throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        reportMovement("1");
        nanoTime = TimeUnit.MILLISECONDS.toNanos(milliseconds);

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler, times(stops)).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void reportOfAnEarlierDirectionDoesNotConfirmTheOppositeCommand()
            throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.handleCommand(MOVE_CHANNEL, UpDownType.UP);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "0", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void confirmedMovementHandsOverToTheReport() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        reportMovement("1");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void confirmedStopHandsOverToTheReport() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        reportMovement("3");
        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "1");
        reportMovement("2");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "0", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void stopCommandWaitsForTheReportAfterAStepCommand() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(ADJUST_CHANNEL, UpDownType.DOWN);
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        verifyNoStopSent();

        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void reportOwedBeforeAStepCommandDoesNotConfirmIt() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.handleCommand(ADJUST_CHANNEL, UpDownType.DOWN);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void reportOfAnEarlierCommandDoesNotConfirmItsRepetition() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "1");
        reportMovement("1");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void stopAtTheWallEndsTheExpectedMovement() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "1");
        reportMovement("1");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void pauseBeforeTurningAroundDoesNotHoldBackStop() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        handler.handleCommand(MOVE_CHANNEL, UpDownType.UP);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "1");
        reportMovement("1");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "0", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void lastReportDecidesWhenTheReadFails() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        forgetInitialization();
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT))
                .thenThrow(new FreeAtHomeHttpCommunicationException(0, "timeout"));

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void positionCommandKeepsTheExpectedStandstill() throws FreeAtHomeHttpCommunicationException {
        initialize(POSITION_ACTUATOR, List.of());
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        handler.handleCommand(POSITION_CHANNEL, new PercentType(80));
        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void reportOfAStepCommandDoesNotConfirmItsRepetition() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(ADJUST_CHANNEL, UpDownType.DOWN);
        handler.handleCommand(ADJUST_CHANNEL, UpDownType.DOWN);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void standstillOfAnEarlierStopDoesNotConfirmTheNextStop() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        reportMovement("3");
        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "1");
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        reportMovement("3");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void reinitializationForgetsTheLastReport() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        initialize(SHUTTER_ACTUATOR, List.of());
        forgetInitialization();
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT))
                .thenThrow(new FreeAtHomeHttpCommunicationException(0, "timeout"));

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void reinitializationKeepsTheExpectedMovement() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        initialize(SHUTTER_ACTUATOR, List.of());
        reportMovement("1");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void bridgeOutageForgetsTheLastReport() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));
        forgetInitialization();
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT))
                .thenThrow(new FreeAtHomeHttpCommunicationException(0, "timeout"));

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void lastReportDecidesWhenTheFailedReadTakesTheBridgeOffline() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        forgetInitialization();
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT)).thenAnswer(invocation -> {
            handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));
            throw new FreeAtHomeHttpCommunicationException(0, "timeout");
        });

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void stopCommandIsSentAfterAShortWaitForTheMovement() throws FreeAtHomeHttpCommunicationException {
        sendStopWhenTheMovementReadFailsAfter(2999);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void stopCommandIsNotSentAfterALongWaitForTheMovement() throws FreeAtHomeHttpCommunicationException {
        sendStopWhenTheMovementReadFailsAfter(3000);

        verifyNoStopSent();
        verifyThingNeverOffline();
    }

    private void sendStopWhenTheMovementReadFailsAfter(long milliseconds) throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        forgetInitialization();
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT)).thenAnswer(invocation -> {
            nanoTime += TimeUnit.MILLISECONDS.toNanos(milliseconds);
            throw new FreeAtHomeHttpCommunicationException(0, "timeout");
        });

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);
    }

    @Test
    public void reportDuringTheFailedReadDecides() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
        forgetInitialization();
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT)).thenAnswer(invocation -> {
            handler.onDeviceStateChanged(MOVEMENT_EVENT, "1");
            throw new FreeAtHomeHttpCommunicationException(0, "timeout");
        });

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
    }

    @Test
    public void firstReportDuringTheFailedReadDecides() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        forgetInitialization();
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT)).thenAnswer(invocation -> {
            handler.onDeviceStateChanged(MOVEMENT_EVENT, "3");
            throw new FreeAtHomeHttpCommunicationException(0, "timeout");
        });

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void bridgeOutageKeepsTheExpectedMovement() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        handler.handleCommand(MOVE_CHANNEL, UpDownType.DOWN);
        handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.OFFLINE, ThingStatusDetail.NONE, null));
        reportMovement("1");

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "1", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void stopCommandToASwitchIsIgnored() throws FreeAtHomeHttpCommunicationException {
        initialize(SWITCH_ACTUATOR, List.of());
        forgetInitialization();

        handler.handleCommand(SWITCH_CHANNEL, StopMoveType.STOP);

        verifyNoInteractions(bridgeHandler);
    }

    @Test
    public void actuatorWithoutMovementReportCountsAsMoving() throws FreeAtHomeHttpCommunicationException {
        initialize("""
                "functionID": "9", "displayName": "Shutter",
                "inputs": { "idp0000": { "pairingID": 32 }, "idp0001": { "pairingID": 33 } }, "outputs": {}
                """, List.of());
        forgetInitialization();

        handler.handleCommand(ADJUST_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "idp0001", "0", BLIND_TOTAL_TIMEOUT);
    }

    @Test
    public void failedReportReadSendsNoStopAndKeepsTheThingOnline() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());
        forgetInitialization();
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT))
                .thenThrow(new FreeAtHomeHttpCommunicationException(0, "timeout"));

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoStopSent();
        verifyThingNeverOffline();
    }

    @Test
    public void stopCommandWithoutStopInputIsIgnored() throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_WITHOUT_STOP_INPUT, List.of());
        forgetInitialization();

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verifyNoInteractions(bridgeHandler);
        verify(callback, never()).stateUpdated(MOVE_CHANNEL, new StringType("STOP"));
    }

    @Test
    public void stopCommandToReadOnlyChannelIsIgnored() throws FreeAtHomeHttpCommunicationException {
        ChannelUID infoChannel = new ChannelUID(DEVICE_UID, "ch0000", "info-move-up-down");
        initialize("""
                "functionID": "9", "displayName": "Shutter",
                "inputs": { "idp0001": { "pairingID": 33 } }, "outputs": { "odp0001": { "pairingID": 288 } }
                """, List.of());
        forgetInitialization();

        handler.handleCommand(infoChannel, StopMoveType.STOP);

        verifyNoInteractions(bridgeHandler);
        verify(callback, never()).stateUpdated(infoChannel, new StringType("STOP"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "move-up-down", "adjust-up-down" })
    public void moveCommandWithoutDirectionIsIgnored(String channel) throws FreeAtHomeHttpCommunicationException {
        ChannelUID channelUID = new ChannelUID(DEVICE_UID, "ch0000", channel);
        initialize(SHUTTER_ACTUATOR, List.of());
        forgetInitialization();

        handler.handleCommand(channelUID, StopMoveType.MOVE);

        verifyNoInteractions(bridgeHandler);
        verify(callback, never()).stateUpdated(channelUID, new StringType("STOP"));
    }

    @Test
    public void stopCommandReportsStandstillOfAVirtualShutter() throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:installer@example.org", SHUTTER_ACTUATOR, List.of());
        forgetInitialization();

        handler.handleCommand(MOVE_CHANNEL, StopMoveType.STOP);

        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "odp0001", "0");
        verifyNoMoreInteractions(bridgeHandler);
    }

    @ParameterizedTest
    @CsvSource({ "1, ON", "0, OFF" })
    public void sceneIsConfirmedBeforeTheVirtualSwitchChanges(String value, OnOffType state)
            throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:installer@example.org", SWITCH_ACTUATOR, List.of());

        handler.onSceneTriggered(sceneOutputs("ch0000", "odp0000", value));

        InOrder order = inOrder(bridgeHandler, callback);
        order.verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "odp0000", value);
        order.verify(callback).stateUpdated(SWITCH_CHANNEL, state);
    }

    @Test
    public void sceneLeavesTheMeasuredTemperatureOfAVirtualDevice() throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:installer@example.org", """
                "functionID": "23", "displayName": "RTC",
                "inputs": {}, "outputs": { "odp0010": { "pairingID": 304 } }
                """, List.of());
        forgetInitialization();

        handler.onSceneTriggered(sceneOutputs("ch0000", "odp0010", "21.5"));

        verifyNoInteractions(callback, bridgeHandler);
    }

    @Test
    public void sceneLeavesPhysicalDeviceToItsOwnReport() throws FreeAtHomeHttpCommunicationException {
        initialize(SWITCH_ACTUATOR, List.of());
        forgetInitialization();

        handler.onSceneTriggered(sceneOutputs("ch0000", "idp0000", "1"));

        verifyNoInteractions(callback, bridgeHandler);
    }

    @ParameterizedTest
    @CsvSource({ "ch0001, odp0000", "ch0000, odp0001" })
    public void sceneForAnotherOutputIsIgnored(String channelId, String datapointId)
            throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:installer@example.org", SWITCH_ACTUATOR, List.of());
        forgetInitialization();

        handler.onSceneTriggered(sceneOutputs(channelId, datapointId, "1"));

        verifyNoInteractions(callback, bridgeHandler);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{ \"ch0000\": null }", "{ \"ch0000\": { \"outputs\": [] } }",
            "{ \"ch0000\": { \"outputs\": { \"odp0000\": {} } } }",
            "{ \"ch0000\": { \"outputs\": { \"odp0000\": { \"value\": null } } } }",
            "{ \"ch0000\": { \"outputs\": { \"odp0000\": { \"value\": \"\" } } } }" })
    public void sceneWithoutValueIsIgnored(String channels) throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:installer@example.org", SWITCH_ACTUATOR, List.of());
        forgetInitialization();

        handler.onSceneTriggered(JsonParser.parseString(channels).getAsJsonObject());

        verifyNoInteractions(callback, bridgeHandler);
    }

    private void reportMovement(String movement) throws FreeAtHomeHttpCommunicationException {
        clearInvocations(bridgeHandler);
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0001", BLIND_TOTAL_TIMEOUT)).thenReturn(movement);
    }

    private void verifyNoStopSent() throws FreeAtHomeHttpCommunicationException {
        verify(bridgeHandler, never()).setDatapoint(anyString(), anyString(), anyString(), anyString());
        verify(bridgeHandler, never()).setDatapoint(anyString(), anyString(), anyString(), anyString(), anyInt());
    }

    @SuppressWarnings("null")
    private void verifyThingNeverOffline() {
        verify(callback, never()).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.OFFLINE));
    }

    private void forgetInitialization() {
        clearInvocations(callback);
        clearInvocations(bridgeHandler);
    }

    private static JsonObject sceneOutputs(String channelId, String datapointId, String value) {
        return JsonParser.parseString("""
                { "%s": { "outputs": { "%s": { "value": "%s", "pairingID": 256 } } } }
                """.formatted(channelId, datapointId, value)).getAsJsonObject();
    }

    @ParameterizedTest
    @ValueSource(strings = { "invalid", "NaN", "\u221e", "", "0,68", " 68" })
    public void unreadableNumberEventMakesItsChannelsUndefined(String value)
            throws FreeAtHomeHttpCommunicationException {
        initialize(ROOM_TEMPERATURE_CONTROLLER, List.of());

        handler.onDeviceStateChanged(STATUS_INDICATION_EVENT, value);

        verify(callback).stateUpdated(STATUS_INDICATION_CHANNEL, UnDefType.UNDEF);
        verify(callback).stateUpdated(ECO_MODE_CHANNEL, UnDefType.UNDEF);
    }

    @ParameterizedTest
    @ValueSource(strings = { "21.5", "-5.5", "-1", "4294967300" })
    public void numberThatIsNoBitMaskHasNoEcoMode(String value) throws FreeAtHomeHttpCommunicationException {
        initialize(ROOM_TEMPERATURE_CONTROLLER, List.of());

        handler.onDeviceStateChanged(STATUS_INDICATION_EVENT, value);

        verify(callback).stateUpdated(STATUS_INDICATION_CHANNEL, new DecimalType(new BigDecimal(value)));
        verify(callback).stateUpdated(ECO_MODE_CHANNEL, UnDefType.UNDEF);
    }

    @ParameterizedTest
    @CsvSource({ "1, ON", "1.0, ON", "0, OFF", "0.0, OFF" })
    public void switchEventIsOnOrOff(String value, OnOffType expectedState)
            throws FreeAtHomeHttpCommunicationException {
        initialize(SWITCH_ACTUATOR, List.of());

        handler.onDeviceStateChanged(SWITCH_EVENT, value);

        verify(callback).stateUpdated(SWITCH_CHANNEL, expectedState);
    }

    @Test
    public void unreadableColorTemperatureEventIsUndefined() throws FreeAtHomeHttpCommunicationException {
        initialize(COLOR_TEMPERATURE_LAMP, List.of());

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/odp0003", "invalid");

        verify(callback).stateUpdated(COLOR_TEMPERATURE_CHANNEL, UnDefType.UNDEF);
    }

    @ParameterizedTest
    @ValueSource(strings = { "invalid", "", "true", "2", "1.5", "-1", "0,1", " 1", "0x1p0", "4294967297" })
    public void unknownSwitchEventIsUndefined(String value) throws FreeAtHomeHttpCommunicationException {
        initialize(SWITCH_ACTUATOR, List.of());

        handler.onDeviceStateChanged(SWITCH_EVENT, value);

        verify(callback).stateUpdated(SWITCH_CHANNEL, UnDefType.UNDEF);
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"invalid\"", "null", "{}", "[]" })
    @SuppressWarnings("null")
    public void unreadableValueDoesNotStopTheRestOfTheMessage(String value)
            throws FreeAtHomeHttpCommunicationException {
        initialize(ROOM_TEMPERATURE_CONTROLLER, List.of());
        FreeAtHomeDeviceHandler nextDevice = mock(FreeAtHomeDeviceHandler.class);
        FreeAtHomeBridgeHandler eventSource = new FreeAtHomeBridgeHandler(bridge, mock(HttpClient.class));
        eventSource.registerDeviceStateListener(DEVICE_ID, handler);
        eventSource.registerDeviceStateListener("ABB700000002", nextDevice);

        eventSource.setDatapointOnWebsocketFeedback("""
                { "00000000-0000-0000-0000-000000000000": { "datapoints": {
                    "ABB700000001/ch0000/odp0009": %s, "ABB700000002/ch0000/odp0000": "1" } } }
                """.formatted(value));

        verify(callback).stateUpdated(STATUS_INDICATION_CHANNEL, UnDefType.UNDEF);
        verify(nextDevice).onDeviceStateChanged("ABB700000002/ch0000/odp0000", "1");
    }

    @ParameterizedTest
    @CsvSource({ "[null], ''", "[{}], ''", "[[]], ''", "[], ''", "'[\"\"]', ''", "'[\"68\"]', 68" })
    @SuppressWarnings("null")
    public void onlyAPresentValueIsReadAsItsText(String values, String expectedValue) throws Exception {
        ContentResponse response = mock(ContentResponse.class);
        when(response.getStatus()).thenReturn(HttpStatus.OK_200);
        when(response.getContentAsString()).thenReturn("""
                { "00000000-0000-0000-0000-000000000000": { "values": %s } }
                """.formatted(values));
        Request request = mock(Request.class);
        when(request.idleTimeout(anyLong(), any())).thenReturn(request);
        when(request.timeout(anyLong(), any())).thenReturn(request);
        when(request.send()).thenReturn(response);
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.newRequest(anyString())).thenReturn(request);

        String value = new FreeAtHomeBridgeHandler(bridge, httpClient).getDatapoint(DEVICE_ID, "ch0000", "odp0009");

        assertEquals(expectedValue, value);
    }

    @ParameterizedTest
    @ValueSource(strings = { "invalid", "", "2.5", "4", "-1", "0,2", " 2", "4294967298" })
    public void unknownMovementEventIsUndefined(String value) throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());

        handler.onDeviceStateChanged(MOVEMENT_EVENT, value);

        verify(callback).stateUpdated(MOVE_CHANNEL, UnDefType.UNDEF);
        verify(callback).stateUpdated(ADJUST_CHANNEL, UnDefType.UNDEF);
    }

    @ParameterizedTest
    @CsvSource({ "2, UP", "2.0, UP", "3, DOWN", "3.0, DOWN" })
    public void movingBlindIsUpOrDown(String value, UpDownType expectedState)
            throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());

        handler.onDeviceStateChanged(MOVEMENT_EVENT, value);

        verify(callback).stateUpdated(MOVE_CHANNEL, expectedState);
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "1", "0.0" })
    public void restingBlindIsStop(String value) throws FreeAtHomeHttpCommunicationException {
        initialize(SHUTTER_ACTUATOR, List.of());

        handler.onDeviceStateChanged(MOVEMENT_EVENT, value);

        verify(callback).stateUpdated(MOVE_CHANNEL, new StringType("STOP"));
    }

    @Test
    public void unreadableValueDoesNotStopTheRefreshOfTheOtherChannels() throws FreeAtHomeHttpCommunicationException {
        when(callback.isChannelLinked(STATUS_INDICATION_CHANNEL)).thenReturn(true);
        when(callback.isChannelLinked(ECO_MODE_CHANNEL)).thenReturn(true);
        when(bridgeHandler.getDatapoint(DEVICE_ID, "ch0000", "odp0009")).thenReturn("invalid", "68");

        initialize(ROOM_TEMPERATURE_CONTROLLER, List.of(ChannelBuilder.create(STATUS_INDICATION_CHANNEL).build(),
                ChannelBuilder.create(ECO_MODE_CHANNEL).build()));

        verify(callback).stateUpdated(STATUS_INDICATION_CHANNEL, UnDefType.UNDEF);
        verify(callback).stateUpdated(ECO_MODE_CHANNEL, OnOffType.ON);
    }

    @Test
    public void unreadableCommandOfVirtualSwitchIsNotConfirmed() throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:test", SWITCH_ACTUATOR, List.of());
        forgetInitialization();

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/idp0000", "invalid");
        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/idp0000", "0,1");
        verifyNoInteractions(bridgeHandler);

        handler.onDeviceStateChanged(DEVICE_ID + "/ch0000/idp0000", "1");
        verify(bridgeHandler).setDatapoint(DEVICE_ID, "ch0000", "odp0000", "1");
    }

    @Test
    public void unreadableSceneValueIsNotConfirmed() throws FreeAtHomeHttpCommunicationException {
        initialize("vdev:installer@example.org", SWITCH_ACTUATOR, List.of());
        forgetInitialization();

        handler.onSceneTriggered(sceneOutputs("ch0000", "odp0000", "invalid"));

        verify(callback).stateUpdated(SWITCH_CHANNEL, UnDefType.UNDEF);
        verifyNoInteractions(bridgeHandler);
    }
}
