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

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;

/**
 * Tests for {@link TextTokens}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class TextTokensTest {

    private static Set<String> tokenize(@Nullable LanguageSupport stopWords, String text) {
        Set<String> tokens = new HashSet<>();
        TextTokens.tokenizeInto(stopWords, text, tokens);
        return tokens;
    }

    @Test
    void splitsCamelCaseWhileKeepingTheWordAsWritten() {
        assertEquals(Set.of("livingroomlight", "living", "room", "light"), tokenize(null, "LivingRoomLight"));
        assertTrue(tokenize(null, "SoC").contains("soc"));
    }

    @Test
    void addsTheSingularOfPluralsAndDropsShortWordsAndPunctuation() {
        assertEquals(Set.of("lights", "light", "garden"), tokenize(null, "Lights, garden!"));
        assertEquals(Set.of("gas"), tokenize(null, "gas"));
        assertEquals(Set.of("tv"), tokenize(null, "a TV"));
        assertEquals("light", TextTokens.singular("lights"));
        assertEquals("gas", TextTokens.singular("gas"));
    }

    @Test
    void dropsStopWordsOnlyWhenALanguageIsGiven() {
        LanguageSupport english = LanguageRegistry.forLocale(Locale.ENGLISH);
        assertEquals(Set.of("kitchen", "light"), tokenize(english, "turn on the kitchen light"));
        assertTrue(tokenize(null, "turn on the kitchen light").contains("the"));
    }

    @Test
    void expandsQueryTokensWithSynonyms() {
        LanguageSupport english = LanguageRegistry.forLocale(Locale.ENGLISH);
        assertTrue(TextTokens.tokenizeQuery(english, "the lamp").containsAll(Set.of("lamp", "light")));
    }

    @Test
    void computesTheOverlapOfQueryTokens() {
        assertEquals(0.5f, TextTokens.overlapRatio(Set.of("kitchen", "light"), Set.of("light", "ceiling")));
        assertEquals(0.0f, TextTokens.overlapRatio(Set.of(), Set.of("light")));
        assertEquals(Set.of("a", "b"), TextTokens.union(Set.of("a"), Set.of("b")));
        assertEquals(Set.of("a"), TextTokens.without(Set.of("a", "b"), Set.of("b")));
    }
}
