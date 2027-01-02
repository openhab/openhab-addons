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

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.ShortCommand;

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
        assertTrue(german.isActionWord("auf"));
        assertTrue(german.isActionWord("wie"));
        assertTrue(german.isActionWord("status"));
        assertFalse(german.isActionWord("licht"));
    }

    @Test
    void recognizesRequestsForInformation() {
        assertTrue(german.asksForState("Wie laut ist der Lautsprecher in der Küche"));
        assertFalse(german.asksForState("Schalte das Licht ein"));
        assertTrue(german.asksForState("Kannst du mir sagen, ob das Fenster offen ist"));
        assertTrue(german.asksForState("Status der Waschmaschine"));
        assertTrue(german.asksForState("Garagentor Status"));
        assertFalse(german.asksForState("Schalte das Status Licht ein"));
        assertFalse(german.asksForState("Mach das Licht so hell wie möglich"));
        assertFalse(german.asksForState("Mach das Licht genauso hell wie gestern"));
    }

    @Test
    void excludesUtterancesThatAreNoImmediateCommand() {
        for (String utterance : List.of("Mach das Garagentor nicht auf", "Schalte kein Licht ein",
                "Schalte alle Lichter außer dem in der Küche aus", "Schalte alle Lichter bis auf die Küche aus",
                "Schalte das Licht in zehn Minuten aus", "Schalte die Heizung für 2 Stunden ein",
                "Öffne den Rollladen um 8 Uhr", "Öffne den Rollladen um acht Uhr", "Schalte das Licht morgen ein",
                "Schalte das Licht später aus", "Schalte das Licht ein, wenn es dunkel wird",
                "Das Garagentor ist offen", "Die Rollläden sind zu")) {
            assertTrue(german.excludesCommand(utterance), utterance);
        }
        for (String utterance : List.of("Schalte das Licht in der Küche aus", "Kannst du das Licht einschalten?",
                "Stell den Timer auf 10 Minuten", "Mach es um 2 Grad wärmer", "Guten Morgen, mach das Licht an",
                "Schalte die Uhr ein", "Stell die Heizung im Wohnzimmer auf 21,5 Grad")) {
            assertFalse(german.excludesCommand(utterance), utterance);
        }
        assertNull(german.openCloseCommand("Mach das Garagentor nicht auf"));
        assertTrue(german.isQueryStopWord("sagen"));
    }

    @Test
    void extractsTargetNumbersWithTheirWholeUnit() {
        assertEquals("5", german.extractAbsoluteTargetNumber("Stell die Lautstärke auf 5 für mich"));
        assertEquals("5", german.extractAbsoluteTargetNumber("Stell die Lautstärke in der Küche auf 5 bitte"));
        assertEquals("5", german.extractAbsoluteTargetNumber("Stell die Lautstärke auf 5 in der Küche"));
        // "am" is the unit symbol of attometre as well
        assertEquals("5", german.extractAbsoluteTargetNumber("Stell die Lautstärke auf 5 am Fernseher"));
        assertEquals("5 Minuten", german.extractAbsoluteTargetNumber("Stell den Timer auf 5 Minuten"));
        assertEquals("21,5 Grad", german.extractAbsoluteTargetNumber("Stell die Heizung auf 21,5 Grad"));
        assertEquals("20 cm", german.extractAbsoluteTargetNumber("Stell das Licht auf 20 cm"));
        assertEquals("2700 K", german.extractAbsoluteTargetNumber("Stell das Licht auf 2700 K"));
        assertEquals("3 kW", german.extractAbsoluteTargetNumber("Stell die Leistung auf 3 kW"));
        assertEquals("3 Kilowatt", german.extractAbsoluteTargetNumber("Stell die Leistung auf 3 Kilowatt"));
        assertEquals("10 A", german.extractAbsoluteTargetNumber("Stell den Ladestrom auf 10 A"));
        assertEquals("21 C", german.extractAbsoluteTargetNumber("Stell die Heizung auf 21 C"));
        assertEquals("70 Grad Fahrenheit",
                german.extractAbsoluteTargetNumber("Stell die Heizung auf 70 Grad Fahrenheit"));
        assertEquals("50%", german.extractAbsoluteTargetNumber("Stell das Licht auf 50% bitte"));
        assertEquals("50 Prozent", german.extractAbsoluteTargetNumber("Stell das Licht auf 50 Prozent bitte"));
    }

    @Test
    void normalizesSignsAndSpokenUnits() {
        assertEquals("20 °C", german.normalizeValue("20 Grad Celsius"));
        assertEquals("20 °C", german.normalizeValue("20 Celsius"));
        assertEquals("-18", german.normalizeValue("minus 18 Grad"));
        assertEquals("-18", german.normalizeValue("minus achtzehn Grad"));
        assertEquals("-18 °C", german.normalizeValue("minus 18 Grad Celsius"));
        assertEquals("30 min", german.normalizeValue("30 Minuten"));
        assertEquals("2 h", german.normalizeValue("zwei Stunden"));
        assertEquals("21.5 °C", german.normalizeValue("21,5 Grad Celsius"));
        assertEquals("3 kWh", german.normalizeValue("3 Kilowattstunden"));
    }

    @Test
    void dropsThousandsSeparators() {
        assertEquals("3500 W", german.normalizeValue("3.500 Watt"));
        assertEquals("1234567", german.normalizeValue("1.234.567"));
        assertEquals("3500.5 W", german.normalizeValue("3.500,5 Watt"));
        // Not groups of three digits, so these are decimals
        assertEquals("3.5 W", german.normalizeValue("3.5 Watt"));
        assertEquals("0.125", german.normalizeValue("0.125"));
        assertEquals("21.5 °C", german.normalizeValue("21,5 Grad Celsius"));
    }

    @Test
    void recognizesTheSpeakerRoom() {
        assertTrue(german.namesSpeakerRoom("hier", "Schalte die Heizung hier aus"));
        assertTrue(german.namesSpeakerRoom("Zimmer", "Schalte die Heizung in diesem Zimmer aus"));
        assertFalse(german.namesSpeakerRoom("Wohnzimmer", "Schalte die Heizung im Wohnzimmer aus"));
    }

    @Test
    void outdoorWordsMeanTheWeatherOnlyAsAFallback() {
        assertTrue(german.synonyms("draußen", false).containsAll(Set.of(List.of("außen"), List.of("outdoor"))));
        assertFalse(german.synonyms("draußen", true).contains(List.of("wetter")));
        assertTrue(german.synonyms("draußen", true).contains(List.of("außentemperatur")));
        // Must not make an outdoor light match an outdoor temperature
        assertFalse(german.synonyms("außenlicht", true).contains(List.of("außentemperatur")));
        assertTrue(german.fallbackSynonyms("draußen").contains(List.of("wetter")));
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

    @Test
    void countsLampsAsLights() {
        assertTrue(german.synonyms("licht", false).contains(List.of("lampe")));
    }

    @Test
    void ignoresFillerWordsAtTheStartOfShortCommands() {
        assertEquals(new ShortCommand(Intent.NEXT, null), german.shortCommand("Also, nächster"));
    }

    @Test
    void recognizesShortCommandsOnlyAsTheWholeUtterance() {
        assertEquals(new ShortCommand(Intent.TURN_ON, "licht"), german.shortCommand("Licht an"));
        assertEquals(new ShortCommand(Intent.NEXT, null), german.shortCommand("Nächster, bitte"));
        assertEquals(new ShortCommand(Intent.NEXT, null), german.shortCommand("Naechster"));
        assertEquals(new ShortCommand(Intent.DECREASE, "lautstärke"), german.shortCommand("Leiser"));
        assertEquals(new ShortCommand(Intent.INCREASE, "lautstärke"), german.shortCommand("Lautstärke hoch"));
        assertEquals(new ShortCommand(Intent.DECREASE, "lautstärke"), german.shortCommand("Mach leiser, bitte"));
        assertEquals(new ShortCommand(Intent.INCREASE, "licht"), german.shortCommand("Mach das Licht heller"));
        assertEquals(new ShortCommand(Intent.DECREASE, "licht"), german.shortCommand("Licht dimmen"));
        assertNull(german.shortCommand("Licht im Bad an"));
        assertNull(german.shortCommand("Licht 1 aus"));
        // Questions never change anything
        assertNull(german.shortCommand("Licht an?"));

        assertEquals(new ShortCommand(Intent.SET_VALUE, "licht", "30 %"), german.shortCommand("Licht 30 Prozent"));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "licht", "35 %"),
                german.shortCommand("Licht auf fünfunddreißig Prozent"));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "lautstärke", "50%"),
                german.shortCommand("Stell die Lautstärke auf 50%"));
    }

    @Test
    void recognizesOpeningAndClosingWhatTheUtteranceNames() {
        assertEquals(new ShortCommand(Intent.CLOSE, "rollläden"), german.openCloseCommand("Rollläden runter"));
        assertEquals(new ShortCommand(Intent.OPEN, "jalousien"), german.openCloseCommand("Mach die Jalousien auf"));
        assertEquals(new ShortCommand(Intent.OPEN, "rollläden im wohnzimmer"),
                german.openCloseCommand("Fahr die Rollläden im Wohnzimmer hoch"));
        assertEquals(new ShortCommand(Intent.CLOSE, "garagentor"), german.openCloseCommand("Schließe das Garagentor"));
        assertEquals(new ShortCommand(Intent.CLOSE, "rollos"), german.openCloseCommand("Macht die Rollos zu"));
        assertEquals(new ShortCommand(Intent.CLOSE, "rollläden"), german.openCloseCommand("Rollläden runterfahren"));
        assertEquals(new ShortCommand(Intent.OPEN, "jalousien"), german.openCloseCommand("Öffnet die Jalousien"));
        assertNull(german.openCloseCommand("Sind die Rollläden zu"));
        assertNull(german.openCloseCommand("Alle Rollläden runter"));
        assertNull(german.openCloseCommand("Rollladen 2 hoch"));
        assertNull(german.openCloseCommand("Schließ das Garagentor auf"));
        assertNull(german.openCloseCommand("Das Garagentor ist auf"));
        assertNull(german.openCloseCommand("Die Rollläden sind noch auf"));
    }

    @Test
    void readsSpelledOutNumbers() {
        assertEquals("1", german.normalizeValue("eins"));
        assertEquals("12 %", german.normalizeValue("zwölf Prozent"));
        assertEquals("21 °C", german.normalizeValue("einundzwanzig Grad Celsius"));
        assertEquals("30", german.normalizeValue("dreissig"));
        assertEquals("100 %", german.normalizeValue("einhundert Prozent"));
        assertEquals("21.5 °C", german.normalizeValue("einundzwanzig komma fünf Grad Celsius"));
        assertEquals("350", german.normalizeValue("dreihundertfünfzig"));
        assertEquals("350", german.normalizeValue("drei hundert fünfzig"));
        assertEquals("2700 Kelvin", german.normalizeValue("zweitausendsiebenhundert Kelvin"));
        // Words that do not spell one number are kept, so the value is rejected
        assertEquals("zwanzig dreißig", german.normalizeValue("zwanzig dreißig"));
        assertEquals("21 komma", german.normalizeValue("einundzwanzig komma"));
        assertTrue(german.isNumberWord("Komma"));
        assertTrue(german.isNumberWord("dreihundert"));
        assertTrue(german.isNumberWord("einhalb"));
        assertTrue(german.isNumberWord("halbes"));
        // "ein" alone is an article
        assertEquals("ein", german.normalizeValue("ein"));
        assertFalse(german.isNumberWord("ein"));
    }

    @Test
    void readsLongValues() {
        String words = "achtzehn ".repeat(10000) + "x";
        assertEquals(words, assertTimeoutPreemptively(Duration.ofSeconds(10), () -> german.normalizeValue(words)));
    }

    @Test
    void recognizesColorTemperatureLabels() {
        assertTrue(german.namesColorTemperature("Farbtemperatur"));
        assertTrue(german.namesColorTemperature("Color Temperature"));
        assertFalse(german.namesColorTemperature("Solltemperatur"));
        assertTrue(german.namesTemperature("Solltemperatur"));
    }

    @Test
    void resolvesTurnOnOff() {
        assertEquals(Intent.TURN_ON, german.resolveFallbackIntent("schalte ein", null, "Schalte das Licht ein"));
        assertEquals(Intent.TURN_OFF, german.resolveFallbackIntent("ausschalten", null, "Alle Lampen ausschalten"));
        for (String utterance : List.of("Mach das Licht an", "Schalte die Kaffeemaschine ein",
                "Aktiviere die Steckdose", "Starte die Spülmaschine")) {
            assertEquals(Intent.TURN_ON, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Licht aus", "Schalt den Fernseher aus", "Deaktiviere die Steckdose")) {
            assertEquals(Intent.TURN_OFF, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesIncreaseAndDecrease() {
        assertEquals(Intent.INCREASE,
                german.resolveFallbackIntent("heller", null, "Mach das Licht im Wohnzimmer heller"));
        assertEquals(Intent.INCREASE, german.resolveFallbackIntent("wärmer", null, "Es soll wärmer werden"));
        assertEquals(Intent.DECREASE, german.resolveFallbackIntent("dunkler", null, "Licht dunkler machen"));
        assertEquals(Intent.DECREASE, german.resolveFallbackIntent("kälter", null, "Heizung kälter"));
        for (String utterance : List.of("Mach die Musik lauter", "Dreh die Heizung hoch", "Erhöhe die Temperatur")) {
            assertEquals(Intent.INCREASE, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Mach die Musik leiser", "Dimme das Licht", "Dreh die Heizung runter",
                "Senke die Temperatur")) {
            assertEquals(Intent.DECREASE, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesLockAndUnlock() {
        for (String utterance : List.of("Schließe die Haustür ab", "Sperr die Tür zu", "Verriegele die Garagentür",
                "Kannst du die Haustür abschließen?")) {
            assertEquals(Intent.LOCK, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Schließ die Haustür auf.", "Sperr die Tür auf", "Entriegele die Garagentür",
                "Bitte die Haustür aufschließen")) {
            assertEquals(Intent.UNLOCK, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Verschließe die Haustür", "Sperr die Haustür ab",
                "Die Haustür bitte absperren")) {
            assertEquals(Intent.LOCK, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Entsperre die Haustür", "Kannst du die Haustür aufsperren?")) {
            assertEquals(Intent.UNLOCK, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesLockAndUnlockFromTheWholeUtterance() {
        assertEquals(Intent.UNLOCK, german.resolveFallbackIntent("Schließe", null, "Schließe die Haustür auf"));
        assertEquals(Intent.LOCK, german.resolveFallbackIntent("Schließe", null, "Schließe die Haustür ab"));
    }

    @Test
    void doesNotTakeOtherRequestsForLocking() {
        assertEquals(Intent.CLOSE, german.resolveFallbackIntent(null, null, "Schließe den Rollladen"));
        assertEquals(Intent.SET_VALUE,
                german.resolveFallbackIntent(null, "50 Prozent", "Schließe den Rollladen auf 50 Prozent"));
        assertEquals(Intent.CLOSE, german.resolveFallbackIntent(null, null, "Schließe das Fenster"));
    }

    @Test
    void resolvesOpenAndClose() {
        assertEquals(Intent.OPEN, german.resolveFallbackIntent("öffne", null, "Öffne die Rollläden"));
        assertEquals(Intent.CLOSE, german.resolveFallbackIntent("schließe", null, "Schließe die Rollläden"));
        for (String utterance : List.of("Mach das Fenster auf", "Garagentor öffnen")) {
            assertEquals(Intent.OPEN, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Mach die Tür zu", "Fenster schließen")) {
            assertEquals(Intent.CLOSE, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesQueryState() {
        assertEquals(Intent.QUERY_STATE,
                german.resolveFallbackIntent("wie ist", null, "Wie ist die Temperatur im Wohnzimmer?"));
        for (String utterance : List.of("Welche Lichter sind an?", "Status der Waschmaschine",
                "Weißt du, ob das Fenster offen ist", "Wie warm ist es im Schlafzimmer")) {
            assertEquals(Intent.QUERY_STATE, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void prefersSetValueWhenNumericValuePresentEvenWithAuf() {
        assertEquals(Intent.SET_VALUE, german.resolveFallbackIntent("stell auf", "21,5 Grad",
                "Stell die Heizung im Wohnzimmer auf 21,5 Grad"));
        assertEquals(Intent.SET_VALUE,
                german.resolveFallbackIntent("dimme auf", "40 Prozent", "Dimme das Licht auf 40 Prozent"));
        assertEquals(Intent.SET_VALUE, german.resolveFallbackIntent(null, "22 Grad", "Stell die Heizung auf 22 Grad"));
        assertEquals(Intent.SET_VALUE,
                german.resolveFallbackIntent("setze auf", "50 %", "Setze die Jalousie auf 50 %"));
    }

    @Test
    void resolvesRelativeChangeByAmount() {
        // A value does not imply setting it when the action is relative; the mapper applies it as the amount
        assertEquals(Intent.INCREASE,
                german.resolveFallbackIntent("wärmer", "2 Grad", "Mach die Heizung 2 Grad wärmer"));
        assertEquals(Intent.INCREASE,
                german.resolveFallbackIntent("heller", "10 Prozent", "Mach das Licht 10 Prozent heller"));
        assertEquals(Intent.DECREASE, german.resolveFallbackIntent("leiser", "5", "Mach die Musik um 5 leiser"));
    }

    @Test
    void distinguishesTargetsFromAmounts() {
        assertEquals(Intent.SET_VALUE, german.resolveFallbackIntent("Erhöhe", "50", "Erhöhe die Lautstärke auf 50"));
        // The number does not follow the preposition
        assertEquals(Intent.INCREASE,
                german.resolveFallbackIntent("Erhöhe", "2 Grad", "Erhöhe die Temperatur auf dem Dachboden um 2 Grad"));
        // The action phrase may be only the set verb
        assertEquals(Intent.INCREASE, german.resolveFallbackIntent("Mach", "10 Prozent",
                "Mach das Licht auf der Terrasse um 10 Prozent heller"));
        assertEquals(Intent.SET_VALUE, german.resolveFallbackIntent("Mach", "10 Prozent",
                "Mach das Licht auf der Terrasse heller auf 10 Prozent"));
    }

    @Test
    void detectsAllScopeQuantifiers() {
        assertTrue(german.isAllQuantifier("alle"));
        assertTrue(german.isAllQuantifier("sämtliche"));
        assertTrue(german.isAllQuantifier("beide"));
        assertTrue(german.isAllQuantifier("überall"));
        assertTrue(german.isAllQuantifier("Allen"));
        assertFalse(german.isAllQuantifier(null));
        assertFalse(german.isAllQuantifier("die"));
    }

    @Test
    void ignoresEnglishKeywords() {
        assertNull(german.resolveFallbackIntent("turn on", null, "Turn on the kitchen light"));
        assertFalse(german.isAllQuantifier("all"));
    }

    @Test
    void resolvesStop() {
        assertEquals(Intent.STOP, german.resolveFallbackIntent("anhalten", null, "Rollladen im Wohnzimmer anhalten"));
        for (String utterance : List.of("Stopp den Rollladen", "Stoppe die Jalousie")) {
            assertEquals(Intent.STOP, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesToggle() {
        assertEquals(Intent.TOGGLE, german.resolveFallbackIntent("umschalten", null, "Flurlicht umschalten"));
        assertEquals(Intent.TOGGLE, german.resolveFallbackIntent("umschalten", null, "Bitte die Steckdose umschalten"));
    }

    @Test
    void resolvesPlayAndPause() {
        assertEquals(Intent.PLAY, german.resolveFallbackIntent("abspielen", null, "Musik in der Küche abspielen"));
        assertEquals(Intent.PAUSE, german.resolveFallbackIntent("pausieren", null, "Lautsprecher pausieren"));
        assertEquals(Intent.PLAY, german.resolveFallbackIntent("spiel", null, "Spiel Musik in der Küche"));
        // "Hör auf zu spielen" means stop playing
        assertNotEquals(Intent.PLAY, german.resolveFallbackIntent(null, null, "Hör auf zu spielen"));
        for (String utterance : List.of("Musik fortsetzen", "Spiele Musik im Wohnzimmer", "Weiterspielen")) {
            assertEquals(Intent.PLAY, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Pausiere die Musik", "Pause")) {
            assertEquals(Intent.PAUSE, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesNextAndPrevious() {
        assertEquals(Intent.NEXT, german.resolveFallbackIntent(null, null, "Nächster Titel"));
        assertEquals(Intent.PREVIOUS, german.resolveFallbackIntent(null, null, "Vorheriger Titel"));
        for (String utterance : List.of("Nächstes Lied", "Überspringe das Lied")) {
            assertEquals(Intent.NEXT, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Vorheriges Lied", "Ein Lied zurück")) {
            assertEquals(Intent.PREVIOUS, german.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void prefersTheActionPhraseOverKeywordsElsewhereInTheUtterance() {
        // Each utterance contains the keywords of both intents, so only the action phrase can decide
        assertEquals(Intent.NEXT, german.resolveFallbackIntent("weiter", null, "Weiter, nicht zurück"));
        assertEquals(Intent.PREVIOUS, german.resolveFallbackIntent("zurück", null, "Zurück, nicht weiter"));
    }

    @Test
    void resolvesSetValueBeforePrepositionKeywords() {
        assertEquals(Intent.SET_VALUE,
                german.resolveFallbackIntent(null, "blau", "Stell die Stehlampe im Wohnzimmer auf blau"));
    }

    @Test
    void resolvesAufWithoutValueAsOpen() {
        assertEquals(Intent.OPEN, german.resolveFallbackIntent(null, null, "Schalte den Rollladen auf"));
    }

    @Test
    void findsKeywordsWithUmlautsInsideASentence() {
        assertEquals(Intent.OPEN, german.resolveFallbackIntent(null, null, "Kannst du das Rollo öffnen"));
        assertEquals(Intent.CLOSE, german.resolveFallbackIntent(null, null, "Schließ das Rollo"));
        assertEquals(Intent.NEXT, german.resolveFallbackIntent(null, null, "Bitte das Lied überspringen"));
        assertEquals(Intent.OPEN, german.resolveFallbackIntent(null, null, "Bitte öffne das Fenster an der Straße"));
        // Transliterated umlauts
        assertEquals(Intent.OPEN, german.resolveFallbackIntent(null, null, "Oeffne das Fenster"));
        assertEquals(Intent.CLOSE, german.resolveFallbackIntent(null, null, "Schliess das Rollo"));
        assertEquals(Intent.NEXT, german.resolveFallbackIntent(null, null, "Naechster Titel"));
    }

    @Test
    void doesNotTakePlacePrepositionsForActions() {
        assertEquals(Intent.CLOSE, german.resolveFallbackIntent(null, null, "Schließe die Jalousie auf der Terrasse"));
        assertEquals(Intent.DECREASE, german.resolveFallbackIntent(null, null, "Dimme die Lampe an der Wand"));
        assertEquals(Intent.TURN_ON, german.resolveFallbackIntent(null, null, "Mach die Lampe an der Wand an"));
        assertEquals(Intent.TURN_OFF, german.resolveFallbackIntent(null, null, "Mach das Licht auf dem Balkon aus"));
        assertNull(german.resolveFallbackIntent(null, null, "Die Lampe an der Wand"));
        assertEquals(Intent.TURN_OFF, german.resolveFallbackIntent(null, null, "Schalte das Licht an der Decke aus"));
        assertEquals(Intent.OPEN, german.resolveFallbackIntent(null, null, "Öffne das Fenster im Bad"));
    }
}
