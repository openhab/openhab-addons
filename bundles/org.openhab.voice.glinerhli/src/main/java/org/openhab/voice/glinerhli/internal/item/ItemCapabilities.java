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

import java.util.Set;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemUtil;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StopMoveType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.semantics.SemanticTags;
import org.openhab.core.semantics.Tag;
import org.openhab.core.types.CommandDescription;
import org.openhab.core.types.StateDescription;
import org.openhab.voice.glinerhli.internal.Intent;

/**
 * Decides which items an intent and a spoken value can apply to, by item type, accepted command types, and state
 * description. A group is judged by its base item.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class ItemCapabilities {

    private ItemCapabilities() {
    }

    /**
     * Returns whether the item can be the target of the intent: it must take the commands the intent maps to, and
     * only state queries may target read-only items.
     */
    public static boolean supports(Intent intent, Item item) {
        Item effective = ItemSupport.effectiveItem(item);
        if (effective == null) {
            return false;
        }
        String baseType = ItemUtil.getMainItemType(effective.getType());

        boolean supported = switch (intent) {
            case TURN_ON, TURN_OFF ->
                effective.getAcceptedCommandTypes().contains(OnOffType.class) || CoreItemFactory.SWITCH.equals(baseType)
                        || CoreItemFactory.DIMMER.equals(baseType) || CoreItemFactory.COLOR.equals(baseType);
            case SET_VALUE -> CoreItemFactory.DIMMER.equals(baseType) || CoreItemFactory.ROLLERSHUTTER.equals(baseType)
                    || CoreItemFactory.NUMBER.equals(baseType) || CoreItemFactory.COLOR.equals(baseType)
                    || CoreItemFactory.STRING.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(PercentType.class)
                    || effective.getAcceptedCommandTypes().contains(DecimalType.class)
                    || effective.getAcceptedCommandTypes().contains(QuantityType.class)
                    || effective.getAcceptedCommandTypes().contains(HSBType.class);
            case INCREASE,
                    DECREASE ->
                CoreItemFactory.DIMMER.equals(baseType) || CoreItemFactory.ROLLERSHUTTER.equals(baseType)
                        || CoreItemFactory.NUMBER.equals(baseType)
                        || effective.getAcceptedCommandTypes().contains(IncreaseDecreaseType.class)
                        || effective.getAcceptedCommandTypes().contains(PercentType.class)
                        || effective.getAcceptedCommandTypes().contains(UpDownType.class)
                        || effective.getAcceptedCommandTypes().contains(DecimalType.class);
            case OPEN, CLOSE -> CoreItemFactory.ROLLERSHUTTER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(UpDownType.class);
            case STOP -> CoreItemFactory.ROLLERSHUTTER.equals(baseType) || CoreItemFactory.PLAYER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(StopMoveType.class)
                    || effective.getAcceptedCommandTypes().contains(PlayPauseType.class);
            case TOGGLE -> CoreItemFactory.SWITCH.equals(baseType) || CoreItemFactory.DIMMER.equals(baseType)
                    || CoreItemFactory.COLOR.equals(baseType) || CoreItemFactory.PLAYER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(OnOffType.class)
                    || effective.getAcceptedCommandTypes().contains(PlayPauseType.class);
            case PLAY, PAUSE -> CoreItemFactory.PLAYER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(PlayPauseType.class);
            case NEXT, PREVIOUS -> CoreItemFactory.PLAYER.equals(baseType)
                    || effective.getAcceptedCommandTypes().contains(NextPreviousType.class);
            case LOCK, UNLOCK -> CoreItemFactory.SWITCH.equals(baseType) && isTaggedAsLock(item);
            case QUERY_STATE -> true;
        };
        // Reading the state description is slow. It comes last.
        return supported && (intent == Intent.QUERY_STATE || !isReadOnly(effective));
    }

    /**
     * A switch near a lock may do something else, e.g. enable automatic locking. So the item itself must be tagged.
     * Custom tags below "Lock" or "LockState" count, as the item would otherwise be switched like any other.
     */
    private static boolean isTaggedAsLock(Item item) {
        Set<String> tags = item.getTags();
        return !tags.contains("Status")
                && tags.stream().anyMatch(tag -> isTagOrSubTag(tag, "Lock") || isTagOrSubTag(tag, "LockState"));
    }

    private static boolean isTagOrSubTag(String tag, String parentTag) {
        if (tag.equals(parentTag)) {
            return true;
        }
        Class<? extends Tag> tagClass = SemanticTags.getById(tag);
        Class<? extends Tag> parentClass = SemanticTags.getById(parentTag);
        return tagClass != null && parentClass != null && parentClass.isAssignableFrom(tagClass);
    }

    /**
     * Rejects items that cannot take the unit of the spoken value, e.g. a percentage for a {@code Number:Temperature}
     * or a temperature for a {@code Dimmer}. Plain {@code Number} items take any unit.
     *
     * @param value spoken value with its unit, or {@code null} if it has none
     */
    public static boolean acceptsUnit(@Nullable QuantityType<?> value, Item item) {
        Item effective = ItemSupport.effectiveItem(item);
        if (value == null || effective == null) {
            return true;
        }
        Unit<?> valueUnit = value.getUnit();
        if (effective instanceof NumberItem numberItem && numberItem.getDimension() != null) {
            Unit<?> itemUnit = numberItem.getUnit();
            return itemUnit == null || valueUnit.isCompatible(itemUnit) || valueUnit.inverse().isCompatible(itemUnit);
        }
        return CoreItemFactory.NUMBER.equals(effective.getType()) || valueUnit.isCompatible(Units.ONE);
    }

    /**
     * @return whether the item takes a number, e.g. a percentage or a temperature
     */
    public static boolean acceptsNumber(Item item) {
        Item effective = ItemSupport.effectiveItem(item);
        return effective != null && effective.getAcceptedCommandTypes().stream()
                .anyMatch(type -> type == PercentType.class || type == DecimalType.class || type == QuantityType.class);
    }

    /**
     * @return whether the item offers selectable options, e.g. the inputs of a receiver. Such an item only takes its
     *         options, while a String item without options takes any text.
     */
    public static boolean hasDescriptionOptions(Item item) {
        CommandDescription commandDescription = item.getCommandDescription();
        if (commandDescription != null && !commandDescription.getCommandOptions().isEmpty()) {
            return true;
        }
        StateDescription stateDescription = item.getStateDescription();
        return stateDescription != null && !stateDescription.getOptions().isEmpty();
    }

    /**
     * @return whether the state description marks the item as read-only, e.g. a sensor
     */
    public static boolean isReadOnly(Item item) {
        StateDescription stateDescription = item.getStateDescription();
        return stateDescription != null && stateDescription.isReadOnly();
    }
}
