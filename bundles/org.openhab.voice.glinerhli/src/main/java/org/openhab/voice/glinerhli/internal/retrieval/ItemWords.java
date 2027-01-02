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
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Words that name an item. The names of its semantic tags are kept apart. A tag name only matches if the request has
 * all of its words, e.g. "living room" but not just "room".
 *
 * @param own the words of the item's own names
 * @param tagNames the words of each label and synonym of the semantic tags
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
record ItemWords(Set<String> own, List<Set<String>> tagNames) {

    ItemWords plus(ItemWords other) {
        return new ItemWords(Set.copyOf(TextTokens.union(own, other.own)),
                Stream.concat(tagNames.stream(), other.tagNames.stream()).toList());
    }

    /**
     * Removes these words, e.g. the name of the item's location. A tag name then matches even if the request does not
     * have them.
     */
    ItemWords minus(Set<String> words) {
        return new ItemWords(Set.copyOf(TextTokens.without(own, words)), tagNames.stream()
                .map(name -> Set.copyOf(TextTokens.without(name, words))).filter(name -> !name.isEmpty()).toList());
    }

    /**
     * Returns the words a request can match: the item's own words, and the words of the tag names the request has.
     *
     * @param requestWords the words of the request and their synonyms, see {@link QueryTerm#words}
     */
    Heard heardIn(Set<String> requestWords) {
        Set<String> fromTags = new HashSet<>();
        for (Set<String> name : tagNames) {
            if (name.stream().allMatch(
                    word -> requestWords.contains(word) || requestWords.contains(TextTokens.singular(word)))) {
                fromTags.addAll(name);
            }
        }
        return new Heard(own, fromTags);
    }

    /**
     * The words of an item that a request can match. A match on a tag name scores lower than a match on the item's own
     * words. Many items share a tag, e.g. two rooms both tagged "Bathroom".
     *
     * @param fromTags the words of the tag names that match the request
     */
    record Heard(Set<String> own, Set<String> fromTags) {

        Heard plus(Heard other) {
            return new Heard(TextTokens.union(own, other.own), TextTokens.union(fromTags, other.fromTags));
        }
    }
}
