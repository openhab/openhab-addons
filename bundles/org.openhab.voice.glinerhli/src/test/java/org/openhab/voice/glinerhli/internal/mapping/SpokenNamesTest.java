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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.GenericItem;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.semantics.Equipment;
import org.openhab.core.semantics.Location;
import org.openhab.core.semantics.Point;
import org.openhab.core.semantics.Property;
import org.openhab.core.semantics.SemanticTagRegistry;

/**
 * Tests for {@link SpokenNames}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class SpokenNamesTest {

    private interface Control extends Point {
    }

    private interface Switch extends Control {
    }

    private interface Power extends Property {
    }

    private interface Light extends Property {
    }

    private interface Heating extends Property {
    }

    private final Map<String, Item> items = new HashMap<>();
    private @NonNullByDefault({}) SpokenNames names;

    @BeforeEach
    void setUp() {
        ItemRegistry itemRegistry = mock(ItemRegistry.class);
        when(itemRegistry.get(anyString())).thenAnswer(invocation -> items.get(invocation.<String> getArgument(0)));
        SemanticTagRegistry tagRegistry = mock(SemanticTagRegistry.class);
        Map.of("Room", Location.class, "Device", Equipment.class, "Control", Control.class, "Switch", Switch.class,
                "Power", Power.class, "Light", Light.class, "Heating", Heating.class)
                .forEach((tag, tagClass) -> doReturn(tagClass).when(tagRegistry).getTagClassById(tag));
        names = new SpokenNames(itemRegistry, tagRegistry);

        add(new GroupItem("Hallway"), "Hallway", null, "Room");
        add(new GroupItem("Equipment"), "Hallway Lamp", "Hallway", "Device");
    }

    private Item add(GenericItem item, @Nullable String label, @Nullable String group, String... tags) {
        item.setLabel(label);
        item.addTags(tags);
        if (group != null) {
            item.addGroupName(group);
            if (items.get(group) instanceof GroupItem groupItem) {
                groupItem.addMember(item);
            }
        }
        items.put(item.getName(), item);
        return item;
    }

    @Test
    void addsTheEquipmentLabelToThePointLabel() {
        assertEquals("Hallway Lamp Brightness",
                names.nameOf(add(new DimmerItem("Dimmer"), " Brightness ", "Equipment", "Control", "Light")));
    }

    @Test
    void doesNotRepeatWordsIfOneLabelContainsTheOther() {
        assertEquals("Hallway Lamp Power", names.nameOf(add(new SwitchItem("A"), "Hallway Lamp Power", "Equipment")));
        assertEquals("Hallway Lamp", names.nameOf(add(new SwitchItem("B"), "lamp", "Equipment")));

        add(new GroupItem("Numbered"), "Light 1", "Hallway", "Device");
        assertEquals("Light 1 Light 2", names.nameOf(add(new SwitchItem("C"), "Light 2", "Numbered")));
    }

    @Test
    void usesOnlyTheItemLabelWithoutLabeledParentEquipment() {
        assertEquals("Power", names.nameOf(add(new SwitchItem("A"), "Power", null, "Switch")));
        assertEquals("Power", names.nameOfSwitched(add(new SwitchItem("B"), "Power", "Hallway", "Switch")));
        assertEquals("Power", names.nameOfSwitched(add(new SwitchItem("C"), "Power", "Missing", "Switch")));
        assertEquals("Bulb", names.nameOfSwitched(add(new SwitchItem("D"), "Bulb", "Equipment", "Device", "Switch")));

        add(new GroupItem("Unlabeled"), null, "Hallway", "Device");
        assertEquals("Power", names.nameOf(add(new SwitchItem("E"), "Power", "Unlabeled", "Switch")));
        assertEquals("Power", names.nameOfSwitched(add(new SwitchItem("F"), "Power", "Unlabeled", "Switch")));
    }

    @Test
    void namesTheEquipmentForItsMainSwitch() {
        Item lightSwitch = add(new SwitchItem("Switch"), "On/Off", "Equipment", "Switch", "Light");
        // Switches the same light
        Item dimmer = add(new DimmerItem("Dimmer"), "Brightness", "Equipment", "Control", "Light");
        assertEquals("Hallway Lamp", names.nameOfSwitched(lightSwitch));
        assertEquals("Hallway Lamp", names.nameOfSwitched(dimmer));
        assertEquals("Hallway Lamp On/Off", names.nameOf(lightSwitch));
    }

    @Test
    void namesTheFunctionIfTheItemIsNotTheMainSwitch() {
        assertEquals("Hallway Lamp Heater",
                names.nameOfSwitched(add(new SwitchItem("A"), "Heater", "Equipment", "Switch", "Heating")));
        assertEquals("Hallway Lamp Untagged", names.nameOfSwitched(add(new SwitchItem("B"), "Untagged", "Equipment")));
    }

    @Test
    void tellsSeveralMainSwitchesApart() {
        Item left = add(new SwitchItem("Left"), "Left", "Equipment", "Switch", "Power");
        assertEquals("Hallway Lamp", names.nameOfSwitched(left));

        Item right = add(new SwitchItem("Right"), "Right", "Equipment", "Switch");
        assertEquals("Hallway Lamp Left", names.nameOfSwitched(left));
        assertEquals("Hallway Lamp Right", names.nameOfSwitched(right));
    }
}
