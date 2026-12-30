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
package org.openhab.binding.mqtt.generic.values;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.mqtt.generic.IgnoreType;
import org.openhab.binding.mqtt.generic.mapping.ColorMode;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.OpenClosedType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.RewindFastforwardType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.Command;
import org.openhab.core.types.TypeParser;
import org.openhab.core.types.UnDefType;

/**
 * Test cases for the value classes. They should throw exceptions if the wrong command type is used
 * for an update. The percent value class should raise an exception if the value is out of range.
 *
 * The on/off value class should accept a multitude of values including the custom defined ones.
 *
 * The string value class states are tested.
 *
 * @author David Graeff - Initial contribution
 */
@NonNullByDefault
public class ValueTests {
    private Command p(Value v, String str) {
        return Objects.requireNonNull(TypeParser.parseCommand(v.getSupportedCommandTypes(), str));
    }

    @Test
    public void missingStateAndRecovery() {
        TextValue value = new TextValue();
        assertThat(value.getChannelState(), is(UnDefType.NULL));

        value.update(new StringType("before reset"));
        value.resetState();
        assertThat(value.getChannelState(), is(UnDefType.NULL));

        value.update(new StringType("after reset"));
        assertThat(value.getChannelState(), is(new StringType("after reset")));
    }

    @Test
    public void colorCommandsWithUndefinedState() {
        ColorValue value = new ColorValue(ColorMode.HSB, "fancyON", "fancyOFF", 77);
        for (UnDefType state : UnDefType.values()) {
            value.update(state);
            assertThat(value.parseCommand(OnOffType.ON), is(new HSBType("0,0,77")));
            assertThat(value.parseCommand(OnOffType.OFF), is(new HSBType("0,0,0")));
            assertThat(value.parseCommand(new PercentType(42)), is(new HSBType("0,0,42")));
            assertThat(value.parseCommand(new StringType("fancyON")), is(new HSBType("0,0,77")));
            assertThat(value.parseCommand(new StringType("fancyOFF")), is(new HSBType("0,0,0")));
            HSBType color = new HSBType("120,50,60");
            value.update(value.parseCommand(color));
            assertThat(value.getChannelState(), is(color));
            assertThat(value.parseCommand(new PercentType(42)), is(new HSBType("120,50,42")));
        }
    }

    @Test
    public void illegalTextStateUpdate() {
        TextValue v = new TextValue("one,two".split(","));
        assertThrows(IllegalArgumentException.class, () -> v.parseCommand(p(v, "three")));
    }

    @Test
    public void textStateUpdate() {
        TextValue v = new TextValue("one,two".split(","));
        v.parseCommand(p(v, "one"));
    }

    @Test
    public void colorUpdate() {
        ColorValue v = new ColorValue(ColorMode.RGB, "fancyON", "fancyOFF", 77);
        v.update(v.parseCommand(p(v, "255,255,255")));

        HSBType hsb = v.parseCommand(p(v, "OFF"));
        assertThat(hsb.getBrightness().intValue(), is(0));
        v.update(hsb);
        hsb = v.parseCommand(p(v, "ON"));
        assertThat(hsb.getBrightness().intValue(), is(77));

        hsb = v.parseCommand(p(v, "0"));
        assertThat(hsb.getBrightness().intValue(), is(0));
        hsb = v.parseCommand(p(v, "1"));
        assertThat(hsb.getBrightness().intValue(), is(1));

        assertThat(v.parseMessage(new StringType("")), is(UnDefType.NULL));
    }

    @Test
    public void illegalColorUpdate() {
        ColorValue v = new ColorValue(ColorMode.RGB, null, null, 10);
        assertThrows(IllegalArgumentException.class, () -> v.parseCommand(p(v, "255,255,abc")));
    }

    @Test
    public void illegalNumberCommand() {
        NumberValue v = new NumberValue(null, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> v.parseCommand(OnOffType.OFF));
    }

    @Test
    public void illegalPercentCommand() {
        PercentageValue v = new PercentageValue(null, null, null, null, null, null);
        assertThrows(IllegalStateException.class, () -> v.parseCommand(new StringType("demo")));
    }

    @Test
    public void illegalOnOffCommand() {
        OnOffValue v = new OnOffValue(null, null);
        assertThrows(IllegalArgumentException.class, () -> v.parseCommand(new DecimalType(101.0)));
    }

    @Test
    public void illegalPercentUpdate() {
        PercentageValue v = new PercentageValue(null, null, null, null, null, null);
        assertThrows(IllegalArgumentException.class, () -> v.parseCommand(new DecimalType(101.0)));
    }

    @Test
    public void onoffUpdate() {
        OnOffValue v = new OnOffValue("fancyON", "fancyOff");

        // Test with command
        assertThat(v.parseCommand(OnOffType.OFF), is(OnOffType.OFF));
        assertThat(v.parseCommand(OnOffType.ON), is(OnOffType.ON));

        // Test with string, representing the command
        assertThat(v.parseCommand(new StringType("OFF")), is(OnOffType.OFF));
        assertThat(v.parseCommand(new StringType("ON")), is(OnOffType.ON));

        // Test with custom string, setup in the constructor
        assertThat(v.parseCommand(new StringType("fancyOff")), is(OnOffType.OFF));
        assertThat(v.parseCommand(new StringType("fancyON")), is(OnOffType.ON));

        // Test basic formatting
        assertThat(v.getMQTTpublishValue(OnOffType.ON, null), is("fancyON"));
        assertThat(v.getMQTTpublishValue(OnOffType.OFF, null), is("fancyOff"));

        // Test custom formatting
        assertThat(v.getMQTTpublishValue(OnOffType.OFF, "=%s"), is("=fancyOff"));
        assertThat(v.getMQTTpublishValue(OnOffType.ON, "=%s"), is("=fancyON"));

        assertThat(v.parseMessage(new StringType("")), is(UnDefType.NULL));
    }

    @Test
    public void onoffMultiStates() {
        OnOffValue v = new OnOffValue(new String[] { "LOCKED" }, new String[] { "UNLOCKED", "JAMMED" }, "LOCK",
                "UNLOCK");

        assertThat(v.parseCommand(new StringType("LOCKED")), is(OnOffType.ON));
        assertThat(v.parseCommand(new StringType("UNLOCKED")), is(OnOffType.OFF));
        assertThat(v.parseCommand(new StringType("JAMMED")), is(OnOffType.OFF));
    }

    @Test
    public void openCloseState() {
        OpenCloseValue value = new OpenCloseValue("fancyON", "fancyOff");

        assertThat(value.getSupportedCommandTypes(), is(List.of(StringType.class)));
        assertThat(value.parseMessage(new StringType("CLOSED")), is(OpenClosedType.CLOSED));
        assertThat(value.parseMessage(new StringType("OPEN")), is(OpenClosedType.OPEN));
        assertThat(value.parseMessage(new StringType("fancyOff")), is(OpenClosedType.CLOSED));
        assertThat(value.parseMessage(new StringType("fancyON")), is(OpenClosedType.OPEN));
        assertThat(value.parseMessage(new StringType("")), is(UnDefType.NULL));
        assertThrows(IllegalArgumentException.class, () -> value.parseCommand(new StringType("OPEN")));
    }

    @Test
    public void numberUpdate() {
        NumberValue v = new NumberValue(null, null, new BigDecimal(10), Units.WATT);

        // Test with command with units
        Command command = Objects.requireNonNull(v.parseCommand(new QuantityType<>(20, Units.WATT)));
        assertThat(command, is(new QuantityType<>(20, Units.WATT)));
        assertThat(v.getMQTTpublishValue(command, null), is("20"));
        command = Objects.requireNonNull(v.parseCommand(new QuantityType<>(20, MetricPrefix.KILO(Units.WATT))));
        assertThat(command, is(new QuantityType<>(20, MetricPrefix.KILO(Units.WATT))));
        assertThat(v.getMQTTpublishValue(command, null), is("20000"));

        // Test with command without units
        command = Objects.requireNonNull(v.parseCommand(new QuantityType<>("20")));
        assertThat(command, is(new QuantityType<>(20, Units.WATT)));
        assertThat(v.getMQTTpublishValue(command, null), is("20"));

        assertThat(v.parseMessage(new StringType("NaN")), is(UnDefType.UNDEF));
        assertThat(v.parseMessage(new StringType("nan")), is(UnDefType.UNDEF));
        assertThat(v.parseMessage(new StringType("-NaN")), is(UnDefType.UNDEF));
        assertThat(v.parseMessage(new StringType("-nan")), is(UnDefType.UNDEF));

        assertThat(v.parseMessage(new StringType("")), is(UnDefType.NULL));
    }

    @Test
    public void numberUpdateMireds() {
        NumberValue v = new NumberValue(null, null, new BigDecimal(10), Units.MIRED);

        Command command = Objects.requireNonNull(v.parseCommand(new QuantityType<>(2700, Units.KELVIN)));
        assertThat(v.getMQTTpublishValue(command, "%.0f"), is("370"));
    }

    @Test
    public void numberPercentageUpdate() {
        NumberValue v = new NumberValue(null, null, new BigDecimal(10), Units.PERCENT);

        // Test with command with units
        Command command = Objects.requireNonNull(v.parseCommand(new QuantityType<>(20, Units.PERCENT)));
        assertThat(command, is(new QuantityType<>(20, Units.PERCENT)));
        assertThat(v.getMQTTpublishValue(command, null), is("20"));

        // Test with command with units.ONE
        command = Objects.requireNonNull(v.parseCommand(new QuantityType<>("0.2")));
        assertThat(command, is(new QuantityType<>(20, Units.PERCENT)));
        assertThat(v.getMQTTpublishValue(command, null), is("20"));

        // Test with command with DecimalType
        command = Objects.requireNonNull(v.parseCommand(new DecimalType(20)));
        assertThat(command, is(new QuantityType<>(20, Units.PERCENT)));
        assertThat(v.getMQTTpublishValue(command, null), is("20"));
    }

    @Test
    public void numberDimension() {
        NumberValue v = new NumberValue(null, null, new BigDecimal(10), Units.MIRED);
        assertThat(v.getItemType(), is("Number:Temperature"));
    }

    @Test
    public void rollershutterUpdateWithStrings() {
        RollershutterValue v = new RollershutterValue("fancyON", "fancyOff", "fancyStop");
        // Test with UP/DOWN/STOP command
        assertThat(v.parseCommand(UpDownType.UP), is(UpDownType.UP));
        assertThat(v.getMQTTpublishValue(UpDownType.UP, null), is("fancyON"));
        assertThat(v.parseCommand(UpDownType.DOWN), is(UpDownType.DOWN));
        assertThat(v.getMQTTpublishValue(UpDownType.DOWN, null), is("fancyOff"));
        assertThat(v.parseCommand(StopMoveType.STOP), is(StopMoveType.STOP));
        assertThat(v.getMQTTpublishValue(StopMoveType.STOP, null), is("fancyStop"));

        // Test with custom string
        assertThat(v.parseCommand(new StringType("fancyON")), is(UpDownType.UP));
        assertThat(v.parseCommand(new StringType("fancyOff")), is(UpDownType.DOWN));

        // Test with exact percent
        Command command = new PercentType(27);
        assertThat(v.parseCommand(command), is(command));
        assertThat(v.getMQTTpublishValue(command, null), is("27"));

        // Test formatting 0/100
        assertThat(v.getMQTTpublishValue(PercentType.ZERO, null), is("fancyON"));
        assertThat(v.getMQTTpublishValue(PercentType.HUNDRED, null), is("fancyOff"));

        // Test parsing from MQTT
        assertThat(v.parseMessage(new StringType("fancyON")), is(UpDownType.UP));
        assertThat(v.parseMessage(new StringType("fancyOff")), is(UpDownType.DOWN));

        assertThat(v.parseMessage(new StringType("")), is(UnDefType.NULL));
    }

    @Test
    public void rollershutterUpdateWithDiscreteCommandAndStateStrings() {
        RollershutterValue v = new RollershutterValue("OPEN", "CLOSE", "STOP", "open", "closed", false, true);
        // Test with UP/DOWN/STOP command
        assertThat(v.parseCommand(UpDownType.UP), is(UpDownType.UP));
        assertThat(v.getMQTTpublishValue(UpDownType.UP, null), is("OPEN"));
        assertThat(v.parseCommand(UpDownType.DOWN), is(UpDownType.DOWN));
        assertThat(v.getMQTTpublishValue(UpDownType.DOWN, null), is("CLOSE"));
        assertThat(v.parseCommand(StopMoveType.STOP), is(StopMoveType.STOP));
        assertThat(v.getMQTTpublishValue(StopMoveType.STOP, null), is("STOP"));

        // Test with custom string
        assertThat(v.parseCommand(new StringType("OPEN")), is(UpDownType.UP));
        assertThat(v.parseCommand(new StringType("CLOSE")), is(UpDownType.DOWN));

        // Test with exact percent
        Command command = new PercentType(27);
        assertThat(v.parseCommand(command), is(command));
        assertThat(v.getMQTTpublishValue(command, null), is("27"));

        // Test formatting 0/100
        assertThat(v.getMQTTpublishValue(PercentType.ZERO, null), is("OPEN"));
        assertThat(v.getMQTTpublishValue(PercentType.HUNDRED, null), is("CLOSE"));

        // Test parsing from MQTT
        assertThat(v.parseMessage(new StringType("open")), is(UpDownType.UP));
        assertThat(v.parseMessage(new StringType("closed")), is(UpDownType.DOWN));
    }

    @Test
    public void rollershutterUpdateWithOutStrings() {
        RollershutterValue v = new RollershutterValue(null, null, "fancyStop");
        // Test with command
        assertThat(v.parseCommand(UpDownType.UP), is(PercentType.ZERO));
        assertThat(v.parseCommand(UpDownType.DOWN), is(PercentType.HUNDRED));

        // Test with custom string
        // Test formatting 0/100
        assertThat(v.getMQTTpublishValue(PercentType.ZERO, null), is("0"));
        assertThat(v.getMQTTpublishValue(PercentType.HUNDRED, null), is("100"));
    }

    @Test
    public void playerDefaultStrings() {
        PlayerValue v = new PlayerValue();
        assertThat(v.getItemType(), is("Player"));

        // Commands from the item are passed through and published as their names
        assertThat(v.parseCommand(PlayPauseType.PLAY), is(PlayPauseType.PLAY));
        assertThat(v.getMQTTpublishValue(PlayPauseType.PLAY, null), is("PLAY"));
        assertThat(v.getMQTTpublishValue(PlayPauseType.PAUSE, null), is("PAUSE"));
        assertThat(v.getMQTTpublishValue(NextPreviousType.NEXT, null), is("NEXT"));
        assertThat(v.getMQTTpublishValue(NextPreviousType.PREVIOUS, null), is("PREVIOUS"));
        assertThat(v.getMQTTpublishValue(RewindFastforwardType.REWIND, null), is("REWIND"));
        assertThat(v.getMQTTpublishValue(RewindFastforwardType.FASTFORWARD, null), is("FASTFORWARD"));

        // Incoming MQTT payloads are parsed as strings and mapped
        assertThat(p(v, "PLAY"), is(new StringType("PLAY")));
        assertThat(v.parseMessage(new StringType("PLAY")), is(PlayPauseType.PLAY));
        assertThat(v.parseMessage(new StringType("PAUSE")), is(PlayPauseType.PAUSE));
        assertThat(v.parseMessage(new StringType("NEXT")), is(NextPreviousType.NEXT));
        assertThat(v.parseMessage(new StringType("PREVIOUS")), is(NextPreviousType.PREVIOUS));
        assertThat(v.parseMessage(new StringType("REWIND")), is(RewindFastforwardType.REWIND));
        assertThat(v.parseMessage(new StringType("FASTFORWARD")), is(RewindFastforwardType.FASTFORWARD));
        assertThat(v.parseMessage(new StringType("")), is(UnDefType.NULL));
    }

    @Test
    public void playerCustomStrings() {
        PlayerValue v = new PlayerValue("start", "halt", "skip", "back", "rw", "ff");

        assertThat(v.getMQTTpublishValue(PlayPauseType.PLAY, null), is("start"));
        assertThat(v.getMQTTpublishValue(PlayPauseType.PAUSE, null), is("halt"));
        assertThat(v.getMQTTpublishValue(NextPreviousType.NEXT, null), is("skip"));
        assertThat(v.getMQTTpublishValue(NextPreviousType.PREVIOUS, null), is("back"));
        assertThat(v.getMQTTpublishValue(RewindFastforwardType.REWIND, null), is("rw"));
        assertThat(v.getMQTTpublishValue(RewindFastforwardType.FASTFORWARD, null), is("ff"));

        assertThat(v.parseMessage(new StringType("start")), is(PlayPauseType.PLAY));
        assertThat(v.parseMessage(new StringType("halt")), is(PlayPauseType.PAUSE));
        assertThat(v.parseMessage(new StringType("skip")), is(NextPreviousType.NEXT));
        assertThat(v.parseMessage(new StringType("back")), is(NextPreviousType.PREVIOUS));
        assertThat(v.parseMessage(new StringType("rw")), is(RewindFastforwardType.REWIND));
        assertThat(v.parseMessage(new StringType("ff")), is(RewindFastforwardType.FASTFORWARD));

        // The default names are not recognised once custom strings are configured
        assertThrows(IllegalArgumentException.class, () -> v.parseMessage(new StringType("PLAY")));
    }

    @Test
    public void playerRejectsInvalidCommands() {
        PlayerValue v = new PlayerValue();
        assertThrows(IllegalArgumentException.class, () -> v.parseCommand(OnOffType.ON));
        assertThrows(IllegalArgumentException.class, () -> v.parseCommand(new StringType("foo")));
    }

    @Test
    public void percentCalc() {
        PercentageValue v = new PercentageValue(new BigDecimal(10.0), new BigDecimal(110.0), new BigDecimal(1.0), null,
                null, null);
        assertThat(v.createStateDescription(false).build().getStep(), is(new BigDecimal(1)));

        assertThat(v.parseCommand(new DecimalType("110.0")), is(PercentType.HUNDRED));
        assertThat(v.getMQTTpublishValue(PercentType.HUNDRED, null), is("110"));
        assertThat(v.parseCommand(new DecimalType(10.0)), is(PercentType.ZERO));
        assertThat(v.getMQTTpublishValue(PercentType.ZERO, null), is("10"));

        v.update(OnOffType.OFF);

        assertThat(v.parseCommand(OnOffType.ON), is(OnOffType.ON));
        assertThat(v.getMQTTpublishValue(OnOffType.ON, null), is("110"));
        assertThat(v.parseCommand(OnOffType.OFF), is(OnOffType.OFF));
        assertThat(v.getMQTTpublishValue(OnOffType.OFF, null), is("10"));
    }

    @Test
    public void percentFormatOverride() {
        PercentageValue v = new PercentageValue(BigDecimal.ZERO, new BigDecimal(3.0), null, null, null, "%.0f");
        assertThat(v.createStateDescription(false).build().getStep(),
                is(new BigDecimal(100).divide(new BigDecimal(3), MathContext.DECIMAL128)));
        assertThat(v.getMQTTpublishValue(PercentType.HUNDRED, null), is("3"));
        assertThat(v.getMQTTpublishValue(PercentType.valueOf("67"), null), is("2"));
        assertThat(v.getMQTTpublishValue(PercentType.valueOf("33"), null), is("1"));
        assertThat(v.getMQTTpublishValue(PercentType.ZERO, null), is("0"));
    }

    @Test
    public void percentMQTTValue() {
        PercentageValue v = new PercentageValue(null, null, null, null, null, null);
        assertThat(v.parseCommand(new DecimalType("10.10000")), is(new PercentType("10.1")));
        assertThat(v.getMQTTpublishValue(new PercentType("10.1"), null), is("10.1"));
        Command command;
        for (int i = 0; i <= 100; i++) {
            command = v.parseCommand(new DecimalType(i));
            assertThat(v.getMQTTpublishValue(command, null), is("" + i));
        }

        assertThat(v.parseMessage(new StringType("")), is(UnDefType.NULL));
    }

    @Test
    public void percentCustomOnOff() {
        PercentageValue v = new PercentageValue(new BigDecimal("0.0"), new BigDecimal("100.0"), new BigDecimal("1.0"),
                "on", "off", null);
        assertThat(v.parseCommand(new StringType("on")), is(OnOffType.ON));
        assertThat(v.getMQTTpublishValue(OnOffType.ON, "%s"), is("on"));
        assertThat(v.parseCommand(new StringType("off")), is(OnOffType.OFF));
        assertThat(v.getMQTTpublishValue(OnOffType.OFF, "%s"), is("off"));
    }

    @Test
    public void percentInvert() {
        PercentageValue v = new PercentageValue(BigDecimal.ZERO, BigDecimal.valueOf(100), BigDecimal.ONE, null, null,
                null, true);

        assertThat(v.parseMessage(new DecimalType("0")), is(PercentType.HUNDRED));
        assertThat(v.parseMessage(new DecimalType("25")), is(new PercentType(75)));
        assertThat(v.parseMessage(new DecimalType("100")), is(PercentType.ZERO));
        assertThat(v.getMQTTpublishValue(PercentType.ZERO, null), is("100"));
        assertThat(v.getMQTTpublishValue(new PercentType(25), null), is("75"));
        assertThat(v.getMQTTpublishValue(PercentType.HUNDRED, null), is("0"));

        v.update(new PercentType(50));
        assertThat(v.parseCommand(IncreaseDecreaseType.INCREASE), is(new PercentType(51)));
        assertThat(v.parseCommand(IncreaseDecreaseType.DECREASE), is(new PercentType(49)));
        assertThat(v.parseCommand(UpDownType.UP), is(new PercentType(51)));
        assertThat(v.parseCommand(UpDownType.DOWN), is(new PercentType(49)));

        assertThat(v.parseMessage(IncreaseDecreaseType.INCREASE), is(new PercentType(49)));
        assertThat(v.parseMessage(IncreaseDecreaseType.DECREASE), is(new PercentType(51)));
        assertThat(v.parseMessage(UpDownType.UP), is(new PercentType(49)));
        assertThat(v.parseMessage(UpDownType.DOWN), is(new PercentType(51)));
    }

    @Test
    public void decimalCalc() {
        PercentageValue v = new PercentageValue(new BigDecimal("0.1"), new BigDecimal("1.0"), new BigDecimal("0.1"),
                null, null, null);
        assertThat(v.parseCommand(new DecimalType(1.0)), is(PercentType.HUNDRED));
        assertThat(v.parseCommand(new DecimalType(0.1)), is(PercentType.ZERO));
        PercentType command = (PercentType) v.parseCommand(new DecimalType(0.2));
        assertEquals(command.floatValue(), 11.11f, 0.01f);
    }

    @Test
    public void increaseDecreaseCalc() {
        PercentageValue v = new PercentageValue(new BigDecimal("1.0"), new BigDecimal("11.0"), new BigDecimal("0.5"),
                null, null, null);

        // Normal operation.
        PercentType command = (PercentType) v.parseCommand(new DecimalType("6.0"));
        assertEquals(command.floatValue(), 50.0f, 0.01f);
        v.update(command);
        command = (PercentType) v.parseCommand(IncreaseDecreaseType.INCREASE);
        assertEquals(command.floatValue(), 55.0f, 0.01f);
        command = (PercentType) v.parseCommand(IncreaseDecreaseType.DECREASE);
        assertEquals(command.floatValue(), 45.0f, 0.01f);

        // Lower limit.
        command = (PercentType) v.parseCommand(new DecimalType("1.1"));
        assertEquals(command.floatValue(), 1.0f, 0.01f);
        v.update(command);
        command = (PercentType) v.parseCommand(IncreaseDecreaseType.DECREASE);
        assertEquals(command.floatValue(), 0.0f, 0.01f);

        // Upper limit.
        command = (PercentType) v.parseCommand(new DecimalType("10.8"));
        assertEquals(command.floatValue(), 98.0f, 0.01f);
        v.update(command);
        command = (PercentType) v.parseCommand(IncreaseDecreaseType.INCREASE);
        assertEquals(command.floatValue(), 100.0f, 0.01f);
    }

    @Test
    public void upDownCalc() {
        PercentageValue v = new PercentageValue(new BigDecimal("1.0"), new BigDecimal("11.0"), new BigDecimal("0.5"),
                null, null, null);

        // Normal operation.
        PercentType command = (PercentType) v.parseCommand(new DecimalType("6.0"));
        assertEquals(command.floatValue(), 50.0f, 0.01f);
        v.update(command);
        command = (PercentType) v.parseCommand(UpDownType.UP);
        assertEquals(command.floatValue(), 55.0f, 0.01f);
        command = (PercentType) v.parseCommand(UpDownType.DOWN);
        assertEquals(command.floatValue(), 45.0f, 0.01f);

        // Lower limit.
        command = (PercentType) v.parseCommand(new DecimalType("1.1"));
        assertEquals(command.floatValue(), 1.0f, 0.01f);
        v.update(command);
        command = (PercentType) v.parseCommand(UpDownType.DOWN);
        assertEquals(command.floatValue(), 0.0f, 0.01f);

        // Upper limit.
        command = (PercentType) v.parseCommand(new DecimalType("10.8"));
        assertEquals(command.floatValue(), 98.0f, 0.01f);
        v.update(command);
        command = (PercentType) v.parseCommand(UpDownType.UP);
        assertEquals(command.floatValue(), 100.0f, 0.01f);
    }

    @Test
    public void percentCalcInvalid() {
        PercentageValue v = new PercentageValue(new BigDecimal(10.0), new BigDecimal(110.0), new BigDecimal(1.0), null,
                null, null);
        assertThrows(IllegalArgumentException.class, () -> v.parseCommand(new DecimalType(9.0)));
    }

    @Test
    public void textUpdate() {
        TextValue v = new TextValue();

        assertThat(v.parseMessage(new StringType("")), is(new StringType("")));
        assertThat(v.parseMessage(new StringType("NULL")), is(new StringType("NULL")));

        v.setNullValue("");
        assertThat(v.parseMessage(new StringType("")), is(UnDefType.NULL));
        assertThat(v.parseMessage(new StringType("NULL")), is(new StringType("NULL")));

        v.setNullValue("NULL");
        assertThat(v.parseMessage(new StringType("NULL")), is(UnDefType.NULL));
        assertThat(v.parseMessage(new StringType("")), is(new StringType("")));

        v.setIgnoreValue("IGNORE");
        assertThat(v.parseMessage(new StringType("IGNORE")), is(IgnoreType.SENTINEL));
    }
}
