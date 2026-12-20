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

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.Item;
import org.openhab.core.types.CommandDescription;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.StateDescription;
import org.openhab.core.types.StateOption;
import org.openhab.voice.glinerhli.internal.item.ItemSupport;

/**
 * The semantic description of an item, from which both the embedded document text and the tokens for lexical
 * matching are derived.
 *
 * @param locations labels of the parent Location groups, nearest first
 * @param equipment labels of the parent Equipment groups, nearest first
 * @param point the item label, or the item name if it has no label
 * @param options state and command option labels
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
record ItemDocument(String itemName, List<String> locations, List<String> equipment, String point, String type,
        List<String> tags, List<String> options) {

    /**
     * The words of an item for lexical matching.
     *
     * @param location words of the Location groups
     * @param target words naming what the item is, see {@link ItemDocument#targetTokens()}
     * @param grounding target words that are not location words
     * @param naming words of the point label and semantic tags that are not location words
     * @param label words of the point label that are not location words
     */
    record Tokens(Set<String> location, Set<String> target, Set<String> grounding, Set<String> naming,
            Set<String> label) {
    }

    /**
     * Describes the item with its Semantic Model hierarchy and its {@link StateDescription} and
     * {@link CommandDescription} options in the given locale.
     */
    static ItemDocument describe(Item item, SemanticHierarchy hierarchy, @Nullable Locale locale) {
        SemanticHierarchy.Placement placement = hierarchy.placementOf(item);
        String point = ItemSupport.displayName(item);
        List<String> tags = item.getTags().stream().sorted().toList();
        return new ItemDocument(item.getName(), placement.locations(), placement.equipment(), point, item.getType(),
                tags, List.copyOf(optionLabels(item, locale)));
    }

    /**
     * Returns the labels of the state and command options, or their values if they have no label.
     */
    private static Set<String> optionLabels(Item item, @Nullable Locale locale) {
        LinkedHashSet<String> labels = new LinkedHashSet<>();
        StateDescription stateDesc = item.getStateDescription(locale);
        if (stateDesc != null) {
            for (StateOption option : stateDesc.getOptions()) {
                String label = option.getLabel();
                if (label != null && !label.isBlank()) {
                    labels.add(label.trim());
                } else if (!option.getValue().isBlank()) {
                    labels.add(option.getValue().trim());
                }
            }
        }
        CommandDescription cmdDesc = item.getCommandDescription(locale);
        if (cmdDesc != null) {
            for (CommandOption option : cmdDesc.getCommandOptions()) {
                String label = option.getLabel();
                if (label != null && !label.isBlank()) {
                    labels.add(label.trim());
                } else if (!option.getCommand().isBlank()) {
                    labels.add(option.getCommand().trim());
                }
            }
        }
        return labels;
    }

    String text() {
        StringBuilder sb = new StringBuilder();
        sb.append("Location: ").append(locations.isEmpty() ? "General" : String.join(", ", locations))
                .append(" | Equipment: ").append(equipment.isEmpty() ? "Standalone" : String.join(", ", equipment))
                .append(" | Point: ").append(point).append(" | Type: ").append(type).append(" | Semantic Tags: ")
                .append(String.join(", ", tags));
        if (!options.isEmpty()) {
            sb.append(" | Options: ").append(String.join(", ", options));
        }
        return sb.toString();
    }

    Tokens tokens() {
        Set<String> locationTokens = locationTokens();
        Set<String> targetTokens = targetTokens();
        Set<String> labelTokens = new HashSet<>();
        TextTokens.tokenizeInto(null, point, labelTokens);
        Set<String> namingTokens = new HashSet<>(labelTokens);
        tags.forEach(tag -> TextTokens.tokenizeInto(null, tag, namingTokens));
        return new Tokens(locationTokens, targetTokens, Set.copyOf(TextTokens.without(targetTokens, locationTokens)),
                Set.copyOf(TextTokens.without(namingTokens, locationTokens)),
                Set.copyOf(TextTokens.without(labelTokens, locationTokens)));
    }

    private Set<String> locationTokens() {
        Set<String> tokens = new HashSet<>();
        locations.forEach(location -> TextTokens.tokenizeInto(null, location, tokens));
        return Set.copyOf(tokens);
    }

    /**
     * Collects the words naming what the item is: its name, equipment, point label, type, and semantic tags.
     * Option labels are values, not names, and are left out.
     */
    private Set<String> targetTokens() {
        Set<String> tokens = new HashSet<>();
        TextTokens.tokenizeInto(null, itemName, tokens);
        equipment.forEach(name -> TextTokens.tokenizeInto(null, name, tokens));
        TextTokens.tokenizeInto(null, point, tokens);
        TextTokens.tokenizeInto(null, type, tokens);
        tags.forEach(tag -> TextTokens.tokenizeInto(null, tag, tokens));
        return Set.copyOf(tokens);
    }
}
