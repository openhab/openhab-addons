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
import java.util.stream.Stream;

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
 * matching are derived. Only the item's own synonyms are in the text. The synonyms of its location and equipment are
 * only matched as words.
 *
 * @param locations labels of the parent Location groups, nearest first
 * @param locationSynonyms synonyms of the parent Location groups
 * @param locationTagNames labels and synonyms of the semantic tags of the parent Location groups, see
 *            {@link ItemNames#locationTagNamesOf}
 * @param equipment labels of the parent Equipment groups, nearest first
 * @param equipmentSynonyms synonyms of the parent Equipment groups
 * @param equipmentTagNames labels and synonyms of the semantic tags of the parent Equipment groups
 * @param point the item label, or the item name if it has no label
 * @param synonyms the synonyms of the item
 * @param tagNames the labels and synonyms of the item's semantic tags
 * @param options state and command option labels
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - Synonyms and tag names
 */
@NonNullByDefault
record ItemDocument(String itemName, List<String> locations, List<String> locationSynonyms,
        List<String> locationTagNames, List<String> equipment, List<String> equipmentSynonyms,
        List<String> equipmentTagNames, String point, List<String> synonyms, String type, List<String> tags,
        List<String> tagNames, List<String> options) {

    /**
     * The words of an item for lexical matching.
     *
     * @param location words of the Location groups
     * @param target words naming what the item is, see {@link ItemDocument#targetTokens()}
     * @param grounding target words that are not location words
     * @param naming words of the item's label, synonyms and tags that are not location words
     * @param names the words of the label and of each synonym, one set per name, without location words
     */
    record Tokens(ItemWords location, ItemWords target, ItemWords grounding, ItemWords naming,
            List<Set<String>> names) {
    }

    /**
     * Describes the item with its Semantic Model hierarchy and its {@link StateDescription} and
     * {@link CommandDescription} options in the given locale.
     */
    static ItemDocument describe(Item item, SemanticHierarchy hierarchy, ItemNames names, Locale locale) {
        SemanticHierarchy.Placement placement = hierarchy.placementOf(item);
        List<Item> locations = placement.locations();
        List<Item> equipment = placement.equipment();
        String point = ItemSupport.displayName(item);
        List<String> tags = item.getTags().stream().sorted().toList();
        return new ItemDocument(item.getName(), ItemNames.displayNames(locations), names.synonymsOf(locations),
                names.locationTagNamesOf(locations, locale), ItemNames.displayNames(equipment),
                names.synonymsOf(equipment), names.tagNamesOf(equipment, locale), point,
                names.synonymsOf(List.of(item)), item.getType(), tags, names.tagNamesOf(List.of(item), locale),
                List.copyOf(optionLabels(item, locale)));
    }

    /**
     * Returns the labels of the state and command options, or their values if they have no label.
     */
    static Set<String> optionLabels(Item item, @Nullable Locale locale) {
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
                .append(" | Point: ").append(point);
        if (!synonyms.isEmpty()) {
            sb.append(" | Synonyms: ").append(String.join(", ", synonyms));
        }
        sb.append(" | Type: ").append(type).append(" | Semantic Tags: ").append(String.join(", ", tags));
        if (!options.isEmpty()) {
            sb.append(" | Options: ").append(String.join(", ", options));
        }
        return sb.toString();
    }

    Tokens tokens() {
        ItemWords location = new ItemWords(tokenize(locations, locationSynonyms), tokenizeEach(locationTagNames));
        ItemWords naming = new ItemWords(tokenize(List.of(point), synonyms, tags), tokenizeEach(tagNames));
        ItemWords target = targetTokens(naming);
        // Leave out the words of the location's label and synonyms. Keep the words of its tags. They may name the items
        // in it, e.g. "boiler" in a room tagged "Boiler Room".
        Set<String> locationNames = location.own();
        List<Set<String>> names = Stream.concat(Stream.of(point), synonyms.stream())
                .map(name -> Set.copyOf(TextTokens.without(tokenize(List.of(name)), locationNames))).toList();
        return new Tokens(location, target, target.minus(locationNames), naming.minus(locationNames), names);
    }

    /**
     * Collects the words naming what the item is: its name, equipment, point label, synonyms, type, and semantic tags.
     * Option labels are values, not names, and are left out.
     */
    private ItemWords targetTokens(ItemWords naming) {
        return naming.plus(new ItemWords(tokenize(List.of(itemName, type), equipment, equipmentSynonyms),
                tokenizeEach(equipmentTagNames)));
    }

    @SafeVarargs
    private static Set<String> tokenize(List<String>... texts) {
        Set<String> tokens = new HashSet<>();
        for (List<String> list : texts) {
            list.forEach(text -> TextTokens.tokenizeInto(null, text, tokens));
        }
        return Set.copyOf(tokens);
    }

    private static List<Set<String>> tokenizeEach(List<String> names) {
        return names.stream().map(name -> tokenize(List.of(name))).filter(tokens -> !tokens.isEmpty()).toList();
    }
}
