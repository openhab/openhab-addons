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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.semantics.Equipment;
import org.openhab.core.semantics.Location;
import org.openhab.core.semantics.Property;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.Tag;

/**
 * Resolves the Location and Equipment groups of items in openHAB's Semantic Model.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class SemanticHierarchy {

    /** The number of parent group levels that describe an item. */
    static final int MAX_GROUP_DEPTH = 3;

    private final ItemRegistry itemRegistry;
    private final SemanticTagRegistry semanticTagRegistry;

    /**
     * The semantic groups an item is in.
     *
     * @param locations Location groups, nearest first
     * @param equipment Equipment groups, nearest first
     */
    record Placement(List<Item> locations, List<Item> equipment) {
    }

    public SemanticHierarchy(ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry) {
        this.itemRegistry = itemRegistry;
        this.semanticTagRegistry = semanticTagRegistry;
    }

    /**
     * Returns the Location and Equipment groups of the item, up to {@link #MAX_GROUP_DEPTH} parent group levels.
     */
    Placement placementOf(Item item) {
        List<Item> locations = new ArrayList<>();
        List<Item> equipment = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        visited.add(item.getName());
        traverseParentGroups(item.getGroupNames(), 1, locations, equipment, visited);
        return new Placement(List.copyOf(locations), List.copyOf(equipment));
    }

    /**
     * Returns the locations the given location is in, e.g. the ground floor for a living room, up to
     * {@link #MAX_GROUP_DEPTH} parent group levels.
     */
    List<Item> outerLocations(Item location) {
        List<Item> outerLocations = new ArrayList<>();
        traverseParentGroups(location.getGroupNames(), 1, outerLocations, new ArrayList<>(),
                new HashSet<>(Set.of(location.getName())));
        return outerLocations;
    }

    boolean isSemanticGroup(Item item) {
        return item instanceof GroupItem && (isLocation(item) || isEquipment(item));
    }

    /**
     * @return whether the item is a member of the group, directly or through at most {@code maxDepth} group levels
     */
    boolean isBelow(Item item, String groupName, int maxDepth) {
        Set<String> visited = new HashSet<>();
        List<String> layer = item.getGroupNames();
        for (int depth = 1; depth <= maxDepth && !layer.isEmpty(); depth++) {
            List<String> nextLayer = new ArrayList<>();
            for (String name : layer) {
                if (name.equals(groupName)) {
                    return true;
                }
                Item group = itemRegistry.get(name);
                if (visited.add(name) && group != null) {
                    nextLayer.addAll(group.getGroupNames());
                }
            }
            layer = nextLayer;
        }
        return false;
    }

    /**
     * Returns whether the item or any group above it has the semantic tag or a sub-tag of it. Unlike the other lookups,
     * this follows the parent groups at any depth, as it decides whether an item is safe to operate.
     */
    public boolean isTaggedOrBelow(Item item, String tag) {
        Class<? extends Tag> type = semanticTagRegistry.getTagClassById(tag);
        Set<String> visited = new HashSet<>();
        Deque<Item> remaining = new ArrayDeque<>(List.of(item));
        while (!remaining.isEmpty()) {
            Item current = remaining.remove();
            if (current.getTags().contains(tag) || (type != null && hasSemanticTag(current, type))) {
                return true;
            }
            for (String groupName : current.getGroupNames()) {
                Item group = visited.add(groupName) ? itemRegistry.get(groupName) : null;
                if (group != null) {
                    remaining.add(group);
                }
            }
        }
        return false;
    }

    /**
     * Returns the name of the equipment the item is a point of, or the item's own name if it is none.
     */
    String equipmentOf(Item item) {
        Item equipment = directEquipment(item);
        return equipment != null ? equipment.getName() : item.getName();
    }

    /**
     * Returns the equipment the item is a point of, or {@code null} if there is none or the item is equipment itself.
     */
    public @Nullable Item parentEquipment(Item item) {
        return isEquipment(item) ? null : directEquipment(item);
    }

    /**
     * Returns whether the item controls its equipment as a whole, not a specific function such as the heating of an
     * HVAC. Of the properties, only "Power" and "Light" stand for the whole equipment.
     */
    public boolean isMainSwitch(Item item) {
        Class<? extends Tag> control = semanticTagRegistry.getTagClassById("Control");
        if (control == null || !hasSemanticTag(item, control)) {
            return false;
        }
        Class<? extends Tag> power = semanticTagRegistry.getTagClassById("Power");
        Class<? extends Tag> light = semanticTagRegistry.getTagClassById("Light");
        for (String tag : item.getTags()) {
            Class<? extends Tag> tagClass = semanticTagRegistry.getTagClassById(tag);
            if (tagClass != null && Property.class.isAssignableFrom(tagClass) && !tagClass.equals(power)
                    && !tagClass.equals(light)) {
                return false;
            }
        }
        return true;
    }

    private @Nullable Item directEquipment(Item item) {
        for (String groupName : item.getGroupNames()) {
            Item group = itemRegistry.get(groupName);
            if (group != null && isEquipment(group)) {
                return group;
            }
        }
        return null;
    }

    private void traverseParentGroups(List<String> groupNames, int depth, List<Item> locations, List<Item> equipment,
            Set<String> visited) {
        if (depth > MAX_GROUP_DEPTH || groupNames.isEmpty()) {
            return;
        }
        for (String groupName : groupNames) {
            if (!visited.add(groupName)) {
                continue;
            }
            Item group = itemRegistry.get(groupName);
            if (group == null) {
                continue;
            }
            if (isLocation(group)) {
                locations.add(group);
            } else if (isEquipment(group)) {
                equipment.add(group);
            }
            traverseParentGroups(group.getGroupNames(), depth + 1, locations, equipment, visited);
        }
    }

    private boolean isLocation(Item item) {
        return hasSemanticTag(item, Location.class);
    }

    private boolean isEquipment(Item item) {
        return hasSemanticTag(item, Equipment.class);
    }

    private boolean hasSemanticTag(Item item, Class<? extends Tag> type) {
        for (String tag : item.getTags()) {
            Class<? extends Tag> tagClass = semanticTagRegistry.getTagClassById(tag);
            if (tagClass != null && type.isAssignableFrom(tagClass)) {
                return true;
            }
        }
        return false;
    }
}
