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
package org.openhab.binding.fineoffsetweatherstation.internal.handler;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants.CHANNEL_TYPE_MOISTURE;
import static org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants.CHANNEL_TYPE_TEMPERATURE;
import static org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants.THING_TYPE_GATEWAY;
import static org.openhab.binding.fineoffsetweatherstation.internal.FineOffsetWeatherStationBindingConstants.THING_TYPE_SENSOR;

import java.util.List;
import java.util.stream.Collectors;

import org.assertj.core.api.Assertions;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.MeasureType;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.Sensor;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.MeasuredValue;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.response.SensorDevice;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.UnDefType;

/**
 * Tests the dynamic measurement-channel handling of {@link FineOffsetSensorHandler}.
 *
 * @author Andreas Berger - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@NonNullByDefault
public class FineOffsetSensorHandlerTest {

    private static final ThingUID SENSOR_UID = new ThingUID(THING_TYPE_SENSOR, "testSensor");

    private static final int REMOVAL_THRESHOLD = FineOffsetSensorHandler.SENSOR_MISSING_VALUE_REMOVAL_THRESHOLD;

    private @Mock @NonNullByDefault({}) Thing thingMock;
    private @Mock @NonNullByDefault({}) ThingHandlerCallback callbackMock;
    private @Mock @NonNullByDefault({}) TranslationProvider translationProviderMock;
    private @Mock @NonNullByDefault({}) LocaleProvider localeProviderMock;

    private @NonNullByDefault({}) FineOffsetSensorHandler handler;

    private final MeasuredValue moisture = measuredValue("moisture-soil-channel", CHANNEL_TYPE_MOISTURE);
    private final MeasuredValue soilTemp = measuredValue("temperature-soil-channel", CHANNEL_TYPE_TEMPERATURE);

    @BeforeEach
    public void setUp() {
        when(thingMock.getUID()).thenReturn(SENSOR_UID);
        when(thingMock.getThingTypeUID()).thenReturn(THING_TYPE_SENSOR);
        when(thingMock.getConfiguration()).thenReturn(new Configuration());
        when(thingMock.getProperties()).thenReturn(java.util.Map.of());
        when(thingMock.getChannels()).thenReturn(List.of());

        handler = new FineOffsetSensorHandler(thingMock, translationProviderMock, localeProviderMock);
        handler.setCallback(callbackMock);
        // the real callback builds the channel from its channel type
        when(callbackMock.createChannelBuilder(any(), any())).thenAnswer(invocation -> ChannelBuilder
                .create((ChannelUID) invocation.getArgument(0)).withType((ChannelTypeUID) invocation.getArgument(1)));
    }

    private MeasuredValue measuredValue(String channelPrefix, ChannelTypeUID channelTypeUID) {
        return new MeasuredValue(MeasureType.PERCENTAGE, channelPrefix, null, channelTypeUID, new DecimalType(1),
                channelPrefix, Sensor.WH51);
    }

    private List<String> currentChannelIds() {
        return handler.getThing().getChannels().stream().map(Channel::getUID).map(uid -> uid.getId())
                .collect(Collectors.toList());
    }

    @Test
    void createsAChannelPerMeasurandPrefix() {
        handler.updateMeasuredValues(List.of(moisture, soilTemp));
        assertThat(currentChannelIds(), containsInAnyOrder("moisture-soil-channel", "temperature-soil-channel"));
    }

    @Test
    void keepsChannelAcrossTransientGapBelowThreshold() {
        handler.updateMeasuredValues(List.of(moisture, soilTemp));
        for (int i = 0; i < REMOVAL_THRESHOLD - 1; i++) {
            handler.updateMeasuredValues(List.of(moisture)); // soilTemp missing
        }
        assertThat(currentChannelIds(), containsInAnyOrder("moisture-soil-channel", "temperature-soil-channel"));
    }

    @Test
    void removesChannelAfterThreshold() {
        handler.updateMeasuredValues(List.of(moisture, soilTemp));
        for (int i = 0; i < REMOVAL_THRESHOLD; i++) {
            handler.updateMeasuredValues(List.of(moisture)); // soilTemp missing
        }
        assertThat(currentChannelIds(), containsInAnyOrder("moisture-soil-channel"));
        assertThat(currentChannelIds(), not(hasItem("temperature-soil-channel")));
    }

    @Test
    void emptyUpdateOnFreshHandlerIsSafe() {
        // a sensor that produces no measurements must not throw and must leave the channel list empty
        handler.updateMeasuredValues(List.of());
        assertThat(currentChannelIds(), empty());
    }

    @Test
    void managedChannelRemovalPreservesStaticChannels() {
        // Seed the mock thing with a static "signal" channel so that editThing() picks it up from the start.
        Channel staticSignal = ChannelBuilder.create(new ChannelUID(SENSOR_UID, "signal")).build();
        when(thingMock.getChannels()).thenReturn(List.of(staticSignal));

        // Create a managed channel via the first measurement update.
        handler.updateMeasuredValues(List.of(moisture));
        assertThat(currentChannelIds(), containsInAnyOrder("signal", "moisture-soil-channel"));

        // Drive the managed channel past the removal threshold without reporting it.
        for (int i = 0; i < REMOVAL_THRESHOLD; i++) {
            handler.updateMeasuredValues(List.of());
        }

        // The managed channel is gone; the static signal channel is untouched.
        assertThat(currentChannelIds(), not(hasItem("moisture-soil-channel")));
        assertThat(currentChannelIds(), hasItem("signal"));
    }

    @Test
    void firstMeasurementStateIsPostedImmediately() {
        // When a channel is created for the first time, its initial state must be posted right away —
        // not deferred until the next poll.
        handler.updateMeasuredValues(List.of(moisture));

        ChannelUID expectedUID = new ChannelUID(SENSOR_UID, "moisture-soil-channel");
        verify(callbackMock).stateUpdated(expectedUID, new DecimalType(1));
    }

    @Test
    void missingBatteryDataKeepsTheBatteryChannels() {
        // the HTTP API reports battery 9 for a sensor without data; that must not remove the battery channels
        SensorDevice device = new SensorDevice(1, SensorGatewayBinding.WH51_CH1,
                Sensor.WH51.getHttpBatteryStatus((byte) 9), 4);
        handler.updateSensorState(device);

        verify(callbackMock, never()).thingUpdated(any());
        verify(callbackMock).stateUpdated(new ChannelUID(SENSOR_UID, "batteryLevel"), UnDefType.UNDEF);
        verify(callbackMock).stateUpdated(new ChannelUID(SENSOR_UID, "lowBattery"), UnDefType.UNDEF);
    }

    @Test
    void channelsWithoutLabelAreRelabeled() {
        // channels created by earlier versions of the binding have no label
        when(translationProviderMock.getText(any(), eq("gateway.dynamic-channel.moisture-soil-channel.label"), any(),
                any(), any())).thenReturn("Soil Moisture");
        Channel unlabeled = ChannelBuilder.create(new ChannelUID(SENSOR_UID, "moisture-soil-channel"))
                .withType(CHANNEL_TYPE_MOISTURE).build();
        when(thingMock.getChannels()).thenReturn(List.of(unlabeled));

        handler.updateMeasuredValues(List.of(moisture));

        Assertions.assertThat(handler.getThing().getChannels()).extracting(Channel::getLabel)
                .containsExactly("Soil Moisture");
        // a labeled channel is left alone
        handler.updateMeasuredValues(List.of(moisture));
        verify(callbackMock, times(1)).thingUpdated(any());
    }

    @Test
    void newChannelsGetThePerValueLabel() {
        when(translationProviderMock.getText(any(), eq("gateway.dynamic-channel.moisture-soil-channel.label"), any(),
                any(), any())).thenReturn("Soil Moisture");
        handler.updateMeasuredValues(List.of(moisture));
        Assertions.assertThat(handler.getThing().getChannels()).extracting(Channel::getLabel)
                .containsExactly("Soil Moisture");
    }

    private void bridgeIs(ThingStatus status) {
        ThingUID bridgeUID = new ThingUID(THING_TYPE_GATEWAY, "testGateway");
        Bridge bridge = org.mockito.Mockito.mock(Bridge.class);
        when(bridge.getStatus()).thenReturn(status);
        when(thingMock.getBridgeUID()).thenReturn(bridgeUID);
        when(callbackMock.getBridge(bridgeUID)).thenReturn(bridge);
    }

    private SensorDevice device(int signal) {
        return new SensorDevice(1, SensorGatewayBinding.WH51_CH1, Sensor.WH51.getHttpBatteryStatus((byte) 4), signal);
    }

    @Test
    void noSignalStatusSurvivesTheGatewayReconnecting() {
        bridgeIs(ThingStatus.ONLINE);
        handler.updateSensorState(device(0));

        handler.bridgeStatusChanged(new ThingStatusInfo(ThingStatus.ONLINE, ThingStatusDetail.NONE, null));

        verify(callbackMock, never()).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.ONLINE));
        verify(callbackMock, times(2)).statusUpdated(any(),
                argThat(status -> status.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR));
    }

    @Test
    void sensorIsNotOnlineWhileTheGatewayIsOffline() {
        bridgeIs(ThingStatus.OFFLINE);
        handler.updateSensorState(device(4));

        verify(callbackMock, never()).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.ONLINE));
        verify(callbackMock).statusUpdated(any(),
                argThat(status -> status.getStatusDetail() == ThingStatusDetail.BRIDGE_OFFLINE));
    }

    @Test
    void removedBatteryChannelComesBackWithItsValue() {
        // the TCP protocol reports a voltage for a WH51, the HTTP API a level
        handler.updateSensorState(
                new SensorDevice(1, SensorGatewayBinding.WH51_CH1, Sensor.WH51.getBatteryStatus((byte) 14), 4));
        Assertions.assertThat(currentChannelIds()).contains("batteryVoltage").doesNotContain("batteryLevel");

        handler.updateSensorState(device(4));
        Assertions.assertThat(currentChannelIds()).contains("batteryLevel").doesNotContain("batteryVoltage");
    }

    @Test
    void sensorIsUnknownUntilTheGatewayReportsIt() {
        // the gateway may report it without signal, so it must not show ONLINE before that
        bridgeIs(ThingStatus.ONLINE);
        handler.initialize();
        verify(callbackMock).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.UNKNOWN));
        verify(callbackMock, never()).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.ONLINE));

        handler.updateSensorState(device(4));
        verify(callbackMock).statusUpdated(any(), argThat(status -> status.getStatus() == ThingStatus.ONLINE));
    }

    @Test
    void silentSensorKeepsItsChannels() {
        // a sensor out of reach reports no values; its channels must stay until it is heard again
        handler.updateMeasuredValues(List.of(moisture));
        handler.updateSensorState(device(0));
        for (int i = 0; i <= REMOVAL_THRESHOLD; i++) {
            handler.updateMeasuredValues(List.of());
        }
        Assertions.assertThat(currentChannelIds()).contains("moisture-soil-channel");
    }
}
