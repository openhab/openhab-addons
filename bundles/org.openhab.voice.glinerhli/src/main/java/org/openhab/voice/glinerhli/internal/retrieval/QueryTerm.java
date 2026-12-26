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
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;

/**
 * An utterance word with the alternative phrases it may refer to (see {@link LanguageSupport#synonyms}). Action,
 * query, and scope keywords never name a target themselves, but their synonyms may (e.g. "warmer" names a
 * temperature).
 *
 * @param fallbacks phrases the word refers to if no item matches it or its alternatives, see
 *            {@link LanguageSupport#fallbackSynonyms}
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
record QueryTerm(String token, Set<List<String>> alternatives, Set<List<String>> fallbacks, boolean actionWord) {

    /** How much a match on a tag name counts, compared with one on the item's own words. Many items share a tag. */
    static final float TAG_WEIGHT = 0.25f;

    QueryTerm withoutFallbacks() {
        return fallbacks.isEmpty() ? this : new QueryTerm(token, alternatives, Set.of(), actionWord);
    }

    boolean names() {
        return !actionWord || !alternatives.isEmpty();
    }

    boolean hitsExactly(Set<String> itemTokens) {
        return !actionWord && itemTokens.contains(token);
    }

    boolean hitsAny(Set<String> itemTokens) {
        return hitsExactly(itemTokens) || alternatives.stream().flatMap(List::stream).anyMatch(itemTokens::contains)
                || hitsFallback(itemTokens);
    }

    /**
     * Returns {@code true} if all words of a fallback are in the item tokens. "Station" alone does not name a weather
     * station.
     */
    private boolean hitsFallback(Set<String> itemTokens) {
        return fallbacks.stream().anyMatch(itemTokens::containsAll);
    }

    /**
     * Returns {@code true} if all words of an alternative are in the item tokens, e.g. both of "front door".
     */
    boolean hitsWholeAlternative(Set<String> itemTokens) {
        return alternatives.stream().anyMatch(itemTokens::containsAll);
    }

    boolean hitsAny(ItemWords.Heard itemWords) {
        return hitsAny(itemWords.own()) || hitsAny(itemWords.fromTags());
    }

    /**
     * Scores a match on a tag name lower than one on the item's own words, see {@link #TAG_WEIGHT}.
     */
    float match(ItemWords.Heard itemWords, boolean combineAlternatives) {
        return Math.max(match(itemWords.own(), combineAlternatives),
                TAG_WEIGHT * match(itemWords.fromTags(), combineAlternatives));
    }

    /**
     * Scores 1 for an exact hit, otherwise up to 0.5 by the fraction of an alternative's words found, so that
     * "living room" prefers "Living Room" over another "... Room". Alternatives are interchangeable,
     * so only the best one counts unless {@code combineAlternatives} is set: a location matching several
     * alternatives (e.g. a word translated as both "cellar" and "basement") is more specific.
     */
    float match(Set<String> itemTokens, boolean combineAlternatives) {
        if (hitsExactly(itemTokens)) {
            return 1.0f;
        }
        float best = hitsFallback(itemTokens) ? 1.0f : 0.0f;
        float sum = best;
        for (List<String> alternative : alternatives) {
            float fraction = (float) alternative.stream().filter(itemTokens::contains).count() / alternative.size();
            best = Math.max(best, fraction);
            sum += fraction;
        }
        return 0.5f * (combineAlternatives ? sum : best);
    }

    /**
     * Returns the words of the terms and words with the same meaning, e.g. "shutter" for "blinds". A tag name matches
     * if all of its words are in it.
     */
    static Set<String> words(List<QueryTerm> terms) {
        Set<String> words = new HashSet<>();
        for (QueryTerm term : terms) {
            words.add(term.token());
            term.alternatives().forEach(words::addAll);
            term.fallbacks().forEach(words::addAll);
        }
        return words;
    }

    /**
     * Splits the device slot, location slot, and full utterance into words with their synonym expansions (and, for
     * state queries, property adjectives such as "warm").
     */
    static List<QueryTerm> extract(LanguageSupport language, Intent intent, @Nullable String device,
            @Nullable String location, @Nullable String utterance) {
        Set<String> rawTokens = new LinkedHashSet<>();
        if (device != null) {
            TextTokens.tokenizeInto(language, device, rawTokens);
        }
        if (location != null) {
            TextTokens.tokenizeInto(language, location, rawTokens);
        }
        if (utterance != null) {
            TextTokens.tokenizeInto(language, utterance, rawTokens);
        }
        List<QueryTerm> terms = new ArrayList<>(rawTokens.size());
        for (String token : rawTokens) {
            Set<List<String>> alternatives = new HashSet<>(language.synonyms(token, intent == Intent.QUERY_STATE));
            alternatives.remove(List.of(token));
            terms.add(new QueryTerm(token, Set.copyOf(alternatives), language.fallbackSynonyms(token),
                    language.isActionWord(token)));
        }
        return terms;
    }
}
