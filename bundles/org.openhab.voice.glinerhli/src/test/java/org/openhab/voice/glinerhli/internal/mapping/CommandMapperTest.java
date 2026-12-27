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
package org.openhab.voice.glinerhli.internal.mapping;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.text.MessageFormat;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

import javax.measure.quantity.Dimensionless;
import javax.measure.quantity.Temperature;
import javax.measure.quantity.Time;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.items.ColorItem;
import org.openhab.core.library.items.ContactItem;
import org.openhab.core.library.items.DateTimeItem;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.PlayerItem;
import org.openhab.core.library.items.RollershutterItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.ImperialUnits;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.types.Command;
import org.openhab.core.types.CommandDescriptionBuilder;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.UnrecoverableInterpretationException;
import org.openhab.voice.glinerhli.internal.I18nSupport;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.osgi.framework.Bundle;

/**
 * Unit tests for {@link CommandMapper} covering command resolution, German decimal/unit parsing,
 * {@code CommandDescription}/{@code StateDescription} option matching, clamping, and localized state formatting.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class CommandMapperTest {

    /** The items in these tests have no equipment, so that they are named by their own label. */
    private static final SpokenNames SPOKEN_NAMES = new SpokenNames(mock(ItemRegistry.class),
            mock(SemanticTagRegistry.class));

    private final CommandMapper mapper = new CommandMapper(createI18nSupport(), SPOKEN_NAMES);

    /**
     * Mocks {@link I18nSupport} to format the default (English) text, as openHAB's translation provider does for keys
     * without a translation.
     */
    private static I18nSupport createI18nSupport() {
        I18nSupport i18n = mock(I18nSupport.class);
        when(i18n.getText(any(Locale.class), anyString(), anyString(), any(Object[].class))).thenAnswer(invocation -> {
            Object[] arguments = invocation.getRawArguments();
            return MessageFormat.format((String) arguments[2], (Object[]) arguments[3]);
        });
        return i18n;
    }

    private @NonNullByDefault({}) UnitProvider unitProvider;

    @BeforeEach
    void setUp() {
        unitProvider = mock(UnitProvider.class);
        when(unitProvider.getUnit(Temperature.class)).thenReturn(SIUnits.CELSIUS);
    }

    @Test
    void mapsSwitchOnOff() throws InterpretationException {
        SwitchItem item = new SwitchItem("KitchenLight");
        Command on = mapper.mapCommand(new ParsedUtterance(Intent.TURN_ON, 0.9f, "light", "kitchen", null, false), item,
                Locale.ENGLISH);
        Command off = mapper.mapCommand(new ParsedUtterance(Intent.TURN_OFF, 0.9f, "light", "kitchen", null, false),
                item, Locale.ENGLISH);

        assertEquals(OnOffType.ON, on);
        assertEquals(OnOffType.OFF, off);
    }

    @Test
    void switchesThroughAnOnOrOffOption() throws InterpretationException {
        StringItem mode = spy(new StringItem("ThermostatMode"));
        var modeDesc = CommandDescriptionBuilder.create().withCommandOption(new CommandOption("off", "Off"))
                .withCommandOption(new CommandOption("heat", "Heat")).build();
        doReturn(modeDesc).when(mode).getCommandDescription(Locale.ENGLISH);
        ParsedUtterance turnOff = new ParsedUtterance(Intent.TURN_OFF, 0.9f, "thermostat", null, null, false);
        ParsedUtterance turnOn = new ParsedUtterance(Intent.TURN_ON, 0.9f, "thermostat", null, null, false);

        assertEquals(new StringType("off"), mapper.mapCommand(turnOff, mode, Locale.ENGLISH));
        assertThrows(InterpretationException.class, () -> mapper.mapCommand(turnOn, mode, Locale.ENGLISH));

        // By the localized label of the option
        NumberItem systemMode = spy(new NumberItem("SystemMode"));
        var systemModeDesc = StateDescriptionFragmentBuilder.create()
                .withOptions(List.of(new StateOption("0", "Aus"), new StateOption("4", "Heizen"))).build()
                .toStateDescription();
        doReturn(systemModeDesc).when(systemMode).getStateDescription(Locale.GERMAN);

        assertEquals(new DecimalType(0), mapper.mapCommand(turnOff, systemMode, Locale.GERMAN));
    }

    @Test
    void locksByOptionLabelOrTag() throws InterpretationException {
        ParsedUtterance lock = new ParsedUtterance(Intent.LOCK, 0.9f, "door", null, null, false);
        ParsedUtterance unlock = new ParsedUtterance(Intent.UNLOCK, 0.9f, "door", null, null, false);

        SwitchItem tagged = new SwitchItem("DoorLock");
        assertThrows(InterpretationException.class, () -> mapper.mapCommand(unlock, tagged, Locale.ENGLISH));
        tagged.addTag("Lock");
        assertEquals(OnOffType.ON, mapper.mapCommand(lock, tagged, Locale.ENGLISH));
        assertEquals(OnOffType.OFF, mapper.mapCommand(unlock, tagged, Locale.ENGLISH));

        // The labels win over the default
        SwitchItem inverted = lockWithOptions(new StateOption("ON", "Entriegelt"),
                new StateOption("OFF", "Verriegelt"));
        assertEquals(OnOffType.OFF, mapper.mapCommand(lock, inverted, Locale.GERMAN));
        assertEquals(OnOffType.ON, mapper.mapCommand(unlock, inverted, Locale.GERMAN));
        SwitchItem englishLabels = lockWithOptions(new StateOption("ON", "Unlocked"), new StateOption("OFF", "Locked"));
        assertEquals(OnOffType.OFF, mapper.mapCommand(lock, englishLabels, Locale.GERMAN));

        // The meaning of the other value is unknown
        SwitchItem unclear = lockWithOptions(new StateOption("ON", "Unlocked"), new StateOption("OFF", "Secured"));
        assertThrows(InterpretationException.class, () -> mapper.mapCommand(lock, unclear, Locale.ENGLISH));
        assertThrows(InterpretationException.class, () -> mapper.mapCommand(unlock, unclear, Locale.ENGLISH));

        // Either value may unlock
        assertTrue(CommandMapper.hasLockOption(unclear, Locale.ENGLISH));
        assertFalse(CommandMapper.hasLockOption(new SwitchItem("Light"), Locale.ENGLISH));

        StringItem action = spy(new StringItem("DoorAction"));
        var options = CommandDescriptionBuilder.create().withCommandOption(new CommandOption("1", "Unlock"))
                .withCommandOption(new CommandOption("2", "Lock")).build();
        doReturn(options).when(action).getCommandDescription(Locale.ENGLISH);
        assertEquals(new StringType("2"), mapper.mapCommand(lock, action, Locale.ENGLISH));
        assertEquals(new StringType("1"), mapper.mapCommand(unlock, action, Locale.ENGLISH));
    }

    private static SwitchItem lockWithOptions(StateOption... options) {
        SwitchItem item = spy(new SwitchItem("DoorLock"));
        item.addTag("Lock");
        var description = StateDescriptionFragmentBuilder.create().withOptions(List.of(options)).build()
                .toStateDescription();
        doReturn(description).when(item).getStateDescription(any(Locale.class));
        return item;
    }

    @Test
    void mapsDimmerPercentWithGermanUnitAndRejectsInvalidPercentages() throws InterpretationException {
        DimmerItem dimmer = new DimmerItem("LivingRoomLight");

        assertEquals(new PercentType(40),
                mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Licht", null, "40 Prozent", false),
                        dimmer, Locale.GERMAN));
        for (String invalid : List.of("150%", "-10%", "2700 K")) {
            assertThrows(InterpretationException.class,
                    () -> mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "light", null, invalid, false),
                            dimmer, Locale.ENGLISH),
                    invalid);
        }
    }

    @Test
    void mapsDimmerIncreaseDecreaseAndPercentOnlyFallback() throws InterpretationException {
        DimmerItem dimmer = new DimmerItem("LivingRoomLight");
        assertEquals(IncreaseDecreaseType.INCREASE, mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "light", null, null, false), dimmer, Locale.ENGLISH));
        assertEquals(IncreaseDecreaseType.DECREASE, mapper.mapCommand(
                new ParsedUtterance(Intent.DECREASE, 0.9f, "light", null, null, false), dimmer, Locale.ENGLISH));

        // Simulate a DimmerItem that only accepts PercentType
        DimmerItem percentOnly = spy(new DimmerItem("PercentOnlyLight"));
        percentOnly.setState(new PercentType(50));
        doReturn(List.of(PercentType.class, OnOffType.class)).when(percentOnly).getAcceptedCommandTypes();

        assertEquals(new PercentType(60), mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "light", null, null, false), percentOnly, Locale.ENGLISH));
        assertEquals(new PercentType(40), mapper.mapCommand(
                new ParsedUtterance(Intent.DECREASE, 0.9f, "light", null, null, false), percentOnly, Locale.ENGLISH));
    }

    @Test
    void mapsRollershutterOpenAndClose() throws InterpretationException {
        RollershutterItem blinds = new RollershutterItem("LivingRoomBlinds");
        assertEquals(UpDownType.UP, mapper.mapCommand(
                new ParsedUtterance(Intent.OPEN, 0.9f, "blinds", null, null, false), blinds, Locale.ENGLISH));
        assertEquals(UpDownType.DOWN, mapper.mapCommand(
                new ParsedUtterance(Intent.CLOSE, 0.9f, "blinds", null, null, false), blinds, Locale.ENGLISH));
    }

    @Test
    void mapsRollershutterSetValue() throws InterpretationException {
        RollershutterItem blinds = new RollershutterItem("LivingRoomBlinds");
        assertEquals(new PercentType(75), mapper.mapCommand(
                new ParsedUtterance(Intent.SET_VALUE, 0.9f, "blinds", null, "75%", false), blinds, Locale.ENGLISH));
    }

    @Test
    void rejectsOpeningReadOnlyContact() {
        ContactItem windowContact = new ContactItem("LivingRoomWindow");
        windowContact.setLabel("Living Room Window");
        InterpretationException e = assertThrows(UnrecoverableInterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.OPEN, 0.9f, "window", null, null, false),
                        windowContact, Locale.ENGLISH));
        assertEquals("Living Room Window is a read-only contact sensor and cannot be controlled.", e.getMessage());
    }

    @Test
    void rejectsControllingItemsWithReadOnlyStateDescription() {
        SwitchItem sensor = spy(new SwitchItem("MotionSensor"));
        sensor.setLabel("Motion Sensor");
        var readOnly = StateDescriptionFragmentBuilder.create().withReadOnly(true).build().toStateDescription();
        doReturn(readOnly).when(sensor).getStateDescription();

        assertThrows(UnrecoverableInterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.TURN_ON, 0.9f, "sensor", null, null, false), sensor,
                        Locale.ENGLISH));
    }

    @Test
    void rejectsSettingItemsThatTakeNoValueEvenIfAnOptionMatches() {
        SwitchItem fan = spy(new SwitchItem("Fan"));
        fan.setLabel("Fan");
        var cmdDesc = CommandDescriptionBuilder.create().withCommandOption(new CommandOption("ON", "Boost")).build();
        doReturn(cmdDesc).when(fan).getCommandDescription(Locale.ENGLISH);

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "fan", null, "boost", false), fan,
                        Locale.ENGLISH));
        assertEquals("Fan cannot be set to a value.", e.getMessage());
    }

    @Test
    void rejectsValuesThatAreNoOptionOfAStringItem() throws InterpretationException {
        StringItem input = spy(new StringItem("ReceiverInput"));
        input.setLabel("Receiver Input");
        var inputDesc = CommandDescriptionBuilder.create().withCommandOption(new CommandOption("HDMI1", "HDMI 1"))
                .withCommandOption(new CommandOption("TV", "TV")).build();
        doReturn(inputDesc).when(input).getCommandDescription();
        doReturn(inputDesc).when(input).getCommandDescription(Locale.ENGLISH);

        assertEquals(new StringType("HDMI1"), mapper.mapCommand(set("HDMI 1"), input, Locale.ENGLISH));
        InterpretationException e = assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(set("Netflix"), input, Locale.ENGLISH));
        assertEquals("Receiver Input has no option 'Netflix'.", e.getMessage());
    }

    @Test
    void setsStringItemsWithoutOptionsToTheSpokenText() throws InterpretationException {
        StringItem message = new StringItem("DisplayMessage");

        assertEquals(new StringType("Dinner is ready"),
                mapper.mapCommand(set("Dinner is ready"), message, Locale.ENGLISH));
        // The text is not normalized as a number would be
        assertEquals(new StringType("twenty"), mapper.mapCommand(set("twenty"), message, Locale.ENGLISH));
    }

    @Test
    void stepsDimensionlessQuantitiesInPercent() throws InterpretationException {
        // openHAB's default unit for Dimensionless is "one", so a 25 % volume is held as 0.25
        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.ONE);
        NumberItem volume = new NumberItem("Number:Dimensionless", "SpeakerVolume", unitProvider);
        volume.setState(QuantityType.valueOf("25 %"));

        assertEquals(QuantityType.valueOf("26 %"), mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "volume", null, null, false), volume, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("24 %"), mapper.mapCommand(
                new ParsedUtterance(Intent.DECREASE, 0.9f, "volume", null, null, false), volume, Locale.ENGLISH));

        volume.setState(new QuantityType<>(0.25, Units.ONE));
        assertEquals(QuantityType.valueOf("26 %"), mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "volume", null, null, false), volume, Locale.ENGLISH));
    }

    @Test
    void stepsOtherDimensionlessUnitsInTheirUnit() throws InterpretationException {
        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.DECIBEL);
        NumberItem volume = new NumberItem("Number:Dimensionless", "ReceiverVolume", unitProvider);
        volume.setState(QuantityType.valueOf("-30 dB"));
        assertEquals(QuantityType.valueOf("-29 dB"), mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "volume", null, null, false), volume, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("-31 dB"), mapper.mapCommand(
                new ParsedUtterance(Intent.DECREASE, 0.9f, "volume", null, null, false), volume, Locale.ENGLISH));

        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.PARTS_PER_MILLION);
        NumberItem threshold = new NumberItem("Number:Dimensionless", "Co2Threshold", unitProvider);
        threshold.setState(QuantityType.valueOf("400 ppm"));
        assertEquals(QuantityType.valueOf("401 ppm"), mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "threshold", null, null, false), threshold, Locale.ENGLISH));
    }

    @Test
    void setsDimensionlessQuantitiesInPercent() throws InterpretationException {
        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.ONE);
        NumberItem volume = new NumberItem("Number:Dimensionless", "SpeakerVolume", unitProvider);
        assertEquals(QuantityType.valueOf("50 %"), mapper.mapCommand(set("50"), volume, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("50 %"), mapper.mapCommand(set("fifty"), volume, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("50 %"), mapper.mapCommand(set("50 percent"), volume, Locale.ENGLISH));

        // Another unit of the item is kept
        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.PARTS_PER_MILLION);
        NumberItem threshold = new NumberItem("Number:Dimensionless", "Co2Threshold", unitProvider);
        assertEquals(QuantityType.valueOf("800 ppm"), mapper.mapCommand(set("800"), threshold, Locale.ENGLISH));
        // So is a plain number
        assertEquals(new DecimalType(3), mapper.mapCommand(set("3"), new NumberItem("FanSpeed"), Locale.ENGLISH));
    }

    @Test
    void mapsNumberTemperatureSetValueWithGermanCommaAndItemUnit() throws InterpretationException {
        NumberItem thermostat = new NumberItem("Number:Temperature", "LivingRoomTemp", unitProvider);
        thermostat.setLabel("Living Room Temperature");

        Command setGerman = mapper.mapCommand(
                new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Heizung", "Wohnzimmer", "21,5 Grad", false), thermostat,
                Locale.GERMAN);
        assertEquals(QuantityType.valueOf("21.5 °C"), setGerman);

        Command setWithoutUnit = mapper.mapCommand(
                new ParsedUtterance(Intent.SET_VALUE, 0.9f, "thermostat", null, "22", false), thermostat,
                Locale.ENGLISH);
        assertEquals(QuantityType.valueOf("22 °C"), setWithoutUnit);

        // A bare "degrees" names no scale, so the value is taken in the item's unit
        when(unitProvider.getUnit(Temperature.class)).thenReturn(ImperialUnits.FAHRENHEIT);
        NumberItem fahrenheitThermostat = new NumberItem("Number:Temperature", "OfficeTemp", unitProvider);
        assertEquals(QuantityType.valueOf("72 °F"),
                mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "thermostat", null, "72 degrees", false),
                        fahrenheitThermostat, Locale.ENGLISH));
    }

    @Test
    void stepsNumberTemperatureIncreaseAndDecrease() throws InterpretationException {
        NumberItem thermostat = new NumberItem("Number:Temperature", "LivingRoomTemp", unitProvider);
        thermostat.setLabel("Living Room Temperature");
        thermostat.setState(QuantityType.valueOf("21.5 °C"));

        Command increased = mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "thermostat", null, null, false), thermostat,
                Locale.ENGLISH);
        assertEquals(QuantityType.valueOf("22.5 °C"), increased);

        Command decreased = mapper.mapCommand(
                new ParsedUtterance(Intent.DECREASE, 0.9f, "thermostat", null, null, false), thermostat,
                Locale.ENGLISH);
        assertEquals(QuantityType.valueOf("20.5 °C"), decreased);
    }

    @Test
    void adjustsNumberTemperatureBySpokenAmount() throws InterpretationException {
        NumberItem thermostat = new NumberItem("Number:Temperature", "LivingRoomTemp", unitProvider);
        thermostat.setLabel("Living Room Temperature");
        thermostat.setState(QuantityType.valueOf("21.5 °C"));

        assertEquals(QuantityType.valueOf("26.5 °C"),
                mapper.mapCommand(new ParsedUtterance(Intent.INCREASE, 0.9f, "Heizung", null, "5 Grad", false),
                        thermostat, Locale.GERMAN));
        assertEquals(QuantityType.valueOf("19.5 °C"),
                mapper.mapCommand(new ParsedUtterance(Intent.DECREASE, 0.9f, "heating", null, "2 degrees", false),
                        thermostat, Locale.ENGLISH));
        // A difference of 9 °F is a difference of 5 °C, not the absolute temperature of 9 °F
        QuantityType<?> fahrenheitDelta = (QuantityType<?>) mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "heating", null, "9 degrees fahrenheit", false), thermostat,
                Locale.ENGLISH);
        assertEquals(SIUnits.CELSIUS, fahrenheitDelta.getUnit());
        assertEquals(26.5, fahrenheitDelta.doubleValue(), 0.001);
        // A value without a number is no amount, so the default step applies
        assertEquals(QuantityType.valueOf("22.5 °C"),
                mapper.mapCommand(new ParsedUtterance(Intent.INCREASE, 0.9f, "heating", null, "a bit", false),
                        thermostat, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("23 °C"),
                mapper.mapCommand(
                        new ParsedUtterance(Intent.INCREASE, 0.9f, "heating", null, "one point five degrees", false),
                        thermostat, Locale.ENGLISH));
        for (String invalid : List.of("5 kWh", "-2 °C", "one point", "2 5 degrees", "half a degree")) {
            assertThrows(InterpretationException.class,
                    () -> mapper.mapCommand(new ParsedUtterance(Intent.INCREASE, 0.9f, "heating", null, invalid, false),
                            thermostat, Locale.ENGLISH),
                    invalid);
        }
        // Rejected rather than changed by the default step
        for (String invalid : List.of("ein halbes Grad", "einen halben Grad")) {
            assertThrows(InterpretationException.class,
                    () -> mapper.mapCommand(new ParsedUtterance(Intent.INCREASE, 0.9f, "Heizung", null, invalid, false),
                            thermostat, Locale.GERMAN),
                    invalid);
        }
    }

    @Test
    void readsSpokenNumbersAndRejectsThoseItCannotRead() throws InterpretationException {
        NumberItem thermostat = new NumberItem("Number:Temperature", "LivingRoomTemp", unitProvider);
        thermostat.setLabel("Living Room Temperature");
        NumberItem counter = new NumberItem("Counter");

        assertEquals(QuantityType.valueOf("21.5 °C"), mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f,
                "thermostat", null, "twenty one point five degrees celsius", false), thermostat, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("21.5 °C"), mapper.mapCommand(
                new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Heizung", null, "einundzwanzig komma fünf Grad", false),
                thermostat, Locale.GERMAN));
        assertEquals(new DecimalType(350),
                mapper.mapCommand(
                        new ParsedUtterance(Intent.SET_VALUE, 0.9f, "counter", null, "three hundred fifty", false),
                        counter, Locale.ENGLISH));
        // Rejected rather than set to the first number
        for (String invalid : List.of("twenty one point", "twenty thirty", "21 5", "21 point 5 degrees",
                "twenty two and a half degrees", "twenty and a quarter", "twenty and a third degrees")) {
            assertThrows(InterpretationException.class,
                    () -> mapper.mapCommand(
                            new ParsedUtterance(Intent.SET_VALUE, 0.9f, "thermostat", null, invalid, false), thermostat,
                            Locale.ENGLISH),
                    invalid);
        }
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(
                        new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Heizung", null, "einundzwanzig komma", false),
                        thermostat, Locale.GERMAN));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(
                        new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Heizung", null, "zwanzig einhalb Grad", false),
                        thermostat, Locale.GERMAN));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "light", null, "50 5 %", false),
                        new DimmerItem("LivingRoomLight"), Locale.ENGLISH));
    }

    @Test
    void keepsTheSpokenSignAndRejectsOtherWordsBeforeTheNumber() throws InterpretationException {
        NumberItem freezer = new NumberItem("Number:Temperature", "Freezer", unitProvider);
        assertEquals(QuantityType.valueOf("-18 °C"),
                mapper.mapCommand(set("minus 18 degrees"), freezer, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("-18 °C"), mapper.mapCommand(set("minus 18 Grad"), freezer, Locale.GERMAN));
        // The value slot may start with the preposition
        assertEquals(QuantityType.valueOf("18 °C"), mapper.mapCommand(set("to 18 degrees"), freezer, Locale.ENGLISH));
        for (String invalid : List.of("below 18 degrees", "about 18", "half of 18")) {
            assertThrows(InterpretationException.class, () -> mapper.mapCommand(set(invalid), freezer, Locale.ENGLISH),
                    invalid);
        }
        DimmerItem dimmer = new DimmerItem("LivingRoomLight");
        assertThrows(InterpretationException.class, () -> mapper.mapCommand(set("minus 20 %"), dimmer, Locale.ENGLISH));
        assertThrows(InterpretationException.class, () -> mapper.mapCommand(set("under 20 %"), dimmer, Locale.ENGLISH));
        dimmer.setState(new PercentType(50));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.INCREASE, 0.9f, "light", null, "about 20 %", false),
                        dimmer, Locale.ENGLISH));
        assertEquals(new PercentType(70), mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "light", null, "by 20 %", false), dimmer, Locale.ENGLISH));
    }

    @Test
    void convertsSpokenUnitsAndRejectsUnknownOnes() throws InterpretationException {
        when(unitProvider.getUnit(Time.class)).thenReturn(Units.SECOND);
        NumberItem timer = new NumberItem("Number:Time", "Timer", unitProvider);
        assertEquals(QuantityType.valueOf("30 min"), mapper.mapCommand(set("30 minutes"), timer, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("2 h"), mapper.mapCommand(set("2 hours"), timer, Locale.ENGLISH));
        assertEquals(QuantityType.valueOf("30 min"), mapper.mapCommand(set("30 Minuten"), timer, Locale.GERMAN));
        assertEquals(QuantityType.valueOf("45 s"), mapper.mapCommand(set("45"), timer, Locale.ENGLISH));
        assertThrows(InterpretationException.class, () -> mapper.mapCommand(set("30 rounds"), timer, Locale.ENGLISH));

        NumberItem thermostat = new NumberItem("Number:Temperature", "LivingRoomTemp", unitProvider);
        assertEquals(QuantityType.valueOf("70 °F"),
                mapper.mapCommand(set("70 fahrenheit"), thermostat, Locale.ENGLISH));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(set("21 notches"), thermostat, Locale.ENGLISH));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(set("30 minutes"), thermostat, Locale.ENGLISH));
        thermostat.setState(QuantityType.valueOf("20 °C"));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.INCREASE, 0.9f, "heating", null, "2 notches", false),
                        thermostat, Locale.ENGLISH));
    }

    private static ParsedUtterance set(String value) {
        return new ParsedUtterance(Intent.SET_VALUE, 0.9f, null, null, value, false);
    }

    @Test
    void adjustsDimmerAndRollershutterBySpokenPercentage() throws InterpretationException {
        DimmerItem dimmer = new DimmerItem("LivingRoomLight");
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.INCREASE, 0.9f, "light", null, "20 %", false),
                        dimmer, Locale.ENGLISH),
                "An amount cannot be applied to an unknown state");
        dimmer.setState(new PercentType(30));
        assertEquals(new PercentType(50), mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "light", null, "20 %", false), dimmer, Locale.ENGLISH));
        assertEquals(new PercentType(10), mapper.mapCommand(
                new ParsedUtterance(Intent.DECREASE, 0.9f, "Licht", null, "20 Prozent", false), dimmer, Locale.GERMAN));
        assertEquals(PercentType.ZERO, mapper.mapCommand(
                new ParsedUtterance(Intent.DECREASE, 0.9f, "light", null, "50 %", false), dimmer, Locale.ENGLISH));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.INCREASE, 0.9f, "light", null, "2700 K", false),
                        dimmer, Locale.ENGLISH));

        // Raising a rollershutter lowers its percentage
        RollershutterItem shutter = new RollershutterItem("LivingRoomShutter");
        shutter.setState(new PercentType(50));
        assertEquals(new PercentType(30), mapper.mapCommand(
                new ParsedUtterance(Intent.INCREASE, 0.9f, "shutter", null, "20 %", false), shutter, Locale.ENGLISH));
        assertEquals(new PercentType(70), mapper.mapCommand(
                new ParsedUtterance(Intent.DECREASE, 0.9f, "shutter", null, "20 %", false), shutter, Locale.ENGLISH));
    }

    @Test
    void rejectsAdjustingByAnUnreadableAmount() throws InterpretationException {
        NumberItem limit = new NumberItem("PowerLimit");
        limit.setState(new DecimalType(500));
        DimmerItem dimmer = new DimmerItem("LivingRoomLight");
        dimmer.setState(new PercentType(30));
        RollershutterItem shutter = new RollershutterItem("LivingRoomShutter");
        shutter.setState(new PercentType(50));

        // English has no decimal comma, so the number is rejected rather than taken as one step
        for (Intent intent : List.of(Intent.INCREASE, Intent.DECREASE)) {
            assertThrows(InterpretationException.class,
                    () -> mapper.mapCommand(adjust(intent, "2,5"), limit, Locale.ENGLISH));
            assertThrows(InterpretationException.class,
                    () -> mapper.mapCommand(adjust(intent, "2,5 %"), dimmer, Locale.ENGLISH));
            assertThrows(InterpretationException.class,
                    () -> mapper.mapCommand(adjust(intent, "2,5 %"), shutter, Locale.ENGLISH));
        }

        // The English comma separates thousands
        assertEquals(new DecimalType(1500),
                mapper.mapCommand(adjust(Intent.INCREASE, "by 1,000 watts"), limit, Locale.ENGLISH));

        // No amount, or a value without a number, is one step
        for (String noAmount : new @Nullable String[] { null, "a bit" }) {
            assertEquals(new DecimalType(501),
                    mapper.mapCommand(adjust(Intent.INCREASE, noAmount), limit, Locale.ENGLISH));
            assertEquals(IncreaseDecreaseType.INCREASE,
                    mapper.mapCommand(adjust(Intent.INCREASE, noAmount), dimmer, Locale.ENGLISH));
            assertEquals(UpDownType.UP, mapper.mapCommand(adjust(Intent.INCREASE, noAmount), shutter, Locale.ENGLISH));
        }

        // German uses a decimal comma
        assertEquals(new DecimalType("502.5"), mapper.mapCommand(adjust(Intent.INCREASE, "2,5"), limit, Locale.GERMAN));
        assertEquals(new PercentType(33), mapper.mapCommand(adjust(Intent.INCREASE, "2,5 %"), dimmer, Locale.GERMAN));
        assertEquals(new PercentType(48), mapper.mapCommand(adjust(Intent.INCREASE, "2,5 %"), shutter, Locale.GERMAN));
    }

    private static ParsedUtterance adjust(Intent intent, @Nullable String amount) {
        return new ParsedUtterance(intent, 0.9f, null, null, amount, false);
    }

    @Test
    void mapsColorNamesInEnglishAndGerman() throws InterpretationException {
        ColorItem colorItem = new ColorItem("MoodLight");

        assertEquals(HSBType.RED, mapper.mapCommand(
                new ParsedUtterance(Intent.SET_VALUE, 0.9f, "light", null, "red", false), colorItem, Locale.ENGLISH));
        assertEquals(HSBType.GREEN, mapper.mapCommand(
                new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Lampe", null, "grün", false), colorItem, Locale.GERMAN));
        assertEquals(new HSBType("36,35,100"),
                mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Lampe", null, "warmweiß", false),
                        colorItem, Locale.GERMAN));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "light", null, "rot", false),
                        colorItem, Locale.ENGLISH));
        assertThrows(InterpretationException.class,
                () -> mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Lampe", null, "red", false),
                        colorItem, Locale.GERMAN));
    }

    @Test
    void matchesCommandAndStateDescriptionOptionsCaseInsensitively() throws InterpretationException {
        DimmerItem sceneLight = spy(new DimmerItem("SceneLight"));
        var cmdDesc = CommandDescriptionBuilder.create().withCommandOption(new CommandOption("100", "Hell"))
                .withCommandOption(new CommandOption("20", "Nachtlicht")).build();
        doReturn(cmdDesc).when(sceneLight).getCommandDescription(Locale.GERMAN);

        assertEquals(new PercentType(100), mapper.mapCommand(
                new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Licht", null, "hell", false), sceneLight, Locale.GERMAN));
        assertEquals(new PercentType(20),
                mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Licht", null, "nACHtliCHt", false),
                        sceneLight, Locale.GERMAN));

        StringItem modeItem = spy(new StringItem("HeatingMode"));
        var stateDesc = StateDescriptionFragmentBuilder.create()
                .withOptions(List.of(new StateOption("ECO", "Sparmodus"), new StateOption("COMFORT", "Komfort")))
                .build().toStateDescription();
        doReturn(stateDesc).when(modeItem).getStateDescription(Locale.GERMAN);
        doReturn(stateDesc).when(modeItem).getStateDescription();

        assertEquals(new StringType("ECO"),
                mapper.mapCommand(new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Modus", null, "sparmodus", false),
                        modeItem, Locale.GERMAN));
        assertEquals(new StringType("COMFORT"), mapper.mapCommand(
                new ParsedUtterance(Intent.SET_VALUE, 0.9f, "Modus", null, "komfort", false), modeItem, Locale.GERMAN));
    }

    @Test
    void formatsNumbersInRequestLocaleAndDelegatesOtherPatternsToCore() {
        ZoneId utc = ZoneId.of("UTC");

        // Percent quantities with %unit%: escaped like in core, formatted in the request locale
        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.ONE);
        NumberItem volume = spy(new NumberItem("Number:Dimensionless", "Volume", unitProvider));
        volume.setLabel("Volume");
        volume.setState(QuantityType.valueOf("25.5 %"));
        var volumeDesc = StateDescriptionFragmentBuilder.create().withPattern("%.1f %unit%").build()
                .toStateDescription();
        doReturn(volumeDesc).when(volume).getStateDescription(any());
        assertEquals("Volume is 25.5 %", mapper.formatStateResponse(volume, Locale.ENGLISH, utc));
        assertEquals("Volume is 25,5 %", mapper.formatStateResponse(volume, Locale.GERMAN, utc));

        // Durations with time patterns are formatted by core
        when(unitProvider.getUnit(Time.class)).thenReturn(Units.SECOND);
        NumberItem runtime = spy(new NumberItem("Number:Time", "Runtime", unitProvider));
        runtime.setLabel("Runtime");
        runtime.setState(QuantityType.valueOf("90 min"));
        var runtimeDesc = StateDescriptionFragmentBuilder.create().withPattern("%1$tH:%1$tM").build()
                .toStateDescription();
        doReturn(runtimeDesc).when(runtime).getStateDescription(any());
        assertEquals("Runtime is 01:30", mapper.formatStateResponse(runtime, Locale.ENGLISH, utc));

        // Dates are formatted by core in the given time zone
        DateTimeItem sunset = spy(new DateTimeItem("Sunset"));
        sunset.setLabel("Sunset");
        sunset.setState(new DateTimeType("2026-11-19T16:06:08+01:00"));
        var sunsetDesc = StateDescriptionFragmentBuilder.create().withPattern("%1$tH:%1$tM").build()
                .toStateDescription();
        doReturn(sunsetDesc).when(sunset).getStateDescription(any());
        assertEquals("Sunset is 15:06", mapper.formatStateResponse(sunset, Locale.ENGLISH, utc));

        // Option labels are formatted with the pattern by core
        StringItem phase = spy(new StringItem("MoonPhase"));
        phase.setLabel("Moon Phase");
        phase.setState(new StringType("FULL"));
        var phaseDesc = StateDescriptionFragmentBuilder.create().withPattern("%s")
                .withOptions(List.of(new StateOption("FULL", "Full moon"))).build().toStateDescription();
        doReturn(phaseDesc).when(phase).getStateDescription(any());
        assertEquals("Moon Phase is Full moon", mapper.formatStateResponse(phase, Locale.ENGLISH, utc));
    }

    @Test
    void formatsLocalizedQueryStateResponses() {
        ZoneId utc = ZoneId.of("UTC");

        NumberItem temp = spy(new NumberItem("Number:Temperature", "LivingRoomTemp", unitProvider));
        temp.setLabel("Living Room Temperature");
        temp.setState(QuantityType.valueOf("21.5 °C"));
        var tempDesc = StateDescriptionFragmentBuilder.create().withPattern("%.1f %unit%").build().toStateDescription();
        doReturn(tempDesc).when(temp).getStateDescription(Locale.ENGLISH);
        doReturn(tempDesc).when(temp).getStateDescription(Locale.GERMAN);

        assertEquals("Living Room Temperature is 21.5 °C", mapper.formatStateResponse(temp, Locale.ENGLISH, utc));
        assertEquals("Living Room Temperature is 21,5 °C", mapper.formatStateResponse(temp, Locale.GERMAN, utc));

        // StateOption label match takes precedence
        NumberItem fanSpeed = spy(new NumberItem("FanSpeed"));
        fanSpeed.setLabel("Lüfter");
        fanSpeed.setState(new DecimalType(3));
        var fanDesc = StateDescriptionFragmentBuilder.create()
                .withOptions(List.of(new StateOption("3", "Turbo"), new StateOption("1", "Leise"))).build()
                .toStateDescription();
        doReturn(fanDesc).when(fanSpeed).getStateDescription(Locale.GERMAN);

        assertEquals("Lüfter is Turbo", mapper.formatStateResponse(fanSpeed, Locale.GERMAN, utc));

        // Dimensionless states held in the system unit "one" are presented in percent, also for integer patterns
        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.ONE);
        NumberItem volume = spy(new NumberItem("Number:Dimensionless", "Volume", unitProvider));
        volume.setLabel("Volume");
        volume.setState(QuantityType.valueOf("25 %"));
        var volumeDesc = StateDescriptionFragmentBuilder.create().withPattern("%d %unit%").build().toStateDescription();
        doReturn(volumeDesc).when(volume).getStateDescription(Locale.ENGLISH);
        assertEquals("Volume is 25 %", mapper.formatStateResponse(volume, Locale.ENGLISH, utc));

        // UnDefType handling
        SwitchItem offline = new SwitchItem("OfflinePlug");
        offline.setLabel("Steckdose");
        offline.setState(UnDefType.UNDEF);
        assertEquals("Steckdose is currently unavailable.", mapper.formatStateResponse(offline, Locale.ENGLISH, utc));
    }

    @Test
    void mapsStopForRollershutterAndPlayer() throws InterpretationException {
        RollershutterItem blinds = new RollershutterItem("LivingRoomBlinds");
        blinds.setLabel("Living Room Blinds");
        assertEquals(StopMoveType.STOP, mapper.mapCommand(
                new ParsedUtterance(Intent.STOP, 0.9f, "blinds", "living room", null, false), blinds, Locale.ENGLISH));
        assertEquals("Stopped Living Room Blinds.",
                mapper.formatCommandConfirmation(List.of(blinds), StopMoveType.STOP, Locale.ENGLISH, ZoneId.of("UTC")));

        PlayerItem speaker = playingSpeaker();
        assertEquals(PlayPauseType.PAUSE, mapper.mapCommand(
                new ParsedUtterance(Intent.STOP, 0.9f, "speaker", "kitchen", null, false), speaker, Locale.ENGLISH));
    }

    @Test
    void mapsToggleForSwitchAndPlayer() throws InterpretationException {
        SwitchItem light = new SwitchItem("HallwayLight");
        light.setLabel("Hallway Light");
        light.setState(OnOffType.ON);
        assertEquals(OnOffType.OFF, mapper.mapCommand(
                new ParsedUtterance(Intent.TOGGLE, 0.9f, "light", "hallway", null, false), light, Locale.ENGLISH));
        light.setState(OnOffType.OFF);
        assertEquals(OnOffType.ON, mapper.mapCommand(
                new ParsedUtterance(Intent.TOGGLE, 0.9f, "light", "hallway", null, false), light, Locale.ENGLISH));

        PlayerItem speaker = playingSpeaker();
        assertEquals(PlayPauseType.PAUSE, mapper.mapCommand(
                new ParsedUtterance(Intent.TOGGLE, 0.9f, "speaker", "kitchen", null, false), speaker, Locale.ENGLISH));
        speaker.setState(PlayPauseType.PAUSE);
        assertEquals(PlayPauseType.PLAY, mapper.mapCommand(
                new ParsedUtterance(Intent.TOGGLE, 0.9f, "speaker", "kitchen", null, false), speaker, Locale.ENGLISH));
    }

    @Test
    void mapsPlayAndPause() throws InterpretationException {
        PlayerItem speaker = playingSpeaker();
        assertEquals(PlayPauseType.PLAY, mapper.mapCommand(
                new ParsedUtterance(Intent.PLAY, 0.9f, "speaker", "kitchen", null, false), speaker, Locale.ENGLISH));
        assertEquals(PlayPauseType.PAUSE, mapper.mapCommand(
                new ParsedUtterance(Intent.PAUSE, 0.9f, "speaker", "kitchen", null, false), speaker, Locale.ENGLISH));
        assertEquals("Started playback on Kitchen Speaker.", mapper.formatCommandConfirmation(List.of(speaker),
                PlayPauseType.PLAY, Locale.ENGLISH, ZoneId.of("UTC")));
        assertEquals("Paused Kitchen Speaker.", mapper.formatCommandConfirmation(List.of(speaker), PlayPauseType.PAUSE,
                Locale.ENGLISH, ZoneId.of("UTC")));
    }

    @Test
    void mapsNextAndPrevious() throws InterpretationException {
        PlayerItem speaker = playingSpeaker();
        assertEquals(NextPreviousType.NEXT, mapper.mapCommand(
                new ParsedUtterance(Intent.NEXT, 0.9f, "speaker", "kitchen", null, false), speaker, Locale.ENGLISH));
        assertEquals(NextPreviousType.PREVIOUS,
                mapper.mapCommand(new ParsedUtterance(Intent.PREVIOUS, 0.9f, "speaker", "kitchen", null, false),
                        speaker, Locale.ENGLISH));
        assertEquals("Skipped to next on Kitchen Speaker.", mapper.formatCommandConfirmation(List.of(speaker),
                NextPreviousType.NEXT, Locale.ENGLISH, ZoneId.of("UTC")));
    }

    @Test
    void confirmsNewValuesLikeStates() {
        ZoneId utc = ZoneId.of("UTC");
        DimmerItem ceiling = new DimmerItem("CeilingLight");
        ceiling.setLabel("Ceiling Light");
        ColorItem lamp = new ColorItem("Lamp");
        lamp.setLabel("Lamp");
        assertEquals("Set Ceiling Light, Lamp to 30%.",
                mapper.formatCommandConfirmation(List.of(ceiling, lamp), new PercentType(30), Locale.ENGLISH, utc));

        NumberItem volume = new NumberItem("Number:Dimensionless", "Volume", unitProvider);
        volume.setLabel("Volume");
        assertEquals("Set Volume to 50 %.",
                mapper.formatCommandConfirmation(List.of(volume), QuantityType.valueOf("50 %"), Locale.ENGLISH, utc));

        NumberItem setpoint = spy(new NumberItem("Number:Temperature", "Setpoint", unitProvider));
        setpoint.setLabel("Setpoint");
        var setpointDesc = StateDescriptionFragmentBuilder.create().withPattern("%.1f %unit%").build()
                .toStateDescription();
        doReturn(setpointDesc).when(setpoint).getStateDescription(Locale.GERMAN);
        assertEquals("Set Setpoint to 21,5 °C.", mapper.formatCommandConfirmation(List.of(setpoint),
                QuantityType.valueOf("21.5 °C"), Locale.GERMAN, utc));

        // A pattern that shows the state rounded must not round the value that was sent
        for (String pattern : List.of("%.0f %unit%", "%d %unit%")) {
            var roundingDesc = StateDescriptionFragmentBuilder.create().withPattern(pattern).build()
                    .toStateDescription();
            doReturn(roundingDesc).when(setpoint).getStateDescription(Locale.ENGLISH);
            assertEquals("Set Setpoint to 22.5 °C.", mapper.formatCommandConfirmation(List.of(setpoint),
                    QuantityType.valueOf("22.5 °C"), Locale.ENGLISH, utc), pattern);
            assertEquals("Set Setpoint to 22 °C.", mapper.formatCommandConfirmation(List.of(setpoint),
                    QuantityType.valueOf("22 °C"), Locale.ENGLISH, utc), pattern);
            setpoint.setState(QuantityType.valueOf("22.5 °C"));
            assertEquals("Setpoint is 23 °C", mapper.formatStateResponse(setpoint, Locale.ENGLISH, utc), pattern);
        }

        StringItem mode = spy(new StringItem("ThermostatMode"));
        mode.setLabel("Thermostat Mode");
        var modeDesc = StateDescriptionFragmentBuilder.create()
                .withOptions(List.of(new StateOption("HEAT", "Heat"), new StateOption("COOL", "Cool"))).build()
                .toStateDescription();
        doReturn(modeDesc).when(mode).getStateDescription(Locale.ENGLISH);
        assertEquals("Set Thermostat Mode to Heat.",
                mapper.formatCommandConfirmation(List.of(mode), new StringType("HEAT"), Locale.ENGLISH, utc));
    }

    @Test
    void confirmsAColorWithoutItsBrightness() {
        ColorItem lamp = new ColorItem("Lamp");
        lamp.setLabel("Lamp");
        assertEquals("Changed the color of Lamp.",
                mapper.formatCommandConfirmation(List.of(lamp), HSBType.BLUE, Locale.ENGLISH, ZoneId.of("UTC")));
    }

    @Test
    void confirmsTurningUpAndDown() {
        DimmerItem volume = new DimmerItem("Volume");
        volume.setLabel("Volume");
        assertEquals("Turned up Volume.", mapper.formatCommandConfirmation(List.of(volume),
                IncreaseDecreaseType.INCREASE, Locale.ENGLISH, ZoneId.of("UTC")));
        assertEquals("Turned down Volume.", mapper.formatCommandConfirmation(List.of(volume),
                IncreaseDecreaseType.DECREASE, Locale.ENGLISH, ZoneId.of("UTC")));
    }

    @Test
    void tellsWhichCommandsAreNoticeable() {
        for (Command command : List.of(OnOffType.ON, UpDownType.UP, StopMoveType.STOP, PlayPauseType.PAUSE,
                NextPreviousType.NEXT, IncreaseDecreaseType.INCREASE, new PercentType(30), HSBType.BLUE,
                QuantityType.valueOf("50 %"))) {
            assertTrue(CommandMapper.isNoticeable(command), command.toFullString());
        }
        for (Command command : List.of(new StringType("HEAT"), new DecimalType(3), QuantityType.valueOf("21 °C"))) {
            assertFalse(CommandMapper.isNoticeable(command), command.toFullString());
        }
    }

    @Test
    void confirmsAnOptionByItsLabel() {
        StringItem favorite = spy(new StringItem("KitchenSpeakerFavorite"));
        favorite.setLabel("Favorite");
        var favoriteDesc = CommandDescriptionBuilder.create().withCommandOption(new CommandOption("fav1", "Top Hits"))
                .build();
        doReturn(favoriteDesc).when(favorite).getCommandDescription(Locale.ENGLISH);

        assertEquals("Set Favorite to Top Hits.", mapper.formatCommandConfirmation(List.of(favorite),
                new StringType("fav1"), Locale.ENGLISH, ZoneId.of("UTC")));
        assertEquals("Set Favorite to fav2.", mapper.formatCommandConfirmation(List.of(favorite),
                new StringType("fav2"), Locale.ENGLISH, ZoneId.of("UTC")));

        NumberItem preset = spy(new NumberItem("KitchenSpeakerPreset"));
        preset.setLabel("Preset");
        var presetDesc = StateDescriptionFragmentBuilder.create()
                .withOptions(List.of(new StateOption("1", "Chillwave Radio"))).build().toStateDescription();
        doReturn(presetDesc).when(preset).getStateDescription(Locale.ENGLISH);
        assertEquals("Set Preset to Chillwave Radio.", mapper.formatCommandConfirmation(List.of(preset),
                new DecimalType(1), Locale.ENGLISH, ZoneId.of("UTC")));
    }

    @Test
    void formatsPlayerStateResponse() {
        assertEquals("Kitchen Speaker is playing",
                mapper.formatStateResponse(playingSpeaker(), Locale.ENGLISH, ZoneId.of("UTC")));
    }

    private static PlayerItem playingSpeaker() {
        PlayerItem speaker = new PlayerItem("KitchenSpeaker");
        speaker.setLabel("Kitchen Speaker");
        speaker.setState(PlayPauseType.PLAY);
        return speaker;
    }

    @Test
    void delegatesLocalizedMessagesToTranslationProvider() {
        TranslationProvider provider = mock(TranslationProvider.class);
        Bundle bundle = mock(Bundle.class);
        when(provider.getText(bundle, "glinerhli.confirm.stopped", "Stopped {0}.", Locale.GERMAN, "Living Room Blinds"))
                .thenReturn("Living Room Blinds gestoppt.");

        CommandMapper localizedMapper = new CommandMapper(new I18nSupport(provider, bundle), SPOKEN_NAMES);
        RollershutterItem blinds = new RollershutterItem("LivingRoomBlinds");
        blinds.setLabel("Living Room Blinds");

        assertEquals("Living Room Blinds gestoppt.", localizedMapper.formatCommandConfirmation(List.of(blinds),
                StopMoveType.STOP, Locale.GERMAN, ZoneId.of("UTC")));
    }
}
