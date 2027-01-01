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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.openhab.binding.amazonechocontrol.internal.connection.Connection;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeCapability;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeCapability.Properties;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeCapability.Properties.Property;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeDevice;
import org.openhab.binding.amazonechocontrol.internal.handler.SmartHomeDeviceHandler;
import org.openhab.binding.amazonechocontrol.internal.smarthome.InterfaceHandler.UpdateChannelResult;
import org.openhab.core.library.types.IncreaseDecreaseType;

import com.google.gson.JsonObject;

/**
 * Tests that INCREASE and DECREASE change the last known value of a device by one percent.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
class IncreaseDecreaseCommandTest {

    static Stream<Arguments> steps() {
        return Stream
                .of(steps(HandlerBrightnessController::new, "brightness", "setBrightness", 0.51f, 0.49f, 1f, 0f),
                        steps(HandlerPowerLevelController::new, "powerLevel", "setPowerLevel", 0.51f, 0.49f, 1f, 0f),
                        steps(HandlerPercentageController::new, "percentage", "setPercentage", 51, 49, 100, 0))
                .flatMap(steps -> steps);
    }

    private static Stream<Arguments> steps(Function<SmartHomeDeviceHandler, InterfaceHandler> handler, String property,
            String action, Number oneUp, Number oneDown, Number highest, Number lowest) {
        return Stream.of( //
                Arguments.of(handler, property, action, 50, IncreaseDecreaseType.INCREASE, oneUp),
                Arguments.of(handler, property, action, 50, IncreaseDecreaseType.DECREASE, oneDown),
                Arguments.of(handler, property, action, 100, IncreaseDecreaseType.INCREASE, highest),
                Arguments.of(handler, property, action, 0, IncreaseDecreaseType.DECREASE, lowest));
    }

    @ParameterizedTest
    @MethodSource("steps")
    @SuppressWarnings("null")
    void stepIsSentRelativeToTheLastValue(Function<SmartHomeDeviceHandler, InterfaceHandler> creator, String property,
            String action, int lastValue, IncreaseDecreaseType command, Number expected) throws Exception {
        Connection connection = mock(Connection.class);
        InterfaceHandler handler = creator.apply(mock(SmartHomeDeviceHandler.class));
        handler.updateChannels(property, List.of(state(property, lastValue)), new UpdateChannelResult());

        assertTrue(handler.handleCommand(connection, new JsonSmartHomeDevice(), "entity-1",
                List.of(capabilityWith(property)), property, command));

        verify(connection).smartHomeCommand("entity-1", action, Map.of(property, expected));
    }

    static Stream<Arguments> twoSteps() {
        return Stream.of(twoSteps(HandlerBrightnessController::new, "brightness", "setBrightness", 0.52f),
                twoSteps(HandlerPowerLevelController::new, "powerLevel", "setPowerLevel", 0.52f),
                twoSteps(HandlerPercentageController::new, "percentage", "setPercentage", 52));
    }

    private static Arguments twoSteps(Function<SmartHomeDeviceHandler, InterfaceHandler> handler, String property,
            String action, Number twoUp) {
        return Arguments.of(handler, property, action, twoUp);
    }

    @ParameterizedTest
    @MethodSource("twoSteps")
    @SuppressWarnings("null")
    void secondStepStartsAtTheFirst(Function<SmartHomeDeviceHandler, InterfaceHandler> creator, String property,
            String action, Number expected) throws Exception {
        Connection connection = mock(Connection.class);
        InterfaceHandler handler = creator.apply(mock(SmartHomeDeviceHandler.class));
        handler.updateChannels(property, List.of(state(property, 50)), new UpdateChannelResult());

        for (int step = 0; step < 2; step++) {
            handler.handleCommand(connection, new JsonSmartHomeDevice(), "entity-1", List.of(capabilityWith(property)),
                    property, IncreaseDecreaseType.INCREASE);
        }

        verify(connection).smartHomeCommand("entity-1", action, Map.of(property, expected));
    }

    @ParameterizedTest
    @MethodSource("twoSteps")
    @SuppressWarnings("null")
    void stepWithoutAKnownValueSendsNothing(Function<SmartHomeDeviceHandler, InterfaceHandler> creator, String property)
            throws Exception {
        Connection connection = mock(Connection.class);
        InterfaceHandler handler = creator.apply(mock(SmartHomeDeviceHandler.class));

        assertFalse(handler.handleCommand(connection, new JsonSmartHomeDevice(), "entity-1",
                List.of(capabilityWith(property)), property, IncreaseDecreaseType.INCREASE));

        verifyNoInteractions(connection);
    }

    private static JsonObject state(String property, int value) {
        JsonObject state = new JsonObject();
        state.addProperty("name", property);
        state.addProperty("value", value);
        return state;
    }

    private static JsonSmartHomeCapability capabilityWith(String name) {
        Property property = new Property();
        property.name = name;
        Properties properties = new Properties();
        properties.supported = List.of(property);
        JsonSmartHomeCapability capability = new JsonSmartHomeCapability();
        capability.properties = properties;
        return capability;
    }
}
