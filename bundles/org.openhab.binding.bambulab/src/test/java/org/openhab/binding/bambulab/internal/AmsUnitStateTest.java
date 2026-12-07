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

import static org.assertj.core.api.Assertions.assertThat;
import static org.openhab.binding.bambulab.internal.AmsUnitState.*;
import static org.openhab.core.library.unit.SIUnits.CELSIUS;
import static org.openhab.core.library.unit.Units.HOUR;
import static org.openhab.core.library.unit.Units.MINUTE;
import static org.openhab.core.library.unit.Units.PERCENT;
import static org.openhab.core.types.UnDefType.UNDEF;

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;

/**
 * The AMS unit's own values, from a P2S's AMS 2 Pro (reports of 2026-11-24 and 2026-12-07).
 *
 * @author Nanna Agesen - Initial contribution
 */
@NonNullByDefault
class AmsUnitStateTest {
    // not drying (2026-12-07): the printer sends -1 and an empty filament
    private final Map<String, Object> idle = Map.of("id", "0", "humidity", "5", "humidity_raw", "13", "temp", "29.7",
            "dry_time", 0.0, "dry_setting", Map.of("dry_duration", -1.0, "dry_filament", "", "dry_temperature", -1.0));

    // drying PETG (2026-11-24): 65 °C for 12 h, 672 min left
    private final Map<String, Object> drying = Map.of("id", "0", "humidity", "1", "humidity_raw", "21", "temp", "59.5",
            "dry_time", 672.0, "dry_setting",
            Map.of("dry_duration", 12.0, "dry_filament", "PETG", "dry_temperature", 65.0));

    @Test
    @DisplayName("humidity in %, the 1-5 index and the temperature inside the AMS")
    void unitValues() {
        assertThat(state(CHANNEL_HUMIDITY, idle)).contains(new QuantityType<>(13.0, PERCENT));
        assertThat(state(CHANNEL_HUMIDITY_INDEX, idle)).contains(new DecimalType(5));
        assertThat(state(CHANNEL_TEMPERATURE, idle)).contains(new QuantityType<>(29.7, CELSIUS));
    }

    @Test
    @DisplayName("while drying: the filament, the temperature, the duration and the time left")
    void dryingValues() {
        assertThat(state(CHANNEL_DRY_FILAMENT, drying)).contains(new StringType("PETG"));
        assertThat(state(CHANNEL_DRY_TEMPERATURE, drying)).contains(new QuantityType<>(65.0, CELSIUS));
        assertThat(state(CHANNEL_DRY_DURATION, drying)).contains(new QuantityType<>(12.0, HOUR));
        assertThat(state(CHANNEL_DRY_REMAINING, drying)).contains(new QuantityType<>(672.0, MINUTE));
    }

    @Test
    @DisplayName("not drying: -1 and the empty filament are UNDEF, not -1 °C or -1 h")
    void notDrying() {
        assertThat(state(CHANNEL_DRY_FILAMENT, idle)).contains(UNDEF);
        assertThat(state(CHANNEL_DRY_TEMPERATURE, idle)).contains(UNDEF);
        assertThat(state(CHANNEL_DRY_DURATION, idle)).contains(UNDEF);
        assertThat(state(CHANNEL_DRY_REMAINING, idle)).contains(new QuantityType<>(0.0, MINUTE));
    }

    @Test
    @DisplayName("a report without the keys (a delta, or an AMS that cannot dry) leaves the channels as they are")
    void absentKeys() {
        var bare = Map.<String, Object> of("id", "0");
        AmsUnitState.CHANNELS.forEach(channel -> assertThat(state(channel, bare)).as(channel).isEmpty());
    }

    @Test
    @DisplayName("every channel of the ams-unit group is served")
    void everyChannelServed() {
        AmsUnitState.CHANNELS.forEach(channel -> assertThat(state(channel, drying)).as(channel).isPresent());
    }
}
