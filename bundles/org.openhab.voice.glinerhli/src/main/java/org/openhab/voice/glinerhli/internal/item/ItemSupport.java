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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;

/**
 * Naming and group resolution of openHAB items.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class ItemSupport {

    private ItemSupport() {
    }

    /**
     * @return the trimmed label of the item, or its name if it has no label
     */
    public static String displayName(Item item) {
        String label = item.getLabel();
        return label != null && !label.isBlank() ? label.trim() : item.getName();
    }

    /**
     * Returns the item whose type and accepted commands apply to the given item: the base item of a group, which is
     * {@code null} for a group without base item, as such a group cannot take commands.
     */
    public static @Nullable Item effectiveItem(Item item) {
        if (item instanceof GroupItem groupItem) {
            return groupItem.getBaseItem();
        }
        return item;
    }

    /**
     * @return whether the item is a group that aggregates the states of its members into a typed state
     */
    public static boolean isAggregatingGroup(Item item) {
        return item instanceof GroupItem groupItem && groupItem.getFunction() != null
                && groupItem.getBaseItem() != null;
    }
}
