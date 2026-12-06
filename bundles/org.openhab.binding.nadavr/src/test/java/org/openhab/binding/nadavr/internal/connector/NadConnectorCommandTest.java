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
package org.openhab.binding.nadavr.internal.connector;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.nadavr.internal.NadException;
import org.openhab.binding.nadavr.internal.nadcp.NadCommand.Prefix;
import org.openhab.binding.nadavr.internal.nadcp.NadUnsupportedCommandTypeException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.RefreshType;

/**
 * Tests the commands {@link NadConnector} sends for openHAB commands.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
class NadConnectorCommandTest {

    private final FakeNadConnector connector = new FakeNadConnector();

    @BeforeEach
    void connect() {
        connector.open();
        connector.setVerified();
    }

    @Test
    void volumePercentIsSentInDecibels() throws NadException, NadUnsupportedCommandTypeException {
        connector.sendVolumeCommand(PercentType.ZERO, Prefix.Main);
        connector.sendVolumeCommand(new PercentType(50), Prefix.Main);
        connector.sendVolumeCommand(PercentType.HUNDRED, Prefix.Main);

        assertThat(connector.sent(), contains("Main.Volume=-99", "Main.Volume=-40", "Main.Volume=19"));
    }

    @Test
    void volumeDecibelsAndStepsAreSentAsGiven() throws NadException, NadUnsupportedCommandTypeException {
        connector.sendVolumeCommand(new DecimalType(-20), Prefix.Zone2);
        connector.sendVolumeCommand(IncreaseDecreaseType.INCREASE, Prefix.Main);
        connector.sendVolumeCommand(IncreaseDecreaseType.DECREASE, Prefix.Main);

        assertThat(connector.sent(), contains("Zone2.Volume=-20", "Main.Volume+", "Main.Volume-"));
    }

    @Test
    void quantitiesAreConvertedToTheUnitOfTheDevice() throws NadException, NadUnsupportedCommandTypeException {
        connector.sendVolumeCommand(new QuantityType<>(-20, Units.DECIBEL), Prefix.Main);
        connector.sendTunerFmFrequencyCommand(new QuantityType<>(105700, MetricPrefix.KILO(Units.HERTZ)), Prefix.Tuner);
        connector.sendTunerFmFrequencyCommand(new DecimalType(new BigDecimal("98.1")), Prefix.Tuner);
        connector.sendTunerAmFrequencyCommand(new QuantityType<>(1010, MetricPrefix.KILO(Units.HERTZ)), Prefix.Tuner);
        connector.sendSleepCommand(new QuantityType<>(1, Units.HOUR), Prefix.Main);

        assertThat(connector.sent(), contains("Main.Volume=-20", "Tuner.FM.Frequency=105.7", "Tuner.FM.Frequency=98.1",
                "Tuner.AM.Frequency=1010", "Main.Sleep=60"));
    }

    @Test
    void quantityInAnotherDimensionIsRejected() {
        assertThrows(NadUnsupportedCommandTypeException.class,
                () -> connector.sendSleepCommand(new QuantityType<>(5, Units.DECIBEL), Prefix.Main));
    }

    @Test
    void numbersAreAcceptedAsText() throws NadException, NadUnsupportedCommandTypeException {
        connector.sendTunerXMChannelCommand(new StringType("23"), Prefix.Tuner);
        connector.sendSourceCommand(new StringType("4"), Prefix.Zone2);

        assertThat(connector.sent(), contains("Tuner.XM.Channel=23", "Zone2.Source=4"));
        assertThrows(NadUnsupportedCommandTypeException.class,
                () -> connector.sendTunerXMChannelCommand(new StringType("Jazz"), Prefix.Tuner));
    }

    @Test
    void refreshIsSentAsQuery() throws NadException, NadUnsupportedCommandTypeException {
        connector.sendVolumeCommand(RefreshType.REFRESH, Prefix.Main);
        connector.sendPowerCommand(RefreshType.REFRESH, Prefix.Zone2);

        assertThat(connector.sent(), contains("Main.Volume?", "Zone2.Power?"));
    }

    @Test
    void switchesAreSentAsOnOff() throws NadException, NadUnsupportedCommandTypeException {
        connector.sendPowerCommand(OnOffType.ON, Prefix.Zone2);
        connector.sendMuteCommand(OnOffType.OFF, Prefix.Main);
        connector.sendTunerFmBlendCommand(OnOffType.ON, Prefix.Tuner);

        assertThat(connector.sent(), contains("Zone2.Power=On", "Main.Mute=Off", "Tuner.FM.Blend=On"));
    }

    @Test
    void sleepIsLimitedToTheRangeOfTheDevice() throws NadException, NadUnsupportedCommandTypeException {
        connector.sendSleepCommand(new DecimalType(30), Prefix.Main);
        connector.sendSleepCommand(new DecimalType(120), Prefix.Main);

        assertThat(connector.sent(), contains("Main.Sleep=30", "Main.Sleep=90"));
    }

    @Test
    void unsupportedCommandIsRejected() {
        assertThrows(NadUnsupportedCommandTypeException.class,
                () -> connector.sendPowerCommand(new StringType("maybe"), Prefix.Main));
        assertThrows(NadUnsupportedCommandTypeException.class,
                () -> connector.sendTunerFmRdsNameCommand(OnOffType.ON, Prefix.Tuner));
    }
}
