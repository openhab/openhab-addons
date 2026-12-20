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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.semantics.Equipment;
import org.openhab.core.semantics.Location;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.Tag;
import org.openhab.voice.glinerhli.internal.item.ItemSupport;

/**
 * Resolves the Location and Equipment groups of items in openHAB's Semantic Model.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
final class SemanticHierarchy {

    /** The number of parent group levels that describe an item. */
    static final int MAX_GROUP_DEPTH = 3;

    private final ItemRegistry itemRegistry;
    private final SemanticTagRegistry semanticTagRegistry;

    /**
     * The display names of the semantic groups an item is in.
     *
     * @param locations Location groups, nearest first
     * @param equipment Equipment groups, nearest first
     */
    record Placement(List<String> locations, List<String> equipment) {
    }

    SemanticHierarchy(ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry) {
        this.itemRegistry = itemRegistry;
        this.semanticTagRegistry = semanticTagRegistry;
    }

    /**
     * Returns the Location and Equipment groups of the item, up to {@link #MAX_GROUP_DEPTH} parent group levels.
     */
    Placement placementOf(Item item) {
        LinkedHashSet<String> locations = new LinkedHashSet<>();
        LinkedHashSet<String> equipment = new LinkedHashSet<>();
        Set<String> visited = new HashSet<>();
        visited.add(item.getName());
        traverseParentGroups(item.getGroupNames(), 1, locations, equipment, visited);
        return new Placement(List.copyOf(locations), List.copyOf(equipment));
    }

    /**
     * Returns the display names of the locations the given location is in, e.g. "Ground Floor" for a living room, up
     * to {@link #MAX_GROUP_DEPTH} parent group levels.
     */
    Set<String> outerLocations(Item location) {
        Set<String> outerLocations = new LinkedHashSet<>();
        traverseParentGroups(location.getGroupNames(), 1, outerLocations, new HashSet<>(),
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
     * Returns the name of the equipment the item is a point of, or the item's own name if it is none.
     */
    String equipmentOf(Item item) {
        for (String groupName : item.getGroupNames()) {
            Item group = itemRegistry.get(groupName);
            if (group != null && isEquipment(group)) {
                return groupName;
            }
        }
        return item.getName();
    }

    private void traverseParentGroups(List<String> groupNames, int depth, Set<String> locations, Set<String> equipment,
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
            String displayName = ItemSupport.displayName(group);
            if (isLocation(group)) {
                locations.add(displayName);
            } else if (isEquipment(group)) {
                equipment.add(displayName);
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
