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
package org.openhab.voice.glinerhli.internal.retrieval;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.GenericItem;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.semantics.Equipment;
import org.openhab.core.semantics.SemanticTagRegistry;

/**
 * Tests for {@link SemanticHierarchy}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class SemanticHierarchyTest {

    private interface Lock extends Equipment {
    }

    private interface SmartLock extends Lock {
    }

    private interface Door extends Equipment {
    }

    private final Map<String, Item> items = new HashMap<>();
    private @NonNullByDefault({}) SemanticHierarchy hierarchy;

    @BeforeEach
    void setUp() {
        ItemRegistry itemRegistry = mock(ItemRegistry.class);
        when(itemRegistry.get(anyString())).thenAnswer(invocation -> items.get(invocation.<String> getArgument(0)));
        SemanticTagRegistry tagRegistry = mock(SemanticTagRegistry.class);
        Map.of("Lock", Lock.class, "SmartLock", SmartLock.class, "Door", Door.class)
                .forEach((tag, tagClass) -> doReturn(tagClass).when(tagRegistry).getTagClassById(tag));
        hierarchy = new SemanticHierarchy(itemRegistry, tagRegistry);
    }

    private Item add(GenericItem item, @Nullable String group, String... tags) {
        item.addTags(tags);
        if (group != null) {
            item.addGroupName(group);
        }
        items.put(item.getName(), item);
        return item;
    }

    @Test
    void findsTheTagOrASubTagOnTheItemItself() {
        assertTrue(hierarchy.isTaggedOrBelow(add(new SwitchItem("A"), null, "Lock"), "Lock"));
        assertTrue(hierarchy.isTaggedOrBelow(add(new SwitchItem("B"), null, "SmartLock"), "Lock"));
        assertFalse(hierarchy.isTaggedOrBelow(add(new SwitchItem("C"), null, "Door"), "Lock"));
        assertFalse(hierarchy.isTaggedOrBelow(add(new SwitchItem("D"), "Missing"), "Lock"));
    }

    @Test
    void findsTheTagOnAnyGroupAbove() {
        for (String tag : List.of("Lock", "SmartLock")) {
            add(new GroupItem("Equipment"), null, tag);
            add(new GroupItem("Inner"), "Equipment", "Door");
            add(new GroupItem("Plain1"), "Inner");
            add(new GroupItem("Plain2"), "Plain1");
            add(new GroupItem("Plain3"), "Plain2");

            assertTrue(hierarchy.isTaggedOrBelow(add(new SwitchItem("Direct"), "Equipment"), "Lock"), tag);
            assertTrue(hierarchy.isTaggedOrBelow(add(new SwitchItem("Nested"), "Inner"), "Lock"), tag);
            // Deeper than MAX_GROUP_DEPTH
            assertTrue(hierarchy.isTaggedOrBelow(add(new SwitchItem("Deep"), "Plain3"), "Lock"), tag);
        }
    }

    @Test
    void ignoresTagsBesideOrBelowTheItemAndGroupCycles() {
        Item door = add(new GroupItem("FrontDoor"), "Cycle", "Door");
        add(new GroupItem("Cycle"), "FrontDoor");
        add(new GroupItem("DoorLock"), "FrontDoor", "Lock");
        Item light = add(new SwitchItem("Light"), "FrontDoor");

        assertFalse(hierarchy.isTaggedOrBelow(door, "Lock"));
        assertFalse(hierarchy.isTaggedOrBelow(light, "Lock"));
    }
}
