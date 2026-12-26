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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;

/**
 * Tests for {@link QueryTerm}.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class QueryTermTest {

    private static final LanguageSupport ENGLISH = LanguageRegistry.forLocale(Locale.ENGLISH);

    private static Map<String, QueryTerm> extract(Intent intent, String utterance) {
        return QueryTerm.extract(ENGLISH, intent, null, null, utterance).stream()
                .collect(Collectors.toMap(QueryTerm::token, Function.identity()));
    }

    @Test
    void extractsWordsWithTheirSynonymsWithoutTheWordItself() {
        Map<String, QueryTerm> terms = extract(Intent.TURN_ON, "turn on the lamp");
        assertEquals(Set.of("lamp"), terms.keySet());
        QueryTerm lamp = terms.get("lamp");
        assertNotNull(lamp);
        assertEquals(Set.of(List.of("light")), lamp.alternatives());
        assertTrue(lamp.names());
    }

    @Test
    void actionWordsNameATargetOnlyThroughTheirSynonyms() {
        QueryTerm warmer = extract(Intent.INCREASE, "warmer").get("warmer");
        assertNotNull(warmer);
        assertTrue(warmer.actionWord());
        assertTrue(warmer.names());
        assertFalse(warmer.hitsExactly(Set.of("warmer")));
        assertTrue(warmer.hitsAny(Set.of("temperature")));
    }

    @Test
    void fallbacksOnlyMatchAsAWhole() {
        QueryTerm outside = extract(Intent.QUERY_STATE, "outside").get("outside");
        assertNotNull(outside);
        assertTrue(outside.hitsAny(Set.of("weather")));
        assertFalse(outside.hitsAny(Set.of("charging", "station")));
        assertEquals(0.5f, outside.match(Set.of("weather"), false));
        assertFalse(outside.withoutFallbacks().hitsAny(Set.of("weather")));
    }

    @Test
    void scoresExactHitsAboveHitsOfAlternatives() {
        QueryTerm term = new QueryTerm("cellar", Set.of(List.of("basement"), List.of("lower", "floor")), Set.of(),
                false);
        assertEquals(1.0f, term.match(Set.of("cellar"), false));
        assertEquals(0.5f, term.match(Set.of("basement"), false));
        assertEquals(0.25f, term.match(Set.of("lower"), false));
        assertEquals(0.5f, term.match(Set.of("basement", "lower"), false));
        assertEquals(0.75f, term.match(Set.of("basement", "lower"), true));
    }
}
