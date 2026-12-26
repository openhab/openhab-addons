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
package org.openhab.binding.threedprinter.internal.channel;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * @author Martin Grześlowski - Initial contribution
 */
class ChannelDiscoveryTest {
    @Test
    void discoversIndependentComponentsAndStableGroupsAcrossConfigurationChanges() {
        var sut = new ChannelDiscovery();
        var components = sut.discover(Set.of("extruder", "extruder1", "heater_bed", "heater_generic chamber",
                "temperature_sensor ambient", "temperature_fan enclosure", "fan", "heater_fan hotend",
                "fan_generic filter", "filament_switch_sensor runout", "filament_motion_sensor runout", "mcu",
                "mcu toolhead", "print_stats", "unknown"));
        assertEquals(11, components.components().size());
        assertEquals(Set.of("mcu", "mcu toolhead"), components.microcontrollers());
        assertTrue(components.subscription().get("extruder1").isJsonNull());
        assertFalse(components.subscription().has("unknown"));
        var subset = sut.discover(Set.of("extruder1", "temperature_sensor ambient", "fan_generic filter"));
        assertTrue(components.components().containsAll(subset.components()));
        assertEquals(3, subset.components().size());
        var readonly = components.components().stream().filter(c -> "heater_fan hotend".equals(c.object())).findFirst()
                .orElseThrow();
        assertTrue(
                ChannelStates.dynamicChannels(readonly).stream().anyMatch(c -> c.type().equals("fan-speed-readonly")));
        var writable = subset.components().stream().filter(c -> "fan_generic filter".equals(c.object())).findFirst()
                .orElseThrow();
        assertTrue(
                ChannelStates.dynamicChannels(writable).stream().anyMatch(c -> c.type().equals("klipper-fan-speed")));
    }
}
