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
        assertTrue(english.isActionWord("status"));
        assertFalse(english.isActionWord("light"));
        assertFalse(english.isActionWord("playback"));
    }

    @Test
    void recognizesRequestsForInformation() {
        assertTrue(english.asksForState("What is the electricity tariff"));
        assertTrue(english.asksForState("Is the kitchen window closed"));
        assertTrue(english.asksForState("Did you unlock the front door?"));
        assertFalse(english.asksForState("Can you turn on the light?"));
        assertTrue(english.asksForState("Status of the washing machine"));
        assertTrue(english.asksForState("Give me the status of the garage door"));
        assertTrue(english.asksForState("Garage door status"));
        assertFalse(english.asksForState("Turn on the status light"));
    }

    @Test
    void recognizesIndirectQuestions() {
        assertTrue(english.asksForState("Could you tell me whether the kitchen light is on"));
        assertTrue(english.asksForState("I wonder if the garage door is open"));
        assertTrue(english.asksForState("Do you know if the window is closed"));
        assertFalse(english.asksForState("Turn on the light if the garage door is open"));
        assertFalse(english.isQueryStopWord("garage"));
        assertTrue(english.isQueryStopWord("wonder"));
    }

    @Test
    void excludesUtterancesThatAreNoImmediateCommand() {
        for (String utterance : List.of("Don't turn off the kitchen light", "Do not turn off the kitchen light",
                "Never open the garage door", "Turn off all lights except the kitchen",
                "Turn off everything but the kitchen light", "Turn off the kitchen light in ten minutes",
                "Turn on the heater for 30 minutes", "Open the blinds at 8 am", "Turn off the bedside light at 22:00",
                "Turn off the bedside light at 10:30", "Turn off the bedside light at 10.30",
                "Close the blinds at sunset", "Turn on the light tomorrow", "Turn on the light when it gets dark",
                "Turn on the light if the garage door is open", "The garage door is open", "It's too dark in here")) {
            assertTrue(english.excludesCommand(utterance), utterance);
        }
        for (String utterance : List.of("Turn off the kitchen light", "Can you turn on the light in the kitchen?",
                "Set the timer to 10 minutes", "Set the thermostat to 21 degrees", "Dim the light in the hallway",
                "Make it warmer by 2 degrees", "Turn on the night light", "Play the next song",
                "Set the thermostat to 21.50 degrees")) {
            assertFalse(english.excludesCommand(utterance), utterance);
        }
        assertNull(english.openCloseCommand("Close the blinds in ten minutes"));
        assertNull(english.openCloseCommand("Never open the blinds"));
    }

    @Test
    void extractsTargetNumbersWithTheirWholeUnit() {
        assertEquals("5", english.extractAbsoluteTargetNumber("Set the volume to 5 for me"));
        assertEquals("5", english.extractAbsoluteTargetNumber("Set the volume to 5 in the kitchen"));
        assertEquals("5", english.extractAbsoluteTargetNumber("Set the volume to 5 please"));
        assertEquals("5", english.extractAbsoluteTargetNumber("Set the volume to 5 a bit"));
        assertEquals("10", english.extractAbsoluteTargetNumber("Set the volume to 10 as well"));
        assertEquals("7 pm", english.extractAbsoluteTargetNumber("Set the alarm to 7 pm"));
        assertEquals("10 A", english.extractAbsoluteTargetNumber("Set the charging current to 10 A"));
        assertEquals("20 cm", english.extractAbsoluteTargetNumber("Set the light to 20 cm"));
        assertEquals("2700 K", english.extractAbsoluteTargetNumber("Set the light to 2700 K"));
        assertEquals("5 minutes", english.extractAbsoluteTargetNumber("Set the timer to 5 minutes"));
        assertEquals("3 kW", english.extractAbsoluteTargetNumber("Set the power to 3 kW"));
        assertEquals("21 C", english.extractAbsoluteTargetNumber("Set the heating to 21 C"));
        assertEquals("70 degrees fahrenheit",
                english.extractAbsoluteTargetNumber("Set the heating to 70 degrees fahrenheit"));
        assertEquals("50%", english.extractAbsoluteTargetNumber("Set the light to 50% please"));
    }

    @Test
    void normalizesSignsAndSpokenUnits() {
        assertEquals("20 °C", english.normalizeValue("20 degrees celsius"));
        assertEquals("20 °C", english.normalizeValue("20 celsius"));
        assertEquals("1 °C", english.normalizeValue("one degree celsius"));
        assertEquals("-18", english.normalizeValue("minus 18 degrees"));
        assertEquals("-18", english.normalizeValue("negative eighteen degrees"));
        assertEquals("-18 °C", english.normalizeValue("minus 18 degrees celsius"));
        assertEquals("30 min", english.normalizeValue("30 minutes"));
        assertEquals("2 h", english.normalizeValue("two hours"));
        assertEquals("70 °F", english.normalizeValue("70 fahrenheit"));
        assertEquals("70 °F", english.normalizeValue("70 degrees fahrenheit"));
        assertEquals("3 kWh", english.normalizeValue("3 kilowatt hours"));
        assertEquals("2 kW", english.normalizeValue("2 kilowatts"));
        assertEquals("happy hour", english.normalizeValue("happy hour"));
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
    void outdoorWordsMeanTheWeatherOnlyAsAFallback() {
        assertEquals(Set.of(List.of("outdoor")), english.synonyms("outside", true));
        assertTrue(english.fallbackSynonyms("outside").contains(List.of("weather")));
        assertTrue(english.fallbackSynonyms("kitchen").isEmpty());
    }

    @Test
    void resolvesSynonymsComparativesAndCompoundNouns() {
        assertTrue(english.synonyms("music", false).contains(List.of("playback")));
        assertTrue(english.synonyms("warmer", false).contains(List.of("temperature")));
        assertTrue(english.synonyms("light", false).contains(List.of("lightbulb")));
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

    @Test
    void countsLampsAsLights() {
        assertTrue(english.synonyms("light", false).contains(List.of("lamp")));
    }

    @Test
    void ignoresFillerWordsAtTheStartOfShortCommands() {
        assertEquals(new ShortCommand(Intent.NEXT, null), english.shortCommand("So next."));
        assertEquals(new ShortCommand(Intent.PLAY, null), english.shortCommand("Um, okay, play"));
        assertEquals(new ShortCommand(Intent.TURN_OFF, "light"), english.shortCommand("And lights off, please"));
        assertEquals(new ShortCommand(Intent.CLOSE, "blinds"), english.openCloseCommand("Okay, close the blinds"));
        assertNull(english.shortCommand("Lights so off"));
        assertNull(english.shortCommand("So"));
    }

    @Test
    void dropsBackOnlyWhereItMeansAgain() {
        assertEquals("And on", english.withoutRepetitionAdverbs("And back on"));
        assertEquals("Turn the heating off", english.withoutRepetitionAdverbs("Turn the heating back off"));
        assertEquals("Set the light to 50%", english.withoutRepetitionAdverbs("Set the light back to 50%"));
        for (String utterance : List.of("Turn on the back door light", "Turn the light in the back on",
                "Turn off the lamp in the back office", "Turn the backlight on")) {
            assertEquals(utterance, english.withoutRepetitionAdverbs(utterance));
        }
    }

    @Test
    void recognizesShortCommandsOnlyAsTheWholeUtterance() {
        assertEquals(new ShortCommand(Intent.TOGGLE, "light"), english.shortCommand("Lights"));
        assertEquals(new ShortCommand(Intent.TURN_OFF, "light"), english.shortCommand("Lights off, please."));
        assertEquals(new ShortCommand(Intent.PAUSE, null), english.shortCommand("Stop!"));
        assertEquals(new ShortCommand(Intent.INCREASE, "temperature"), english.shortCommand("Make it warmer"));
        assertEquals(new ShortCommand(Intent.INCREASE, "light"), english.shortCommand("Make it brighter."));
        assertEquals(new ShortCommand(Intent.DECREASE, "light"), english.shortCommand("Dim the lights"));
        assertEquals(new ShortCommand(Intent.INCREASE, "volume"), english.shortCommand("So volume up."));
        assertEquals(new ShortCommand(Intent.DECREASE, "volume"), english.shortCommand("Turn the volume down"));
        assertEquals(new ShortCommand(Intent.INCREASE, "volume"), english.shortCommand("Turn it up!"));
        assertNull(english.shortCommand("Turn off the lights"));
        assertNull(english.shortCommand("Stop the music"));
        // Numbers and values are part of the utterance
        assertNull(english.shortCommand("Light 2 off"));
        assertNull(english.shortCommand("Lights 2"));
        assertNull(english.shortCommand("Lights 2 50%"));
        // Questions never change anything
        assertNull(english.shortCommand("Lights on?"));

        assertEquals(new ShortCommand(Intent.SET_VALUE, "light", "50%"), english.shortCommand("Lights 50%."));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "light", "30 %"),
                english.shortCommand("Lights thirty percent, please"));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "light", "100 %"),
                english.shortCommand("Set the lights to one hundred percent"));
        assertEquals(new ShortCommand(Intent.SET_VALUE, "volume", "25 %"),
                english.shortCommand("Volume twenty-five percent"));
    }

    @Test
    void recognizesOpeningAndClosingWhatTheUtteranceNames() {
        assertEquals(new ShortCommand(Intent.CLOSE, "blinds"), english.openCloseCommand("Close the blinds."));
        assertEquals(new ShortCommand(Intent.OPEN, "shades"), english.openCloseCommand("Open shades, please"));
        assertEquals(new ShortCommand(Intent.CLOSE, "garage door"), english.openCloseCommand("Shut the garage door"));
        assertEquals(new ShortCommand(Intent.OPEN, "kitchen blinds"),
                english.openCloseCommand("Raise the kitchen blinds"));
        assertEquals(new ShortCommand(Intent.CLOSE, "blinds"), english.openCloseCommand("Closed blinds."));
        assertEquals(new ShortCommand(Intent.OPEN, "shades"), english.openCloseCommand("Opened the shades"));
        assertNull(english.openCloseCommand("Close all the blinds"));
        assertNull(english.openCloseCommand("Close blinds 2"));
        assertNull(english.openCloseCommand("Open the blinds to 50%"));
        assertNull(english.openCloseCommand("Is the garage door open?"));
        assertNull(english.openCloseCommand("Close"));
    }

    @Test
    void readsSpelledOutNumbers() {
        assertEquals("0 %", english.normalizeValue("zero percent"));
        assertEquals("7", english.normalizeValue("Seven"));
        assertEquals("19 °C", english.normalizeValue("nineteen degrees celsius"));
        assertEquals("40 %", english.normalizeValue("forty percent"));
        assertEquals("99", english.normalizeValue("ninety nine"));
        assertEquals("100 %", english.normalizeValue("a hundred percent"));
        assertEquals("21.5 °C", english.normalizeValue("twenty one point five degrees celsius"));
        assertEquals("350", english.normalizeValue("three hundred fifty"));
        assertEquals("125", english.normalizeValue("one hundred and twenty-five"));
        assertEquals("2700 kelvin", english.normalizeValue("twenty seven hundred kelvin"));
        assertEquals("2700", english.normalizeValue("two thousand seven hundred"));
        assertEquals("0.25", english.normalizeValue("point two five"));
        // Words that do not spell one number are kept, so the value is rejected
        assertEquals("twenty thirty", english.normalizeValue("twenty thirty"));
        assertEquals("one two", english.normalizeValue("one two"));
        assertEquals("twenty one point", english.normalizeValue("twenty one point"));
        assertTrue(english.isNumberWord("Point"));
        assertTrue(english.isNumberWord("half"));
        assertTrue(english.isNumberWord("third"));
        assertFalse(english.isNumberWord("a"));
    }

    @Test
    void dropsThousandsSeparators() {
        assertEquals("3500 W", english.normalizeValue("3,500 watts"));
        assertEquals("1234567", english.normalizeValue("1,234,567"));
        assertEquals("3500.5 W", english.normalizeValue("3,500.5 watts"));
        // Not groups of three digits. English has no decimal comma, so these are kept and the value is rejected.
        assertEquals("2,5", english.normalizeValue("2,5"));
        assertEquals("0,125", english.normalizeValue("0,125"));
        assertEquals("21.5 °C", english.normalizeValue("21.5 degrees celsius"));
    }

    @Test
    void readsLongValues() {
        String words = "one ".repeat(10000) + "x";
        assertEquals(words, assertTimeoutPreemptively(Duration.ofSeconds(10), () -> english.normalizeValue(words)));
    }

    @Test
    void recognizesColorTemperatureLabels() {
        assertTrue(english.namesColorTemperature("Color Temperature"));
        assertTrue(english.namesColorTemperature("Ceiling Light Colour Temp"));
        assertFalse(english.namesColorTemperature("Temperature Setpoint"));
        assertTrue(english.namesTemperature("Hue Lamp 1 Temp"));
        assertFalse(english.namesTemperature("Floor Lamp"));
    }

    @Test
    void resolvesTurnOnOff() {
        assertEquals(Intent.TURN_ON, english.resolveFallbackIntent("turn on", null, "Turn on the kitchen light"));
        assertEquals(Intent.TURN_OFF, english.resolveFallbackIntent("off", null, "Switch off the TV"));
        for (String utterance : List.of("Switch on the coffee machine", "Start the dishwasher", "Lights on")) {
            assertEquals(Intent.TURN_ON, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Turn the fan off", "Switch off the bedroom lamp")) {
            assertEquals(Intent.TURN_OFF, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void distinguishesSwitchingOnFromPlaces() {
        for (String utterance : List.of("Put on the light", "Turn the light on", "Turn the light on, please",
                "Put the kitchen light on please", "Switch the lamp on upstairs", "Kitchen light on",
                "Lights on in the kitchen", "Switch on the lamp on the desk", "Turn the lamp on the desk on", "On")) {
            assertEquals(Intent.TURN_ON, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Reduce the volume on the TV", "Turn the volume up on the TV",
                "Turn the volume down on Oliver's speaker", "Mute the speaker on my desk", "The lamp on the desk")) {
            assertNull(english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        assertEquals(Intent.TURN_OFF, english.resolveFallbackIntent(null, null, "Turn the lamp on the desk off"));
    }

    @Test
    void distinguishesTargetsFromAmounts() {
        assertEquals(Intent.SET_VALUE, english.resolveFallbackIntent("increase", "50%", "Increase the light to 50%"));
        // The number does not follow the preposition
        assertEquals(Intent.INCREASE,
                english.resolveFallbackIntent("increase", "10", "I want to increase the volume by 10"));
        assertEquals(Intent.INCREASE, english.resolveFallbackIntent("increase", "2 degrees",
                "I'd like to increase the temperature by 2 degrees"));
    }

    @Test
    void resolvesIncreaseAndDecrease() {
        assertEquals(Intent.INCREASE, english.resolveFallbackIntent("brighter", null, "Make it brighter"));
        assertEquals(Intent.DECREASE, english.resolveFallbackIntent("dim", null, "Dim the bedroom lamp"));
        for (String utterance : List.of("Turn up the volume", "Make the living room warmer",
                "Increase the fan speed")) {
            assertEquals(Intent.INCREASE, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Turn down the heating", "Make it quieter", "Make it colder")) {
            assertEquals(Intent.DECREASE, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        // A value does not imply setting it when the action is relative
        assertEquals(Intent.INCREASE, english.resolveFallbackIntent("warmer", "2 degrees", "Make it 2 degrees warmer"));
        assertEquals(Intent.INCREASE, english.resolveFallbackIntent("increase", "10", "Increase the volume by 10"));
    }

    @Test
    void resolvesLockAndUnlock() {
        for (String utterance : List.of("Lock the front door", "Please lock all doors", "Lock front door",
                "Okay, can you lock garage back door please?")) {
            assertEquals(Intent.LOCK, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Unlock the garage back door.", "Can you unlock the door?")) {
            assertEquals(Intent.UNLOCK, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Lock it", "Could you lock up", "Would you lock the garage, please")) {
            assertEquals(Intent.LOCK, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Unlock front door", "Please unlock all doors")) {
            assertEquals(Intent.UNLOCK, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesLockAndUnlockFromTheWholeUtterance() {
        assertEquals(Intent.UNLOCK, english.resolveFallbackIntent("Unlock", "2", "Unlock door 2"));
        assertEquals(Intent.LOCK, english.resolveFallbackIntent("Lock", null, "Lock the door of the play room"));
    }

    @Test
    void doesNotTakeOtherRequestsForLocking() {
        assertEquals(Intent.TURN_ON, english.resolveFallbackIntent(null, null, "Turn on the front door lock"));
        assertEquals(Intent.TURN_OFF, english.resolveFallbackIntent(null, null, "Lock garage off"));
        for (String utterance : List.of("Front door lock", "Front door lock please", "Don't lock front door")) {
            assertNull(english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        assertEquals(Intent.TURN_ON, english.resolveFallbackIntent(null, null, "Lock garage on"));
        assertNull(english.resolveFallbackIntent(null, null, "Garage door lock"));
    }

    @Test
    void resolvesOpenAndClose() {
        assertEquals(Intent.OPEN, english.resolveFallbackIntent("open", null, "Open the garage door"));
        assertEquals(Intent.CLOSE, english.resolveFallbackIntent("close", null, "Close the blinds"));
        for (String utterance : List.of("Open the kitchen window", "Please open the gate")) {
            assertEquals(Intent.OPEN, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
        for (String utterance : List.of("Shut the garage door", "Close all windows")) {
            assertEquals(Intent.CLOSE, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesQueryState() {
        assertEquals(Intent.QUERY_STATE, english.resolveFallbackIntent("check", null, "Check living room temperature"));
        for (String utterance : List.of("What is the temperature in the kitchen", "How warm is it in the bedroom",
                "Tell me if the door is open", "Do you know whether the window is closed",
                "Status of the dishwasher")) {
            assertEquals(Intent.QUERY_STATE, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void prefersSetValueWhenNumericValuePresent() {
        assertEquals(Intent.SET_VALUE, english.resolveFallbackIntent("dim to", "40%", "Dim the bedroom light to 40%"));
        assertEquals(Intent.SET_VALUE,
                english.resolveFallbackIntent("set to", "21 degrees", "Set the thermostat to 21 degrees"));
        assertEquals(Intent.SET_VALUE, english.resolveFallbackIntent(null, "50%", "Set the blinds to 50%"));
    }

    @Test
    void detectsAllScopeQuantifiers() {
        assertTrue(english.isAllQuantifier("all"));
        assertTrue(english.isAllQuantifier("every"));
        assertFalse(english.isAllQuantifier(null));
        assertFalse(english.isAllQuantifier("the"));
        assertTrue(english.isAllQuantifier("both"));
        assertTrue(english.isAllQuantifier("All"));
        assertFalse(english.isAllQuantifier("some"));
    }

    @Test
    void ignoresGermanKeywords() {
        assertNull(english.resolveFallbackIntent("schalte ein", null, "Schalte das Licht ein"));
        assertFalse(english.isAllQuantifier("alle"));
    }

    @Test
    void resolvesStop() {
        assertEquals(Intent.STOP, english.resolveFallbackIntent("stop", null, "Stop the living room blinds"));
        for (String utterance : List.of("Halt the shutters", "Stop the garage door", "Stop the music")) {
            assertEquals(Intent.STOP, english.resolveFallbackIntent(null, null, utterance), utterance);
        }
    }

    @Test
    void resolvesToggle() {
        assertEquals(Intent.TOGGLE, english.resolveFallbackIntent("toggle", null, "Toggle the hallway light"));
        assertEquals(Intent.TOGGLE, english.resolveFallbackIntent(null, null, "Toggle the fan"));
    }

    @Test
    void resolvesPlayAndPause() {
        assertEquals(Intent.PLAY, english.resolveFallbackIntent("play", null, "Play music in the kitchen"));
        assertEquals(Intent.PAUSE, english.resolveFallbackIntent("pause", null, "Pause the living room speaker"));
        assertEquals(Intent.PLAY, english.resolveFallbackIntent("unpause", null, "Unpause the music"));
        assertEquals(Intent.PLAY, english.resolveFallbackIntent("continue", null, "Continue the music in the kitchen"));
        assertNotEquals(Intent.PLAY,
                english.resolveFallbackIntent("set", "continuous", "Set the dehumidifier to continuous"));
        assertEquals(Intent.PLAY, english.resolveFallbackIntent(null, null, "Resume playback"));
        assertEquals(Intent.PAUSE, english.resolveFallbackIntent(null, null, "Pause the music"));
    }

    @Test
    void resolvesNextAndPrevious() {
        assertEquals(Intent.NEXT, english.resolveFallbackIntent("next", null, "Next track"));
        assertEquals(Intent.PREVIOUS, english.resolveFallbackIntent("previous", null, "Previous song"));
        assertEquals(Intent.NEXT, english.resolveFallbackIntent(null, null, "Skip this song"));
        assertEquals(Intent.PREVIOUS, english.resolveFallbackIntent(null, null, "Previous track please"));
    }
}
