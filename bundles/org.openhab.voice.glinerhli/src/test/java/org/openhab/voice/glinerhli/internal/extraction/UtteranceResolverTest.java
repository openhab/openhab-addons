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
    void lockKeywordsContradictOtherClassifications() {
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
    void doesNotTakeGermanPlacePrepositionsForActions() {
        String text = "Schließe die Jalousie auf der Terrasse";
        // Without an action slot, the keywords of the whole utterance are compared with the classification
        ParsedUtterance parsed = new UtteranceResolver(true).resolve(Locale.GERMAN, text,
                GlinerPromptBuilder.splitWords(text),
                Map.of(EntityType.DEVICE_OR_PROPERTY, "Jalousie", EntityType.LOCATION, "Terrasse"),
                new ClassificationScore(Intent.CLOSE, 0.9f), 0.5f);
        assertEquals(Intent.CLOSE, parsed.intent());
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
    void keepsRelativeChangesWithAnUnrelatedTargetPreposition() {
        ClassificationScore increase = new ClassificationScore(Intent.INCREASE, 0.9f);
        for (var request : Map.of("I want to increase the volume by 10", "10",
                "I'd like to increase the temperature by 2 degrees", "2 degrees").entrySet()) {
            Map<EntityType, String> slots = Map.of(EntityType.COMMAND_VALUE, request.getValue());
            Map<EntityType, String> slotsWithAction = Map.of(EntityType.COMMAND_VALUE, request.getValue(),
                    EntityType.ACTION_PHRASE, "increase");
            for (ParsedUtterance parsed : List.of(resolve(request.getKey(), slots, increase, true),
                    resolve(request.getKey(), slots, null, false),
                    resolve(request.getKey(), slotsWithAction, null, false))) {
                assertEquals(Intent.INCREASE, parsed.intent(), request.getKey());
                assertEquals(request.getValue(), parsed.value());
            }
        }
        for (String text : List.of("Erhöhe die Temperatur auf dem Dachboden um 2 Grad",
                "Mach die Heizung auf dem Dachboden 2 Grad wärmer")) {
            for (boolean dualHeadMode : List.of(true, false)) {
                ParsedUtterance parsed = new UtteranceResolver(dualHeadMode).resolve(Locale.GERMAN, text,
                        GlinerPromptBuilder.splitWords(text), Map.of(EntityType.COMMAND_VALUE, "2 Grad"),
                        dualHeadMode ? increase : null, 0.5f);
                assertEquals(Intent.INCREASE, parsed.intent(), text);
                assertEquals("2 Grad", parsed.value());
            }
        }
    }

    @Test
    void setsTheTargetOfARelativeVerb() {
        ClassificationScore increase = new ClassificationScore(Intent.INCREASE, 0.9f);
        Map<EntityType, String> fifty = Map.of(EntityType.COMMAND_VALUE, "50");
        for (String text : List.of("Increase the volume to 50", "I want to increase the volume to 50")) {
            assertEquals(Intent.SET_VALUE, resolve(text, fifty, increase, true).intent(), text);
            assertEquals(Intent.SET_VALUE, resolve(text, fifty, null, false).intent(), text);
        }
        for (String text : List.of("Erhöhe die Lautstärke auf 50", "Erhöhe die Lautstärke auf der Terrasse auf 50")) {
            for (boolean dualHeadMode : List.of(true, false)) {
                assertEquals(Intent.SET_VALUE,
                        new UtteranceResolver(dualHeadMode).resolve(Locale.GERMAN, text,
                                GlinerPromptBuilder.splitWords(text), fifty, dualHeadMode ? increase : null, 0.5f)
                                .intent(),
                        text);
            }
        }
    }

    @Test
    void doesNotTakeEnglishPlacePrepositionsForActions() {
        for (var request : Map.of("Reduce the volume on the TV", Intent.DECREASE, "Turn the volume up on the TV",
                Intent.INCREASE, "Turn the brightness down on the desk lamp", Intent.DECREASE,
                "Mute the speaker on the patio", Intent.TURN_OFF, "Kill the lights on the porch", Intent.TURN_OFF,
                "Reduce the volume on TV", Intent.DECREASE).entrySet()) {
            String text = request.getKey();
            ClassificationScore classified = new ClassificationScore(request.getValue(), 0.9f);
            assertEquals(request.getValue(), resolve(text, Map.of(), classified, true).intent(), text);
            // A failed interpretation is better than the opposite action
            assertNull(resolve(text, Map.of(), null, false).intent(), text);
        }
        for (String text : List.of("Put on the light", "Switch the light on", "Turn the light on in the kitchen")) {
            for (Map<EntityType, String> slots : List.of(Map.<EntityType, String> of(),
                    Map.of(EntityType.ACTION_PHRASE, text.split(" ")[0]))) {
                assertEquals(Intent.TURN_ON,
                        resolve(text, slots, new ClassificationScore(Intent.TURN_OFF, 0.9f), true).intent(), text);
                assertEquals(Intent.TURN_ON, resolve(text, slots, null, false).intent(), text);
            }
        }
    }

    @Test
    void declinesClockTimesButSetsDecimalValues() {
        ClassificationScore turnOff = new ClassificationScore(Intent.TURN_OFF, 0.95f);
        String text = "Turn off the bedside light at 22:00";
        for (Map<EntityType, String> slots : List.of(Map.<EntityType, String> of(),
                Map.of(EntityType.COMMAND_VALUE, "22:00"))) {
            assertNull(resolve(text, slots, turnOff, true).intent());
            assertNull(resolve(text, slots, null, false).intent());
        }
        assertEquals(Intent.SET_VALUE,
                resolve("Set the thermostat at 21.50 degrees", Map.of(EntityType.COMMAND_VALUE, "21.50 degrees"),
                        new ClassificationScore(Intent.SET_VALUE, 0.95f), true).intent());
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
