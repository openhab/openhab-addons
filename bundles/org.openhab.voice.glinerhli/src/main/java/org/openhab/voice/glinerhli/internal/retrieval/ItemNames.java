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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.items.Item;
import org.openhab.core.items.Metadata;
import org.openhab.core.items.MetadataKey;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.SemanticsService;
import org.openhab.core.semantics.Tag;
import org.openhab.voice.glinerhli.internal.item.ItemSupport;

/**
 * Reads the names of items besides their labels: their synonyms metadata, the same one openHAB's standard interpreter
 * uses, and the labels and synonyms of their semantic tags, e.g. "AC" for an air conditioner.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
final class ItemNames {

    static final String SYNONYMS_NAMESPACE = "synonyms";

    private final MetadataRegistry metadataRegistry;
    private final SemanticTagRegistry semanticTagRegistry;
    private final SemanticsService semanticsService;

    ItemNames(MetadataRegistry metadataRegistry, SemanticTagRegistry semanticTagRegistry,
            SemanticsService semanticsService) {
        this.metadataRegistry = metadataRegistry;
        this.semanticTagRegistry = semanticTagRegistry;
        this.semanticsService = semanticsService;
    }

    /**
     * Returns the display names of the items, without duplicates.
     */
    static List<String> displayNames(List<Item> items) {
        return items.stream().map(ItemSupport::displayName).distinct().toList();
    }

    /**
     * Reads the synonyms metadata of the items. Its value is a comma-separated list of names.
     */
    List<String> synonymsOf(List<Item> items) {
        List<String> synonyms = new ArrayList<>();
        for (Item item : items) {
            Metadata metadata = metadataRegistry.get(new MetadataKey(SYNONYMS_NAMESPACE, item.getName()));
            if (metadata != null) {
                Arrays.stream(metadata.getValue().split(",")).map(String::trim).filter(synonym -> !synonym.isEmpty())
                        .forEach(synonyms::add);
            }
        }
        return List.copyOf(synonyms);
    }

    /**
     * Returns the labels and synonyms of the semantic tags of the items.
     */
    List<String> tagNamesOf(List<Item> items, Locale locale) {
        List<String> names = new ArrayList<>();
        for (Item item : items) {
            for (String tag : item.getTags()) {
                Class<? extends Tag> tagClass = semanticTagRegistry.getTagClassById(tag);
                if (tagClass != null) {
                    names.addAll(semanticsService.getLabelAndSynonyms(tagClass, locale));
                }
            }
        }
        return List.copyOf(names);
    }

    /**
     * Returns the labels and synonyms of the semantic tags of the locations. Locations of a kind of "Outdoor", e.g. a
     * garden, are named "Outdoor" too.
     */
    List<String> locationTagNamesOf(List<Item> locations, Locale locale) {
        List<String> names = new ArrayList<>(tagNamesOf(locations, locale));
        Class<? extends Tag> outdoor = semanticTagRegistry.getTagClassById("Outdoor");
        if (outdoor != null && locations.stream().flatMap(location -> location.getTags().stream())
                .map(semanticTagRegistry::getTagClassById)
                .anyMatch(tagClass -> tagClass != null && outdoor.isAssignableFrom(tagClass))) {
            names.addAll(semanticsService.getLabelAndSynonyms(outdoor, locale));
        }
        return names.stream().distinct().toList();
    }

    /**
     * Returns the labels, synonyms and tag names of the items.
     */
    List<String> allNamesOf(List<Item> items, Locale locale) {
        return Stream.of(displayNames(items), synonymsOf(items), tagNamesOf(items, locale)).flatMap(List::stream)
                .toList();
    }
}
