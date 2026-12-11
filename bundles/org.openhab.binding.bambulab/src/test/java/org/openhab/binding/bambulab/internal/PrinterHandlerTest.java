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
package org.openhab.binding.bambulab.internal;

import static java.util.Arrays.stream;
import static java.util.function.Predicate.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.openhab.binding.bambulab.internal.BambuLabBindingConstants.PrinterChannel.*;
import static pl.grzeslowski.jbambuapi.mqtt.PrinterClient.Channel.LedControlCommand.LedNode.CHAMBER_LIGHT;
import static pl.grzeslowski.jbambuapi.mqtt.PrinterClient.Channel.LedControlCommand.LedNode.WORK_LIGHT;
import static pl.grzeslowski.jbambuapi.mqtt.PrinterClient.Channel.LedControlCommand.off;
import static pl.grzeslowski.jbambuapi.mqtt.PrinterClient.Channel.LedControlCommand.on;
import static pl.grzeslowski.jbambuapi.mqtt.PrinterClient.Channel.PrintSpeedCommand.*;

import java.math.BigDecimal;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.bambulab.internal.BambuLabBindingConstants.PrinterChannel;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import pl.grzeslowski.jbambuapi.mqtt.PrinterClient;
import pl.grzeslowski.jbambuapi.mqtt.PrinterClient.Channel.Command;
import pl.grzeslowski.jbambuapi.mqtt.PrinterClient.Channel.PrintSpeedCommand;
import pl.grzeslowski.jbambuapi.mqtt.Report;

/**
 * @author Martin Grześlowski - Initial contribution
 */
@ExtendWith(MockitoExtension.class)
@NonNullByDefault
class PrinterHandlerTest {
    Bridge thing = mock(Bridge.class);
    @Spy
    PrinterHandler printerHandler = new PrinterHandler(thing, mock(HttpClient.class));

    @BeforeEach
    void setUp() {
        lenient().when(thing.getConfiguration()).thenReturn(new Configuration());
        lenient().doNothing().when(printerHandler).sendCommand(any(Command.class));
    }

    @ParameterizedTest(name = "Should handle {0} command for {1} channel and send {2}")
    @MethodSource
    public void testSendLightCommand(OnOffType command, PrinterChannel channel, Command sendCommand) {
        // Given
        var channelUID = new ChannelUID("bambulab:printer:test:" + channel);

        // When
        printerHandler.handleCommand(channelUID, command);

        // Then
        verify(printerHandler).sendCommand(eq(sendCommand));
    }

    static Stream<Arguments> testSendLightCommand() {
        return Stream.of(//
                Arguments.of(OnOffType.ON, CHANNEL_LED_CHAMBER_LIGHT, on(CHAMBER_LIGHT)), //
                Arguments.of(OnOffType.OFF, CHANNEL_LED_CHAMBER_LIGHT, off(CHAMBER_LIGHT)), //
                Arguments.of(OnOffType.ON, CHANNEL_LED_WORK_LIGHT, on(WORK_LIGHT)), //
                Arguments.of(OnOffType.OFF, CHANNEL_LED_WORK_LIGHT, off(WORK_LIGHT)));
    }

    @Test
    @DisplayName("should send gcode command to a printer when command to CHANNEL_GCODE_FILE is sent")
    void testGCode() {
        // given
        var channelUID = new ChannelUID("bambulab:printer:test:" + CHANNEL_GCODE_FILE.getName());

        // when
        printerHandler.handleCommand(channelUID, new StringType("gcode-file"));

        // then
        verify(printerHandler).sendCommand(eq(new PrinterClient.Channel.GCodeFileCommand("gcode-file")));
    }

    @ParameterizedTest(name = "{index}: should accept StringType(\"{0}\") and send {1} command to a printer")
    @MethodSource
    void speedLevel(String speedLevel, PrintSpeedCommand command) {
        // given
        var channelUID = new ChannelUID("bambulab:printer:test:" + CHANNEL_SPEED_LEVEL.getName());

        // when
        printerHandler.handleCommand(channelUID, new StringType(speedLevel));

        // then
        verify(printerHandler).sendCommand(eq(command));
    }

    static Stream<Arguments> speedLevel() {
        return Stream.of(SILENT, STANDARD, SPORT, LUDICROUS)//
                .map(command -> Arguments.of(command.getName(), command));
    }

    @ParameterizedTest(name = "Command to channel {0} should not invoke `client.sendCommand`")
    @MethodSource
    public void notImplementedCommands(PrinterChannel channel) {
        // Given
        var channelUID = new ChannelUID("bambulab:printer:test:" + channel);

        // When
        printerHandler.handleCommand(channelUID, OnOffType.ON);

        // Then
        verify(printerHandler, never()).sendCommand(any(Command.class));
        verify(printerHandler, never()).sendCommand(anyString());
    }

    static Stream<Arguments> notImplementedCommands() {
        return stream(PrinterChannel.values())//
                .filter(not(PrinterChannel::isSupportCommand))//
                .map(Arguments::of);
    }

    @Test
    @DisplayName("after a reconnect the AMS reports still reach the AMS handler")
    void amsSurvivesReconnect() throws Exception {
        // given an AMS registered with the printer
        var ams = mock(AmsDeviceHandler.class);
        when(ams.getAmsNumber()).thenReturn(1);
        printerHandler.childHandlerInitialized(ams, mock(Thing.class));
        doNothing().when(printerHandler).initialize();

        // when the connection is lost and made again
        printerHandler.reconnectNow();
        var report = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false).readValue(
                "{\"print\":{\"ams\":{\"ams\":[{\"id\":\"0\",\"humidity_raw\":\"5\",\"tray\":[]}]}}}", Report.class);
        printerHandler.newState(report, report);

        // then the AMS thing (which stayed ONLINE and is never initialized again) still gets its reports
        verify(ams).updateAms(any());
    }

    @Test
    @DisplayName("pushAllOnConnect off: no full report is requested when the connection is made")
    void noPushAllOnConnectWhenOff() {
        // a P2S refuses the unsigned "pushall" and shows "MQTT command verification failed" on its screen
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("pushAllOnConnect", false)));

        printerHandler.connectComplete(false);

        verify(printerHandler, after(1500).never()).refreshChannels();
    }

    @Test
    @DisplayName("by default the full report is requested when the connection is made")
    void pushAllOnConnectByDefault() {
        printerHandler.connectComplete(false);

        verify(printerHandler, timeout(3000)).refreshChannels();
    }

    private void minute(int reports) {
        for (var i = 0; i < reports; i++) {
            printerHandler.newState(null, null);
        }
        printerHandler.checkReportRate(30);
    }

    @Test
    @DisplayName("a connection that crawls for five minutes is made anew")
    void crawlingConnectionIsMadeAnew() {
        // a P2S after a moment of very bad WiFi: 3-17 late reports a minute instead of 55, for hours
        doNothing().when(printerHandler).reconnectNow();

        IntStream.of(9, 17, 3, 12).forEach(this::minute);
        verify(printerHandler, never()).reconnectNow();
        minute(9);

        verify(printerHandler).reconnectNow();
    }

    @Test
    @DisplayName("a steady rate, or a few bad minutes, leave the connection alone")
    void healthyConnectionIsLeftAlone() {
        IntStream.of(55, 54, 0, 0, 5, 12, 55, 0, 0, 0, 0, 54, 55).forEach(this::minute);

        verify(printerHandler, never()).reconnectNow();
    }

    @Test
    @DisplayName("the report rate is watched from the connection is made until it is closed")
    void reportRateIsWatchedWhileConnected() {
        when(thing.getConfiguration()).thenReturn(
                new Configuration(Map.of("pushAllOnConnect", false, "minReportsPerMinute", new BigDecimal(30))));
        doNothing().when(printerHandler).initialize();

        printerHandler.connectComplete(false);
        assertTrue(printerHandler.isReportRateWatched());
        printerHandler.reconnectNow();

        assertFalse(printerHandler.isReportRateWatched());
    }

    @Test
    @DisplayName("the report rate is not watched by default")
    void reportRateIsNotWatchedByDefault() {
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("pushAllOnConnect", false)));

        printerHandler.connectComplete(false);

        assertFalse(printerHandler.isReportRateWatched());
    }
}
