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
import java.util.Locale;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;

/**
 * Splits utterances and item descriptions into words for lexical matching.
 * <p>
 * Unlike {@link org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder}, which keeps the words of the
 * utterance as the model sees them, this drops punctuation and short words and folds plurals, so that utterance words
 * can be compared with item words.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
final class TextTokens {

    private TextTokens() {
    }

    /**
     * Tokenizes the text without stop words and adds the words of their synonyms.
     */
    static Set<String> tokenizeQuery(LanguageSupport language, String text) {
        Set<String> tokens = new HashSet<>();
        tokenizeInto(language, text, tokens);
        return language.expandSemanticTokens(Set.copyOf(tokens));
    }

    /**
     * Adds the lower case words of the text with at least two characters to the target, and the singular of plural
     * words. Words in camelCase are added both as written and split.
     *
     * @param stopWords language whose query stop words are left out, or {@code null} to keep all words
     */
    static void tokenizeInto(@Nullable LanguageSupport stopWords, String text, Set<String> target) {
        // Split camelCase boundaries (e.g. item names) in addition to keeping the words as written, as splitting
        // abbreviations such as "SoC" would lose them
        String spaced = text + " " + text.replaceAll("([a-z\\d])([A-Z])", "$1 $2");
        String[] parts = spaced.split("[^\\p{L}\\p{Nd}]+");
        for (String part : parts) {
            if (part.length() < 2) {
                continue;
            }
            String lower = part.toLowerCase(Locale.ROOT);
            if (stopWords != null && stopWords.isQueryStopWord(lower)) {
                continue;
            }
            target.add(lower);
            target.add(singular(lower));
        }
    }

    /**
     * Returns the word without a plural "s", as added by {@link #tokenizeInto}.
     */
    static String singular(String token) {
        return token.length() > 3 && token.endsWith("s") ? token.substring(0, token.length() - 1) : token;
    }

    static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> union = new HashSet<>(first);
        union.addAll(second);
        return union;
    }

    static Set<String> without(Set<String> tokens, Set<String> removed) {
        Set<String> rest = new HashSet<>(tokens);
        rest.removeAll(removed);
        return rest;
    }

    /**
     * @return the fraction of the query tokens contained in the item tokens
     */
    static float overlapRatio(Set<String> queryTokens, Set<String> itemTokens) {
        if (queryTokens.isEmpty() || itemTokens.isEmpty()) {
            return 0.0f;
        }
        int hits = 0;
        for (String token : queryTokens) {
            if (itemTokens.contains(token)) {
                hits++;
            }
        }
        return (float) hits / queryTokens.size();
    }
}
