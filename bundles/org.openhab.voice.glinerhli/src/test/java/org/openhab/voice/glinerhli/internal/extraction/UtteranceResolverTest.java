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
package org.openhab.voice.glinerhli.internal.extraction;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.GlinerOnnxModel.ClassificationScore;

/**
 * Unit tests for {@link UtteranceResolver}: deterministic keyword and stem fallback intent resolution (used in
 * {@code GLINER_NER_ONLY} mode and when classifier confidence is below threshold), value recovery, and the correction
 * of classified intents.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class UtteranceResolverTest {

    @Test
    void resolvesTurnOnOff() {
        assertEquals(Intent.TURN_ON,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "schalte ein", null, "Schalte das Licht ein"));
        assertEquals(Intent.TURN_ON,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "turn on", null, "Turn on the kitchen light"));
        assertEquals(Intent.TURN_OFF,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "ausschalten", null, "Alle Lampen ausschalten"));
        assertEquals(Intent.TURN_OFF,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "off", null, "Switch off the TV"));
    }

    @Test
    void resolvesIncreaseAndDecreaseInEnglishAndGerman() {
        assertEquals(Intent.INCREASE, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "heller", null,
                "Mach das Licht im Wohnzimmer heller"));
        assertEquals(Intent.INCREASE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "wärmer", null, "Es soll wärmer werden"));
        assertEquals(Intent.INCREASE,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "brighter", null, "Make it brighter"));
        assertEquals(Intent.DECREASE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "dunkler", null, "Licht dunkler machen"));
        assertEquals(Intent.DECREASE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "kälter", null, "Heizung kälter"));
        assertEquals(Intent.DECREASE,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "dim", null, "Dim the bedroom lamp"));
    }

    @Test
    void resolvesLockAndUnlock() {
        for (String utterance : List.of("Lock the front door", "Please lock all doors", "Lock front door",
                "Okay, can you lock garage back door please?")) {
            assertEquals(Intent.LOCK, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, null, null, utterance),
                    utterance);
        }
        for (String utterance : List.of("Unlock the garage back door.", "Can you unlock the door?")) {
            assertEquals(Intent.UNLOCK, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, null, null, utterance),
                    utterance);
        }
        for (String utterance : List.of("Schließe die Haustür ab", "Sperr die Tür zu", "Verriegele die Garagentür",
                "Kannst du die Haustür abschließen?")) {
            assertEquals(Intent.LOCK, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, utterance),
                    utterance);
        }
        for (String utterance : List.of("Schließ die Haustür auf.", "Sperr die Tür auf", "Entriegele die Garagentür",
                "Bitte die Haustür aufschließen")) {
            assertEquals(Intent.UNLOCK, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, utterance),
                    utterance);
        }
    }

    @Test
    void resolvesLockAndUnlockFromTheWholeUtterance() {
        assertEquals(Intent.UNLOCK,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "Unlock", "2", "Unlock door 2"));
        assertEquals(Intent.LOCK, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "Lock", null,
                "Lock the door of the play room"));
        assertEquals(Intent.UNLOCK,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "Schließe", null, "Schließe die Haustür auf"));
        assertEquals(Intent.LOCK,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "Schließe", null, "Schließe die Haustür ab"));
    }

    @Test
    void doesNotTakeOtherRequestsForLocking() {
        assertEquals(Intent.TURN_ON,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, null, null, "Turn on the front door lock"));
        assertEquals(Intent.TURN_OFF,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, null, null, "Lock garage off"));
        for (String utterance : List.of("Front door lock", "Front door lock please", "Don't lock front door")) {
            assertNull(UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, null, null, utterance), utterance);
        }
        assertEquals(Intent.CLOSE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Schließe den Rollladen"));
        assertEquals(Intent.SET_VALUE, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, "50 Prozent",
                "Schließe den Rollladen auf 50 Prozent"));
        assertTrue(UtteranceResolver.contradictsKeyword(Intent.OPEN, Intent.UNLOCK));
        assertTrue(UtteranceResolver.contradictsKeyword(Intent.SET_VALUE, Intent.LOCK));
        assertTrue(UtteranceResolver.contradictsKeyword(Intent.LOCK, Intent.CLOSE));
        assertFalse(UtteranceResolver.contradictsKeyword(Intent.LOCK, Intent.LOCK));
    }

    @Test
    void locksOnlyWithAKeyword() {
        UtteranceResolver resolver = new UtteranceResolver(true);
        ClassificationScore unlock = new ClassificationScore(Intent.UNLOCK, 0.9f);

        assertEquals(Intent.UNLOCK,
                resolver.resolve(Locale.ENGLISH, "Unlock the front door", List.of(), Map.of(), unlock, 0.45f).intent());
        assertNull(resolver.resolve(Locale.ENGLISH, "Front door lock", List.of(), Map.of(), unlock, 0.45f).intent());
        assertEquals(Intent.QUERY_STATE,
                resolver.resolve(Locale.ENGLISH, "Did you unlock the front door?", List.of(), Map.of(), unlock, 0.45f)
                        .intent());
    }

    @Test
    void resolvesOpenAndClose() {
        assertEquals(Intent.OPEN,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "öffne", null, "Öffne die Rollläden"));
        assertEquals(Intent.OPEN,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "open", null, "Open the garage door"));
        assertEquals(Intent.CLOSE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "schließe", null, "Schließe die Rollläden"));
        assertEquals(Intent.CLOSE,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "close", null, "Close the blinds"));
    }

    @Test
    void resolvesQueryState() {
        assertEquals(Intent.QUERY_STATE, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "wie ist", null,
                "Wie ist die Temperatur im Wohnzimmer?"));
        assertEquals(Intent.QUERY_STATE, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "check", null,
                "Check living room temperature"));
    }

    @Test
    void prefersSetValueWhenNumericValuePresentEvenWithGermanAuf() {
        assertEquals(Intent.SET_VALUE, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "stell auf", "21,5 Grad",
                "Stell die Heizung im Wohnzimmer auf 21,5 Grad"));
        assertEquals(Intent.SET_VALUE, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "dimme auf", "40 Prozent",
                "Dimme das Licht auf 40 Prozent"));
        assertEquals(Intent.SET_VALUE, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "dim to", "40%",
                "Dim the bedroom light to 40%"));
    }

    @Test
    void resolvesRelativeChangeByAmountAsIncrease() {
        // A value does not imply setting it when the action is relative; the mapper applies it as the amount
        assertEquals(Intent.INCREASE, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "wärmer", "2 Grad",
                "Mach die Heizung 2 Grad wärmer"));
    }

    @Test
    void detectsEnglishAndGermanAllScopeQuantifiers() {
        assertTrue(UtteranceResolver.isAllQuantifier(Locale.ENGLISH, "all"));
        assertTrue(UtteranceResolver.isAllQuantifier(Locale.ENGLISH, "every"));
        assertTrue(UtteranceResolver.isAllQuantifier(Locale.GERMAN, "alle"));
        assertTrue(UtteranceResolver.isAllQuantifier(Locale.GERMAN, "sämtliche"));
        assertFalse(UtteranceResolver.isAllQuantifier(Locale.ENGLISH, null));
        assertFalse(UtteranceResolver.isAllQuantifier(Locale.ENGLISH, "the"));
    }

    @Test
    void respectsLocaleBoundariesForFallbackAndQuantifiers() {
        assertNull(
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "schalte ein", null, "Schalte das Licht ein"));
        assertNull(
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "turn on", null, "Turn on the kitchen light"));
        assertFalse(UtteranceResolver.isAllQuantifier(Locale.ENGLISH, "alle"));
        assertFalse(UtteranceResolver.isAllQuantifier(Locale.GERMAN, "all"));
    }

    @Test
    void resolvesStop() {
        assertEquals(Intent.STOP,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "stop", null, "Stop the living room blinds"));
        assertEquals(Intent.STOP, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "anhalten", null,
                "Rollladen im Wohnzimmer anhalten"));
    }

    @Test
    void resolvesToggle() {
        assertEquals(Intent.TOGGLE,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "toggle", null, "Toggle the hallway light"));
        assertEquals(Intent.TOGGLE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "umschalten", null, "Flurlicht umschalten"));
    }

    @Test
    void resolvesPlayAndPause() {
        assertEquals(Intent.PLAY,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "play", null, "Play music in the kitchen"));
        assertEquals(Intent.PLAY, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "abspielen", null,
                "Musik in der Küche abspielen"));
        assertEquals(Intent.PAUSE, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "pause", null,
                "Pause the living room speaker"));
        assertEquals(Intent.PAUSE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "pausieren", null, "Lautsprecher pausieren"));
        assertEquals(Intent.PLAY,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "unpause", null, "Unpause the music"));
        assertEquals(Intent.PLAY, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "continue", null,
                "Continue the music in the kitchen"));
        assertEquals(Intent.PLAY,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "spiel", null, "Spiel Musik in der Küche"));
        assertNotEquals(Intent.PLAY, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "set", "continuous",
                "Set the dehumidifier to continuous"));
        // "Hör auf zu spielen" means stop playing
        assertNotEquals(Intent.PLAY,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Hör auf zu spielen"));
    }

    @Test
    void resolvesNextAndPrevious() {
        assertEquals(Intent.NEXT, UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "next", null, "Next track"));
        assertEquals(Intent.PREVIOUS,
                UtteranceResolver.resolveFallbackIntent(Locale.ENGLISH, "previous", null, "Previous song"));
        assertEquals(Intent.NEXT, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Nächster Titel"));
        assertEquals(Intent.PREVIOUS,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Vorheriger Titel"));
    }

    @Test
    void prefersTheActionPhraseOverKeywordsElsewhereInTheUtterance() {
        // Each utterance contains the keywords of both intents, so only the action phrase can decide
        assertEquals(Intent.NEXT,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "weiter", null, "Weiter, nicht zurück"));
        assertEquals(Intent.PREVIOUS,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, "zurück", null, "Zurück, nicht weiter"));
    }

    @Test
    void explicitKeywordsOverrideContradictingClassifications() {
        assertTrue(UtteranceResolver.contradictsKeyword(Intent.TURN_ON, Intent.TURN_OFF));
        assertTrue(UtteranceResolver.contradictsKeyword(Intent.TOGGLE, Intent.TURN_OFF));
        assertTrue(UtteranceResolver.contradictsKeyword(Intent.CLOSE, Intent.TURN_ON));
        assertTrue(UtteranceResolver.contradictsKeyword(Intent.PLAY, Intent.PAUSE));
        assertTrue(UtteranceResolver.contradictsKeyword(Intent.INCREASE, Intent.TURN_OFF));
        // Keywords that may also be prepositions ("auf" in "stell die Lampe auf rot") must not override other intents
        assertFalse(UtteranceResolver.contradictsKeyword(Intent.SET_VALUE, Intent.OPEN));
        assertFalse(UtteranceResolver.contradictsKeyword(Intent.SET_VALUE, Intent.TURN_ON));
        assertFalse(UtteranceResolver.contradictsKeyword(Intent.QUERY_STATE, Intent.TURN_ON));
        assertFalse(UtteranceResolver.contradictsKeyword(Intent.NEXT, Intent.OPEN));
    }

    @Test
    void resolvesSetValueBeforePrepositionKeywords() {
        assertEquals(Intent.SET_VALUE, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, "blau",
                "Stell die Stehlampe im Wohnzimmer auf blau"));
    }

    @Test
    void resolvesGermanAufWithoutValueAsOpen() {
        assertEquals(Intent.OPEN,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Schalte den Rollladen auf"));
    }

    @Test
    void fallsBackToKeywordIntentInNerOnlyMode() {
        ParsedUtterance parsed = resolve("Turn on the kitchen light",
                Map.of(EntityType.ACTION_PHRASE, "Turn on", EntityType.DEVICE_OR_PROPERTY, "kitchen light"), null,
                false);
        assertEquals(Intent.TURN_ON, parsed.intent());
        assertEquals(0.8f, parsed.intentScore());
        assertEquals("kitchen light", parsed.device());
    }

    @Test
    void fallsBackToKeywordIntentBelowConfidenceThreshold() {
        ParsedUtterance parsed = resolve("Turn on the kitchen light",
                Map.of(EntityType.ACTION_PHRASE, "Turn on", EntityType.DEVICE_OR_PROPERTY, "kitchen light"),
                new ClassificationScore(Intent.TURN_OFF, 0.3f), true);
        assertEquals(Intent.TURN_ON, parsed.intent());
        assertEquals(0.8f, parsed.intentScore());
    }

    @Test
    void keepsConfidentClassification() {
        ParsedUtterance parsed = resolve("Turn on the kitchen light",
                Map.of(EntityType.ACTION_PHRASE, "Turn on", EntityType.DEVICE_OR_PROPERTY, "kitchen light"),
                new ClassificationScore(Intent.TURN_ON, 0.95f), true);
        assertEquals(Intent.TURN_ON, parsed.intent());
        assertEquals(0.95f, parsed.intentScore());
    }

    @Test
    void overridesConfidentClassificationContradictingKeyword() {
        ParsedUtterance parsed = resolve("Switch off the kitchen light",
                Map.of(EntityType.ACTION_PHRASE, "Switch off", EntityType.DEVICE_OR_PROPERTY, "kitchen light"),
                new ClassificationScore(Intent.TURN_ON, 0.95f), true);
        assertEquals(Intent.TURN_OFF, parsed.intent());
        assertEquals(0.95f, parsed.intentScore());
    }

    @Test
    void ignoresStateQueryClassificationOfStatements() {
        ParsedUtterance parsed = resolve("Switch off the kitchen light",
                Map.of(EntityType.ACTION_PHRASE, "Switch off", EntityType.DEVICE_OR_PROPERTY, "kitchen light"),
                new ClassificationScore(Intent.QUERY_STATE, 0.95f), true);
        assertEquals(Intent.TURN_OFF, parsed.intent());
        assertEquals(0.8f, parsed.intentScore());
    }

    @Test
    void resolvesQuestionsAsStateQueries() {
        ParsedUtterance parsed = resolve("What is the temperature in the kitchen?",
                Map.of(EntityType.DEVICE_OR_PROPERTY, "temperature", EntityType.LOCATION, "kitchen"),
                new ClassificationScore(Intent.TURN_ON, 0.95f), true);
        assertEquals(Intent.QUERY_STATE, parsed.intent());
        assertEquals("kitchen", parsed.location());
    }

    @Test
    void keepsCommandsThatOnlyContainAQueryWord() {
        ParsedUtterance english = resolve("Turn on the status light",
                Map.of(EntityType.ACTION_PHRASE, "Turn on", EntityType.DEVICE_OR_PROPERTY, "status light"),
                new ClassificationScore(Intent.TURN_ON, 0.95f), true);
        assertEquals(Intent.TURN_ON, english.intent());
        assertEquals(Intent.TURN_ON, resolve("Turn on the status light", Map.of(), null, false).intent());

        String german = "Mach das Licht so hell wie möglich";
        assertEquals(Intent.INCREASE,
                new UtteranceResolver(true).resolve(Locale.GERMAN, german, GlinerPromptBuilder.splitWords(german),
                        Map.of(EntityType.DEVICE_OR_PROPERTY, "Licht"), new ClassificationScore(Intent.INCREASE, 0.95f),
                        0.5f).intent());
    }

    @Test
    void findsGermanKeywordsWithUmlautsInsideASentence() {
        assertEquals(Intent.OPEN,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Kannst du das Rollo öffnen"));
        assertEquals(Intent.CLOSE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Schließ das Rollo"));
        assertEquals(Intent.NEXT,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Bitte das Lied überspringen"));
        assertEquals(Intent.OPEN, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null,
                "Bitte öffne das Fenster an der Straße"));
    }

    @Test
    void doesNotTakeGermanPlacePrepositionsForActions() {
        String text = "Schließe die Jalousie auf der Terrasse";
        assertEquals(Intent.CLOSE, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, text));
        // Without an action slot, the keywords of the whole utterance are compared with the classification
        ParsedUtterance parsed = new UtteranceResolver(true).resolve(Locale.GERMAN, text,
                GlinerPromptBuilder.splitWords(text),
                Map.of(EntityType.DEVICE_OR_PROPERTY, "Jalousie", EntityType.LOCATION, "Terrasse"),
                new ClassificationScore(Intent.CLOSE, 0.9f), 0.5f);
        assertEquals(Intent.CLOSE, parsed.intent());

        assertEquals(Intent.DECREASE,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Dimme die Lampe an der Wand"));
        assertEquals(Intent.TURN_ON,
                UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Mach die Lampe an der Wand an"));
        assertEquals(Intent.TURN_OFF, UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null,
                "Mach das Licht auf dem Balkon aus"));
        assertNull(UtteranceResolver.resolveFallbackIntent(Locale.GERMAN, null, null, "Die Lampe an der Wand"));
    }

    @Test
    void ignoresActionsOfNegatedRestrictedAndDeferredRequests() {
        assertNull(resolve("Don't turn off the kitchen light",
                Map.of(EntityType.ACTION_PHRASE, "turn off", EntityType.DEVICE_OR_PROPERTY, "kitchen light"),
                new ClassificationScore(Intent.TURN_OFF, 0.95f), true).intent());
        assertNull(resolve("Turn off all lights except the kitchen", Map.of(),
                new ClassificationScore(Intent.TURN_OFF, 0.95f), true).intent());
        assertNull(resolve("Turn off the kitchen light in ten minutes", Map.of(), null, false).intent());
        assertNull(
                resolveGerman("Mach das Garagentor nicht auf", new ClassificationScore(Intent.OPEN, 0.95f)).intent());
    }

    @Test
    void setsDurationsButDeclinesTimeLimits() {
        ClassificationScore setValue = new ClassificationScore(Intent.SET_VALUE, 0.95f);
        Map<EntityType, String> minutes = Map.of(EntityType.COMMAND_VALUE, "30 minutes");
        for (String text : List.of("Set the timer for 30 minutes", "Set the timer in here to 30 minutes",
                "Set timer in kitchen to 30 minutes")) {
            assertEquals(Intent.SET_VALUE, resolve(text, minutes, setValue, true).intent(), text);
            assertEquals(Intent.SET_VALUE, resolve(text, minutes, null, false).intent(), text);
        }
        assertEquals("5 minutes", resolve("Set the timer to 5 minutes", Map.of(), setValue, true).value());

        assertNull(resolve("Don't set the timer for 30 minutes", minutes, setValue, true).intent());
        assertNull(resolve("Set the timer for 30 minutes tomorrow", minutes, setValue, true).intent());
        assertNull(resolve("Turn on the heater for 30 minutes", minutes, null, false).intent());
        assertNull(resolve("Turn on the heater for 30 minutes", minutes, new ClassificationScore(Intent.TURN_ON, 0.95f),
                true).intent());
        assertNull(
                resolve("Set the light blue for 30 minutes", Map.of(EntityType.COMMAND_VALUE, "blue"), setValue, true)
                        .intent());
        assertNull(resolve("Set the volume to 5 in 5 minutes", Map.of(EntityType.COMMAND_VALUE, "5"), setValue, true)
                .intent());
        assertNull(resolve("Set the input to TV in ten minutes", Map.of(), setValue, true).intent());
    }

    @Test
    void ignoresActionsOfStatementsButAnswersIndirectQuestions() {
        assertNull(resolve("The garage door is open", Map.of(), null, false).intent());
        assertNull(resolve("The garage door is open", Map.of(), new ClassificationScore(Intent.OPEN, 0.95f), true)
                .intent());
        assertNull(resolveGerman("Das Garagentor ist offen", new ClassificationScore(Intent.OPEN, 0.95f)).intent());

        assertEquals(Intent.QUERY_STATE,
                resolve("I wonder if the garage door is open", Map.of(), null, false).intent());
        assertEquals(Intent.QUERY_STATE, resolve("Could you tell me whether the kitchen light is on", Map.of(),
                new ClassificationScore(Intent.TURN_ON, 0.95f), true).intent());
        assertEquals(Intent.QUERY_STATE, resolveGerman("Kannst du mir sagen, ob das Licht in der Küche an ist",
                new ClassificationScore(Intent.TURN_ON, 0.95f)).intent());
        // Questions keep their intent
        assertEquals(Intent.QUERY_STATE, resolve("Is the garage door not closed?", Map.of(),
                new ClassificationScore(Intent.QUERY_STATE, 0.95f), true).intent());
    }

    @Test
    void turnsIncreaseToAbsoluteTargetIntoSetValue() {
        ParsedUtterance parsed = resolve(
                "Increase the kitchen light to 40%", Map.of(EntityType.ACTION_PHRASE, "Increase",
                        EntityType.DEVICE_OR_PROPERTY, "kitchen light", EntityType.COMMAND_VALUE, "40%"),
                new ClassificationScore(Intent.INCREASE, 0.95f), true);
        assertEquals(Intent.SET_VALUE, parsed.intent());
        assertEquals("40%", parsed.value());
    }

    @Test
    void recoversMissedNumericValue() {
        ParsedUtterance parsed = resolve("Set the kitchen light to 40%",
                Map.of(EntityType.ACTION_PHRASE, "Set", EntityType.DEVICE_OR_PROPERTY, "kitchen light"), null, false);
        assertEquals(Intent.SET_VALUE, parsed.intent());
        assertEquals("40%", parsed.value());
        assertEquals("kitchen light", parsed.device());
    }

    @Test
    void doesNotTakeANumberOfTheDeviceNameForTheValue() {
        ParsedUtterance english = resolve("Dim light 2 next to the sofa",
                Map.of(EntityType.DEVICE_OR_PROPERTY, "light 2"), new ClassificationScore(Intent.DECREASE, 0.95f),
                true);
        assertEquals(Intent.DECREASE, english.intent());
        assertNull(english.value());

        String text = "Mach Licht 2 auf der Terrasse heller";
        ParsedUtterance german = new UtteranceResolver(true).resolve(Locale.GERMAN, text,
                GlinerPromptBuilder.splitWords(text), Map.of(EntityType.DEVICE_OR_PROPERTY, "Licht 2"),
                new ClassificationScore(Intent.INCREASE, 0.95f), 0.5f);
        assertEquals(Intent.INCREASE, german.intent());
        assertNull(german.value());
        assertEquals("Licht 2", german.device());

        ParsedUtterance withValue = resolve("Dim light 2 to 30 percent",
                Map.of(EntityType.DEVICE_OR_PROPERTY, "light 2"), new ClassificationScore(Intent.DECREASE, 0.95f),
                true);
        assertEquals(Intent.SET_VALUE, withValue.intent());
        assertEquals("30 percent", withValue.value());

        ParsedUtterance spelled = resolve("Dim light 2 to thirty percent",
                Map.of(EntityType.DEVICE_OR_PROPERTY, "light 2"), new ClassificationScore(Intent.DECREASE, 0.95f),
                true);
        assertEquals(Intent.SET_VALUE, spelled.intent());
        assertEquals("thirty percent", spelled.value());

        text = "Stell das Licht auf der Terrasse auf 50 Prozent";
        assertEquals("50 Prozent", new UtteranceResolver(false)
                .resolve(Locale.GERMAN, text, GlinerPromptBuilder.splitWords(text), Map.of(), null, 0.5f).value());
    }

    @Test
    void recoversMissedColorAndOptionValues() {
        ParsedUtterance color = resolve("Set the kitchen light to blue",
                Map.of(EntityType.DEVICE_OR_PROPERTY, "kitchen light"), null, false);
        assertEquals(Intent.SET_VALUE, color.intent());
        assertEquals("blue", color.value());

        ParsedUtterance option = resolve("Set the input to TV",
                Map.of(EntityType.ACTION_PHRASE, "Set", EntityType.DEVICE_OR_PROPERTY, "input"), null, false);
        assertEquals(Intent.SET_VALUE, option.intent());
        assertEquals("TV", option.value());
    }

    @Test
    void detectsAllScope() {
        ParsedUtterance quantifierValue = resolve("Turn off all lights", Map.of(EntityType.ACTION_PHRASE, "Turn off",
                EntityType.DEVICE_OR_PROPERTY, "lights", EntityType.COMMAND_VALUE, "all"), null, false);
        assertTrue(quantifierValue.isAllScope());
        assertNull(quantifierValue.value());

        ParsedUtterance unextracted = resolve("Turn off all lights",
                Map.of(EntityType.ACTION_PHRASE, "Turn off", EntityType.DEVICE_OR_PROPERTY, "lights"), null, false);
        assertTrue(unextracted.isAllScope());

        ParsedUtterance single = resolve("Turn off the kitchen light",
                Map.of(EntityType.ACTION_PHRASE, "Turn off", EntityType.DEVICE_OR_PROPERTY, "kitchen light"), null,
                false);
        assertFalse(single.isAllScope());
    }

    private static ParsedUtterance resolveGerman(String text, ClassificationScore classified) {
        return new UtteranceResolver(true).resolve(Locale.GERMAN, text, GlinerPromptBuilder.splitWords(text), Map.of(),
                classified, 0.5f);
    }

    private static ParsedUtterance resolve(String text, Map<EntityType, String> slots,
            @Nullable ClassificationScore classified, boolean dualHeadMode) {
        return new UtteranceResolver(dualHeadMode).resolve(Locale.ENGLISH, text, GlinerPromptBuilder.splitWords(text),
                slots, classified, 0.5f);
    }
}
