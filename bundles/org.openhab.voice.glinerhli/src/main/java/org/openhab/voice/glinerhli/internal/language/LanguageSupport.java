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

import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.ShortCommand;

/**
 * Language-specific NLP rules for Stage 1 fallback intent/quantifier resolution, Stage 2 lexical matching, and Stage 3
 * value/color parsing.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public interface LanguageSupport {

    Locale locale();

    /**
     * Returns the utterance without adverbs that only mean "again", e.g. "back" in "turn it back on". Otherwise, they
     * would match items with the same word in their name. The word is kept where it may be part of a name or place.
     */
    String withoutRepetitionAdverbs(String utterance);

    /**
     * Returns {@code true} if the extracted quantifier span denotes an all/every scope.
     */
    boolean isAllQuantifier(@Nullable String quantifier);

    /**
     * Returns {@code true} if the utterance is phrased as a question or explicit status request, as opposed to a
     * declarative statement such as "it is too dark in the kitchen".
     */
    boolean isQuestion(String utterance);

    /**
     * Returns {@code true} if the utterance asks for information, e.g. starts with a question word or a verb-first
     * question such as "is the window open". Polite requests such as "can you turn on the light?" do not.
     */
    boolean asksForState(String utterance);

    /**
     * Returns {@code true} if the utterance must not be executed as a command, although it may name an action: it is
     * negated ("don't turn off the light"), restricted ("all lights except the kitchen"), deferred or conditional ("in
     * ten minutes", "if it is dark"), or it states something ("the garage door is open").
     */
    boolean excludesCommand(String utterance);

    /**
     * Returns {@code true} if the single lowercase token is an action, query, or scope keyword rather than a word
     * naming a device or property.
     */
    boolean isActionWord(String token);

    /**
     * Returns {@code true} if the lowercase word is ignored during Stage 2 lexical matching.
     */
    boolean isQueryStopWord(String word);

    /**
     * Returns {@code true} if a letter standing alone in the utterance may name an item, as "A" in "socket A", rather
     * than be a word, as "a" in "a socket".
     *
     * @param letter the lowercase letter
     * @param nextWord the lowercase word following it, or {@code null} if it is the last one
     */
    boolean isNameLetter(String letter, @Nullable String nextWord);

    /**
     * Returns {@code true} if the location slot is part of a phrase of the utterance that means the room the speaker is
     * in, e.g. "room" in "Turn off the heating in this room".
     */
    boolean namesSpeakerRoom(String location, String utterance);

    /**
     * Returns {@code true} if the utterance has a phrase that means the room the speaker is in, e.g. "here".
     */
    boolean mentionsSpeakerRoom(String utterance);

    /**
     * Returns {@code true} if the {@code action_phrase} or full utterance contains a preposition indicating an
     * absolute target value (e.g. {@code to}).
     */
    boolean hasAbsoluteTargetPreposition(@Nullable String actionPhrase, String utterance);

    /**
     * Extracts the target value following an absolute target preposition in the utterance, or {@code null} if none.
     */
    @Nullable
    String extractAbsoluteTargetValue(String utterance);

    /**
     * Extracts the number that directly follows an absolute target preposition, with its unit, e.g. "40%" from "set the
     * light to 40%", or {@code null} if none. Other numbers may be part of a name, e.g. "light 2".
     */
    @Nullable
    String extractAbsoluteTargetNumber(String utterance);

    /**
     * Resolves an {@link Intent} deterministically from the extracted {@code action_phrase}, {@code command_value}, and
     * full utterance when GLiNER classification is disabled, below threshold, or not trusted.
     */
    @Nullable
    Intent resolveFallbackIntent(@Nullable String actionPhrase, @Nullable String commandValue, String utterance);

    /**
     * Normalizes localized decimal separators, spelled-out numbers and spoken unit words into a form parseable by
     * openHAB types. Number words that do not spell one number are kept, e.g. "twenty thirty".
     */
    String normalizeValue(String rawValue);

    /**
     * Returns {@code true} if the word is part of a spelled-out number, e.g. "five", "hundred" or "point", or a
     * fraction such as "half", which is not converted to digits.
     */
    boolean isNumberWord(String word);

    /**
     * Parses a localized color name into an {@link HSBType}, or returns {@code null} if unknown.
     */
    @Nullable
    HSBType parseColor(String colorName);

    /**
     * Returns the alternative canonical/English phrases a lowercase word may refer to, each as a list of words (e.g.
     * "Wohnzimmer" refers to "living room", "Licht" to "light" or "lightbulb"), including the parts of compound nouns
     * such as "Kellerlicht".
     *
     * @param stateQuery whether property adjectives (e.g. "warm" for "temperature") apply: in commands or statements
     *            they describe a condition ("it is too warm") rather than name a target
     */
    Set<List<String>> synonyms(String word, boolean stateQuery);

    /**
     * Returns phrases a lowercase word may refer to if no item matches the word or its {@link #synonyms}, each as a
     * list of words. E.g. "outside" refers to the "weather" if there is no outdoor sensor.
     */
    Set<List<String>> fallbackSynonyms(String word);

    /**
     * Adds the words of all synonyms of the given words to them, and the fallback synonyms of a single word.
     */
    Set<String> expandSemanticTokens(Set<String> words);

    /**
     * Returns the short command the whole utterance consists of, e.g. "lights off" or "lights 30%", or {@code null} if
     * it is none.
     */
    @Nullable
    ShortCommand shortCommand(String utterance);

    /**
     * Returns the open or close command the utterance consists of, e.g. "close the blinds", or {@code null}. "Close all
     * blinds" returns {@code null}.
     */
    @Nullable
    ShortCommand openCloseCommand(String utterance);

    /**
     * Returns {@code true} if the item label names a color temperature, e.g. "Color Temperature".
     */
    boolean namesColorTemperature(String label);

    /**
     * Returns {@code true} if the item label names a temperature, also abbreviated, e.g. "Hue Lamp 1 Temp".
     */
    boolean namesTemperature(String label);

    /**
     * Returns the lowercase words of an "On" or "Off" option label, e.g. "aus". English words are always included.
     */
    Set<String> onOffWords(OnOffType state);

    /**
     * Returns the lowercase words for locking or unlocking, e.g. "lock" and "locked", in the order to look for them in
     * option labels. In a request to lock or unlock, they name no item. English words are always included.
     *
     * @param lock {@code true} for the words for locking, {@code false} for those for unlocking
     */
    List<String> lockWords(boolean lock);

    /**
     * Returns {@code false} if the synonyms of the word may not cover its whole meaning, so that an item matching them
     * may still be another one than the word names.
     */
    boolean hasCompleteSynonyms(String word);
}
