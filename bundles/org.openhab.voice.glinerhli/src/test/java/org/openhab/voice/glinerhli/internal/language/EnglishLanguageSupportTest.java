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
package org.openhab.voice.glinerhli.internal.language;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Tests for the {@link EnglishLanguageSupport} rules used to distrust statements and to ground utterances on item
 * metadata.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class EnglishLanguageSupportTest {

    private final LanguageSupport english = new EnglishLanguageSupport();

    @Test
    void distinguishesQuestionsFromStatements() {
        assertTrue(english.isQuestion("What is the humidity"));
        assertTrue(english.isQuestion("Is the front door open"));
        assertTrue(english.isQuestion("Can you turn on the light?"));
        assertFalse(english.isQuestion("It is too dark in the kitchen"));
        assertFalse(english.isQuestion("The kitchen light is broken"));
    }

    @Test
    void recognizesActionWordsButNotTargets() {
        assertTrue(english.isActionWord("on"));
        assertTrue(english.isActionWord("open"));
        assertTrue(english.isActionWord("warmer"));
        assertTrue(english.isActionWord("all"));
        assertFalse(english.isActionWord("light"));
        assertFalse(english.isActionWord("playback"));
    }

    @Test
    void recognizesRequestsForInformation() {
        assertTrue(english.asksForState("What is the electricity tariff"));
        assertTrue(english.asksForState("Is the kitchen window closed"));
        assertFalse(english.asksForState("Can you turn on the light?"));
    }

    @Test
    void recognizesTheSpeakerRoom() {
        assertTrue(english.namesSpeakerRoom("room", "Turn off the heating in this room"));
        assertTrue(english.namesSpeakerRoom("This  Room", "Turn off the heating in this room"));
        assertTrue(english.namesSpeakerRoom("here", "Is it warm here?"));
        assertFalse(english.namesSpeakerRoom("room", "Turn on the light in Oliver's room"));
        assertFalse(english.namesSpeakerRoom("living room", "Turn on the living room light in this room"));
        assertFalse(english.namesSpeakerRoom("there", "Is it warm there?"));
    }

    @Test
    void resolvesSynonymsComparativesAndCompoundNouns() {
        assertTrue(english.synonyms("music", false).contains(List.of("playback")));
        assertTrue(english.synonyms("warmer", false).contains(List.of("temperature")));
        // Compound parts are joined directly, without the linking elements of other languages
        Set<List<String>> bulbLamp = english.synonyms("bulblamp", false);
        assertTrue(bulbLamp.containsAll(english.synonyms("bulb", false)), bulbLamp.toString());
        assertEquals(english.synonyms("lamp", false), english.synonyms("bulbslamp", false));
    }

    @Test
    void resolvesPropertyAdjectivesOnlyForStateQueries() {
        assertTrue(english.synonyms("warm", false).isEmpty());
        assertTrue(english.synonyms("warm", true).contains(List.of("temperature")));
        assertTrue(english.expandSemanticTokens(Set.of("music")).contains("speaker"));
    }
}
