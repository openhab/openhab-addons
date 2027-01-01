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
package org.openhab.binding.amazonechocontrol.internal.smarthome;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.openhab.binding.amazonechocontrol.internal.handler.SmartHomeDeviceHandler;
import org.openhab.binding.amazonechocontrol.internal.smarthome.InterfaceHandler.UpdateChannelResult;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.test.java.JavaTest;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Tests for {@link HandlerEndpointHealth}.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
class HandlerEndpointHealthTest extends JavaTest {
    @SuppressWarnings("null")
    private final SmartHomeDeviceHandler deviceHandler = mock(SmartHomeDeviceHandler.class);
    private final HandlerEndpointHealth handler = new HandlerEndpointHealth(deviceHandler);

    @BeforeEach
    void interceptLogger() {
        setupInterceptedLogger(HandlerEndpointHealth.class, LogLevel.WARN);
    }

    @AfterEach
    void releaseLogger() {
        stopInterceptedLogger(HandlerEndpointHealth.class);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = { //
            "{health: {state: OK}, levelPercentage: 80} | OFF", //
            "{health: {state: OK}, levelPercentage: 5} | OFF", //
            "{health: {state: WARNING}, levelPercentage: 80} | ON", //
            "{health: {state: CRITICAL}} | ON", //
            "{health: {state: UNKNOWN}, levelPercentage: 80} | OFF", //
            "{health: {state: UNKNOWN}, levelPercentage: 5} | ON", //
            "{health: {state: SOMETHING_NEW}, levelPercentage: 80} | OFF", //
            "{levelPercentage: 80} | OFF", //
            "{levelPercentage: 5} | ON" })
    @SuppressWarnings("null")
    void lowBatteryFollowsTheReportedState(String battery, OnOffType lowBattery) {
        reportBattery(battery);

        verify(deviceHandler).updateState("lowBattery", lowBattery);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{health: {state: UNKNOWN}}", "{health: {state: SOMETHING_NEW}}", "{health: {}}",
            "{health: null, levelPercentage: null}" })
    @SuppressWarnings("null")
    void lowBatteryIsUndefinedWithoutKnownStateAndLevel(String battery) {
        reportBattery(battery);

        verify(deviceHandler).updateState("lowBattery", UnDefType.UNDEF);
    }

    @Test
    @SuppressWarnings("null")
    void aMissingBatteryValueChangesNothing() {
        reportBattery("null");

        verify(deviceHandler, never()).updateState(any(), any());
    }

    @Test
    @SuppressWarnings("null")
    void theBatteryLevelIsReportedInPercent() {
        reportBattery("{health: {state: OK}, levelPercentage: 80}");

        verify(deviceHandler).updateState("batteryLevel", new QuantityType<>(80, Units.PERCENT));
    }

    @ParameterizedTest
    @ValueSource(strings = { "OK", "WARNING", "CRITICAL", "UNKNOWN" })
    void aKnownBatteryStateIsNotLogged(String state) {
        reportBattery("{health: {state: " + state + "}}");

        assertNoLogMessage(HandlerEndpointHealth.class);
    }

    @Test
    void anUnknownBatteryStateIsLoggedOnce() {
        when(deviceHandler.getId()).thenReturn("sensor");

        reportBattery("{health: {state: SOMETHING_NEW}}");
        assertLogMessage(HandlerEndpointHealth.class, LogLevel.WARN,
                "Ignoring unknown battery state SOMETHING_NEW of device sensor");

        releaseLogger();
        interceptLogger();
        reportBattery("{health: {state: SOMETHING_NEW}}");
        assertNoLogMessage(HandlerEndpointHealth.class);
    }

    private void reportBattery(String battery) {
        JsonObject state = new JsonObject();
        state.addProperty("name", "batteryState");
        state.add("value", JsonParser.parseString(battery));
        handler.updateChannels(HandlerEndpointHealth.INTERFACE, List.of(state), new UpdateChannelResult());
    }
}
