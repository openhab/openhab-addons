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

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.voice.glinerhli.internal.item.ItemSupport;
import org.openhab.voice.glinerhli.internal.retrieval.SemanticHierarchy;

/**
 * Names items in responses. The label of a point is often generic, e.g. "Volume", so it is spoken together with the
 * label of its equipment, e.g. "Kitchen Speaker Volume".
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class SpokenNames {

    private final SemanticHierarchy hierarchy;

    public SpokenNames(ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry) {
        this.hierarchy = new SemanticHierarchy(itemRegistry, semanticTagRegistry);
    }

    /**
     * Returns the label of the item's equipment followed by the item's own label. If all words of one label are in the
     * other, only the other is returned, e.g. "Front Door Lock" for the lock of the "Front Door".
     */
    public String nameOf(Item item) {
        String name = ItemSupport.displayName(item);
        Item equipment = hierarchy.parentEquipment(item);
        if (equipment == null || !hasLabel(equipment)) {
            return name;
        }
        String equipmentName = ItemSupport.displayName(equipment);
        Set<String> words = wordsOf(name);
        Set<String> equipmentWords = wordsOf(equipmentName);
        if (words.containsAll(equipmentWords)) {
            return name;
        }
        return equipmentWords.containsAll(words) ? equipmentName : equipmentName + " " + name;
    }

    /**
     * Returns the name of an item that is switched on or off, or reported to be: only the label of the equipment if the
     * item is its main switch, otherwise the same as {@link #nameOf}.
     */
    public String nameOfSwitched(Item item) {
        Item equipment = hierarchy.parentEquipment(item);
        return equipment != null && hasLabel(equipment) && isOnlyMainSwitch(item, equipment)
                ? ItemSupport.displayName(equipment)
                : nameOf(item);
    }

    /**
     * Another main switch of the same type, e.g. of a double socket, needs its own label to tell them apart. One of
     * another type, e.g. the dimmer of a light that also has a switch, switches the same device.
     */
    private boolean isOnlyMainSwitch(Item item, Item equipment) {
        return hierarchy.isMainSwitch(item) && !(equipment instanceof GroupItem group
                && group.getMembers().stream().anyMatch(member -> !member.getName().equals(item.getName())
                        && member.getType().equals(item.getType()) && hierarchy.isMainSwitch(member)));
    }

    private static boolean hasLabel(Item item) {
        String label = item.getLabel();
        return label != null && !label.isBlank();
    }

    /**
     * Keeps single characters, as they may be all that differs, e.g. "Light 1" and "Light 2".
     */
    private static Set<String> wordsOf(String name) {
        return Arrays.stream(name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{Nd}]+")).filter(word -> !word.isEmpty())
                .collect(Collectors.toSet());
    }
}
