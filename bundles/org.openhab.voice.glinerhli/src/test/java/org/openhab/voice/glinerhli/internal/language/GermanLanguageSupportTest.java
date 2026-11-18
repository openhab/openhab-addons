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
 * Tests for the {@link GermanLanguageSupport} rules used to distrust statements and to ground utterances on item
 * metadata.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class GermanLanguageSupportTest {

    private final LanguageSupport german = new GermanLanguageSupport();

    @Test
    void distinguishesQuestionsFromStatements() {
        assertTrue(german.isQuestion("Wie warm ist es im Wohnzimmer"));
        assertTrue(german.isQuestion("Ist das Fenster offen"));
        assertTrue(german.isQuestion("Ist es im Büro warm"));
        assertFalse(german.isQuestion("Es ist zu dunkel in der Küche"));
        assertFalse(german.isQuestion("Mir ist kalt"));
        assertFalse(german.isQuestion("Im Büro ist es zu warm"));
    }

    @Test
    void recognizesActionWordsButNotTargets() {
        assertTrue(german.isActionWord("aus"));
        assertTrue(german.isActionWord("öffne"));
        assertFalse(german.isActionWord("licht"));
    }

    @Test
    void recognizesRequestsForInformation() {
        assertTrue(german.asksForState("Wie laut ist der Lautsprecher in der Küche"));
        assertFalse(german.asksForState("Schalte das Licht ein"));
    }

    @Test
    void recognizesTheSpeakerRoom() {
        assertTrue(german.namesSpeakerRoom("hier", "Schalte die Heizung hier aus"));
        assertTrue(german.namesSpeakerRoom("Zimmer", "Schalte die Heizung in diesem Zimmer aus"));
        assertFalse(german.namesSpeakerRoom("Wohnzimmer", "Schalte die Heizung im Wohnzimmer aus"));
    }

    @Test
    void resolvesSynonymPhrasesAndCompoundNouns() {
        assertTrue(german.synonyms("wohnzimmer", false).contains(List.of("living", "room")));
        assertTrue(german.synonyms("deckenlicht", false).contains(List.of("ceiling", "light")));
        assertTrue(german.synonyms("luftfeuchtigkeit", false).contains(List.of("humidity")));
        // Compound qualifiers are resolved too, including linking elements ("Küche" + "n" + "fenster")
        Set<List<String>> cellarLight = german.synonyms("kellerlicht", false);
        assertTrue(cellarLight.contains(List.of("light")) && cellarLight.contains(List.of("cellar")),
                cellarLight.toString());
        Set<List<String>> kitchenWindow = german.synonyms("küchenfenster", false);
        assertTrue(kitchenWindow.contains(List.of("window")) && kitchenWindow.contains(List.of("kitchen")),
                kitchenWindow.toString());
        // Explicit entries take precedence over compound parts ("Waschküche" is no kitchen)
        assertEquals(Set.of(List.of("laundry", "room")), german.synonyms("waschküche", false));
        // Short keys such as "bad" (bathroom) must not match as compound parts
        assertFalse(german.synonyms("sonnenbad", false).contains(List.of("bathroom")));
    }

    @Test
    void resolvesPropertyAdjectivesOnlyForStateQueries() {
        assertTrue(german.synonyms("kalt", false).isEmpty());
        assertTrue(german.synonyms("kalt", true).contains(List.of("temperature")));
    }
}
