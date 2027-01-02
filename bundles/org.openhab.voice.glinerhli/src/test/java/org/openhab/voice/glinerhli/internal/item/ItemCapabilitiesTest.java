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
package org.openhab.voice.glinerhli.internal.item;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Map;

import javax.measure.quantity.Dimensionless;
import javax.measure.quantity.Power;
import javax.measure.quantity.Temperature;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.i18n.UnitProvider;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.PlayerItem;
import org.openhab.core.library.items.RollershutterItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.semantics.Equipment;
import org.openhab.core.semantics.Property;
import org.openhab.core.semantics.SemanticTags;
import org.openhab.core.semantics.Tag;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.openhab.voice.glinerhli.internal.Intent;

/**
 * Tests for the intent and unit compatibility rules of {@link ItemCapabilities}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ItemCapabilitiesTest {

    private interface Lock extends Equipment {
    }

    private interface SmartLock extends Lock {
    }

    private interface LockState extends Property {
    }

    private interface BoltState extends LockState {
    }

    private interface Lamp extends Equipment {
    }

    private static final Map<String, Class<? extends Tag>> TAGS = Map.of("Lock", Lock.class, "SmartLock",
            SmartLock.class, "LockState", LockState.class, "BoltState", BoltState.class, "Lamp", Lamp.class);

    @BeforeEach
    void addTags() {
        TAGS.forEach(SemanticTags::addTagSet);
    }

    @AfterEach
    void removeTags() {
        TAGS.forEach(SemanticTags::removeTagSet);
    }

    @Test
    void locksSwitchesTaggedAsLockOrWithASubTag() {
        for (String tag : List.of("Lock", "SmartLock", "LockState", "BoltState")) {
            assertTrue(ItemCapabilities.supports(Intent.LOCK, switchWithTags(tag)), tag);
            assertTrue(ItemCapabilities.supports(Intent.UNLOCK, switchWithTags(tag)), tag);
            assertFalse(ItemCapabilities.supports(Intent.LOCK, switchWithTags(tag, "Status")), tag);
        }
        assertFalse(ItemCapabilities.supports(Intent.LOCK, switchWithTags("Lamp")));
        assertFalse(ItemCapabilities.supports(Intent.LOCK, switchWithTags("Unknown")));
        assertFalse(ItemCapabilities.supports(Intent.LOCK, switchWithTags()));
    }

    private static SwitchItem switchWithTags(String... tags) {
        SwitchItem item = new SwitchItem("FrontDoor");
        item.addTags(tags);
        return item;
    }

    @Test
    void checksCompatibilityForStopToggleAndMediaPlayerIntents() {
        PlayerItem player = new PlayerItem("Kitchen_Speaker");
        RollershutterItem shutter = new RollershutterItem("LivingRoom_Blinds");
        SwitchItem light = new SwitchItem("Hallway_Light");

        assertTrue(ItemCapabilities.supports(Intent.PLAY, player));
        assertTrue(ItemCapabilities.supports(Intent.PAUSE, player));
        assertTrue(ItemCapabilities.supports(Intent.NEXT, player));
        assertTrue(ItemCapabilities.supports(Intent.PREVIOUS, player));
        assertTrue(ItemCapabilities.supports(Intent.STOP, player));
        assertTrue(ItemCapabilities.supports(Intent.TOGGLE, player));

        assertFalse(ItemCapabilities.supports(Intent.PLAY, light));
        assertFalse(ItemCapabilities.supports(Intent.NEXT, shutter));

        assertTrue(ItemCapabilities.supports(Intent.STOP, shutter));
        assertFalse(ItemCapabilities.supports(Intent.TOGGLE, shutter));
        assertTrue(ItemCapabilities.supports(Intent.TOGGLE, light));
        assertFalse(ItemCapabilities.supports(Intent.STOP, light));
    }

    @Test
    void allowsSettingStringItemsUnlessReadOnly() {
        StringItem message = new StringItem("Display_Message");
        StringItem description = new StringItem("Weather_Warning_Description") {
            @Override
            public @Nullable StateDescription getStateDescription() {
                return StateDescriptionFragmentBuilder.create().withReadOnly(true).build().toStateDescription();
            }
        };
        StringItem input = new StringItem("Receiver_Input") {
            @Override
            public @Nullable StateDescription getStateDescription() {
                StateDescriptionFragment fragment = StateDescriptionFragmentBuilder.create()
                        .withOption(new StateOption("TV", "TV")).build();
                return fragment.toStateDescription();
            }
        };

        assertTrue(ItemCapabilities.supports(Intent.SET_VALUE, message));
        assertFalse(ItemCapabilities.supports(Intent.SET_VALUE, description));
        assertTrue(ItemCapabilities.supports(Intent.SET_VALUE, input));
    }

    @Test
    void rejectsItemsThatCannotTakeTheUnitOfTheValue() {
        UnitProvider unitProvider = mock(UnitProvider.class);
        when(unitProvider.getUnit(Temperature.class)).thenReturn(SIUnits.CELSIUS);
        when(unitProvider.getUnit(Dimensionless.class)).thenReturn(Units.ONE);
        when(unitProvider.getUnit(Power.class)).thenReturn(Units.WATT);
        NumberItem temperature = new NumberItem("Number:Temperature", "Thermostat", unitProvider);
        NumberItem volume = new NumberItem("Number:Dimensionless", "Volume", unitProvider);
        NumberItem power = new NumberItem("Number:Power", "Power", unitProvider);
        NumberItem plainNumber = new NumberItem("FanSpeed");
        DimmerItem dimmer = new DimmerItem("Brightness");

        QuantityType<?> celsius = QuantityType.valueOf("21 °C");
        QuantityType<?> fahrenheit = QuantityType.valueOf("70 °F");
        QuantityType<?> percent = QuantityType.valueOf("50 %");
        QuantityType<?> kilowatt = QuantityType.valueOf("2 kW");

        assertTrue(ItemCapabilities.acceptsUnit(celsius, temperature));
        assertTrue(ItemCapabilities.acceptsUnit(fahrenheit, temperature));
        assertFalse(ItemCapabilities.acceptsUnit(percent, temperature));
        assertTrue(ItemCapabilities.acceptsUnit(percent, volume));
        assertFalse(ItemCapabilities.acceptsUnit(celsius, volume));
        assertTrue(ItemCapabilities.acceptsUnit(kilowatt, power));
        assertFalse(ItemCapabilities.acceptsUnit(celsius, power));
        // Plain numbers take any unit, items without a dimension only percentages
        assertTrue(ItemCapabilities.acceptsUnit(celsius, plainNumber));
        assertTrue(ItemCapabilities.acceptsUnit(percent, dimmer));
        assertFalse(ItemCapabilities.acceptsUnit(celsius, dimmer));
        // Values without a unit are not restricted
        assertTrue(ItemCapabilities.acceptsUnit(null, temperature));
        assertTrue(ItemCapabilities.acceptsUnit(null, dimmer));
    }
}
