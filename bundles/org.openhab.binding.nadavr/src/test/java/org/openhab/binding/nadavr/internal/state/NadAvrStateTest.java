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
package org.openhab.binding.nadavr.internal.state;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.*;
import static org.openhab.binding.nadavr.internal.NadAvrBindingConstants.*;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;

/**
 * Tests that {@link NadAvrState} turns device values into channel states, and reports only changes.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadAvrStateTest {

    private final Map<String, State> updates = new LinkedHashMap<>();

    private final NadAvrState state = new NadAvrState(new NadAvrStateChangedListener() {
        @Override
        public void stateChanged(String channelID, State newState) {
            updates.put(channelID, newState);
        }

        @Override
        public void connectionError(String errorMessage) {
        }
    });

    @Test
    void volumeInDecibelsAlsoSetsThePercentage() {
        state.setVolume(ZONE1, new BigDecimal("-40"));

        assertThat(updates.get(CHANNEL_MAIN_VOLUME_DB), is(new QuantityType<>(-40, Units.DECIBEL)));
        assertThat(updates.get(CHANNEL_MAIN_VOLUME), is(new PercentType(50)));
    }

    @Test
    void volumeRangeEndsAreZeroAndHundredPercent() {
        state.setVolume(ZONE2, new BigDecimal("19"));
        assertThat(updates.get(CHANNEL_ZONE2_VOLUME), is(PercentType.HUNDRED));

        state.setVolume(ZONE2, new BigDecimal("-99"));
        assertThat(updates.get(CHANNEL_ZONE2_VOLUME), is(PercentType.ZERO));
    }

    @Test
    void frequenciesHaveUnits() {
        state.setTunerFMFrequency(TUNER, new BigDecimal("105.7"));
        state.setTunerAMFrequency(TUNER, new BigDecimal("1010"));

        assertThat(updates.get(CHANNEL_TUNER_FM_FREQUENCY),
                is(new QuantityType<>(new BigDecimal("105.7"), MetricPrefix.MEGA(Units.HERTZ))));
        assertThat(updates.get(CHANNEL_TUNER_AM_FREQUENCY),
                is(new QuantityType<>(new BigDecimal("1010"), MetricPrefix.KILO(Units.HERTZ))));
    }

    @Test
    void sourceIsTheInputNumber() {
        state.setSource(ZONE2, 10);

        assertThat(updates.get(CHANNEL_ZONE2_SOURCE), is(new StringType("10")));
    }

    @Test
    void repeatedValueIsReportedOnce() {
        state.setPower(ZONE1, true);
        updates.clear();

        state.setPower(ZONE1, true);

        assertThat(updates, is(anEmptyMap()));
        assertThat(state.getStateForChannelID(CHANNEL_MAIN_POWER), is(OnOffType.ON));
    }

    @Test
    void sleepAndFmBlendComeFromTheirDevices() {
        state.setSleep(ZONE1, 30);
        state.setSleep(ZONE2, 60);
        state.setTunerFMBlend(TUNER, true);
        state.setTunerFMRdsName(TUNER, "ROCKIN'");

        assertThat(updates.get(CHANNEL_MAIN_SLEEP), is(new QuantityType<>(30, Units.MINUTE)));
        assertThat(updates.get(CHANNEL_TUNER_FM_BLEND), is(OnOffType.ON));
        assertThat(updates.get(CHANNEL_TUNER_FM_RDS_NAME), is(new StringType("ROCKIN'")));
        assertThat(updates.size(), is(3));
    }
}
