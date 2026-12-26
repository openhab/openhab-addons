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
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.QuantityType;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.item.ValueParser;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;

/**
 * What an utterance asks to find among the indexed items, derived once from the Stage 1 extraction result.
 *
 * @param rawUtterance original user utterance, for logging
 * @param queryText text to embed and compare with the item documents
 * @param requiredLocation location group the item must be in, as the utterance names the speaker's location
 * @param preferredLocation location group of the speaker, whose items are preferred, or {@code null} for an "all"
 *            request
 * @param locationTokens words of the spoken location, with their synonyms
 * @param targetTokens words of the spoken device, or of the whole utterance if no device was extracted
 * @param utteranceTieTokens further utterance words, to break ties between items matching the device equally
 * @param queryTerms utterance words that may name the item, its location, or its property
 * @param locationTerms words of the spoken location
 * @param deviceTerms query terms other than the value words, which an item in the speaker's location must explain
 * @param language language of the utterance
 * @param temperatureByRelatedWord whether a word such as "thermostat" names a temperature, while no word is a
 *            temperature itself. Such a request is not about the color temperature of a light.
 * @param colorValue whether the value is a color
 * @param valueQuantity the value with its unit, which the item must accept, or {@code null} if it has no unit
 * @param nameCharacters the single digits and letters of the utterance other than those of the value, e.g. "2" in
 *            "socket 2" or "a" in "socket A", which the item must have
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
record SearchQuery(Intent intent, boolean allScope, @Nullable String rawUtterance, String queryText,
        @Nullable String requiredLocation, @Nullable String preferredLocation, Set<String> locationTokens,
        Set<String> targetTokens, Set<String> utteranceTieTokens, List<QueryTerm> queryTerms,
        List<QueryTerm> locationTerms, List<QueryTerm> deviceTerms, LanguageSupport language,
        boolean temperatureByRelatedWord, boolean colorValue, @Nullable QuantityType<?> valueQuantity,
        Set<String> nameCharacters) {

    /**
     * Derives the query from the extraction result.
     *
     * @param parsed Stage 1 extraction result
     * @param rawUtterance original user utterance, used for lexical matching and when device/location slots are missing
     * @param language language of the utterance
     * @param speakerLocation location group item of the speaker, if known
     * @return the query, or {@code null} if no item can match: no intent was recognized, the utterance names the
     *         speaker's location while it is unknown, or no utterance word may name an item
     */
    static @Nullable SearchQuery of(ParsedUtterance parsed, @Nullable String rawUtterance, LanguageSupport language,
            @Nullable String speakerLocation) {
        Intent intent = parsed.intent();
        if (intent == null) {
            return null;
        }
        String rawLocation = parsed.location();
        String requiredLocation = null;
        Set<String> speakerRoomTokens = new HashSet<>();
        if (rawLocation != null
                && language.namesSpeakerRoom(rawLocation, rawUtterance != null ? rawUtterance : rawLocation)) {
            // Never falls back to other locations, as the request explicitly targets the speaker's location
            if (speakerLocation == null) {
                return null;
            }
            requiredLocation = speakerLocation;
            TextTokens.tokenizeInto(language, rawLocation, speakerRoomTokens);
            rawLocation = null;
        }
        String rawDevice = parsed.device();
        String targetPart = rawDevice != null && !rawDevice.isBlank() ? rawDevice.trim()
                : (rawUtterance != null ? rawUtterance.trim() : "");
        String queryText = rawLocation != null && !rawLocation.isBlank()
                ? "Location: " + rawLocation.trim() + " | Target: " + targetPart
                : targetPart;

        // Embedding similarity alone cannot reject out-of-domain utterances (unrelated text still scores high cosine
        // similarity), so a candidate must share at least one word naming its device or property with the utterance.
        List<QueryTerm> queryTerms = QueryTerm.extract(language, intent, rawDevice, rawLocation, rawUtterance).stream()
                .filter(term -> !speakerRoomTokens.contains(term.token()))
                // "Lock it" does not name an item labeled "Lock"
                .filter(term -> !intent.isLockAction() || !(language.lockWords(true).contains(term.token())
                        || language.lockWords(false).contains(term.token())))
                .toList();
        if (queryTerms.stream().noneMatch(QueryTerm::names)) {
            return null;
        }

        Set<String> locationTokens = rawLocation != null && !rawLocation.isBlank()
                ? TextTokens.tokenizeQuery(language, rawLocation)
                : Set.of();
        Set<String> targetTokens = TextTokens
                .without(rawDevice != null && !rawDevice.isBlank() ? TextTokens.tokenizeQuery(language, rawDevice)
                        : (rawUtterance != null && !rawUtterance.isBlank()
                                ? TextTokens.tokenizeQuery(language, rawUtterance)
                                : Set.of()),
                        speakerRoomTokens);
        Set<String> utteranceTieTokens = Set.of();
        if (rawDevice != null && !rawDevice.isBlank() && rawUtterance != null && !rawUtterance.isBlank()) {
            Set<String> extra = new HashSet<>(TextTokens.tokenizeQuery(language, rawUtterance));
            extra.removeAll(targetTokens);
            extra.removeAll(locationTokens);
            extra.removeAll(speakerRoomTokens);
            utteranceTieTokens = Set.copyOf(extra);
        }
        List<QueryTerm> locationTerms = rawLocation != null
                ? QueryTerm.extract(language, intent, null, rawLocation, null)
                : List.of();
        boolean temperatureByRelatedWord = queryTerms.stream()
                .noneMatch(term -> language.namesTemperature(term.token()))
                && queryTerms.stream().filter(term -> !term.actionWord()).flatMap(term -> term.alternatives().stream())
                        .flatMap(List::stream).anyMatch(language::namesTemperature);
        String rawValue = parsed.value();
        boolean colorValue = rawValue != null && !rawValue.isBlank() && language.parseColor(rawValue) != null;
        // The value of a relative change is the amount, which must fit the item's unit just as an absolute value
        QuantityType<?> valueQuantity = rawValue != null
                && (intent == Intent.SET_VALUE || intent == Intent.INCREASE || intent == Intent.DECREASE)
                        ? ValueParser.parseQuantity(language.normalizeValue(rawValue))
                        : null;
        Set<String> nameCharacters = TextTokens.without(
                TextTokens.singleCharacters(rawUtterance != null ? rawUtterance : targetPart, language),
                rawValue != null ? TextTokens.singleCharacters(rawValue, null) : Set.of());
        String preferredLocation = parsed.isAllScope() ? null : speakerLocation;
        List<QueryTerm> deviceTerms = List.of();
        if (preferredLocation != null) {
            // The device slot may miss words such as "outside" in "outside light". All words but the value count.
            Set<String> valueTokens = new HashSet<>();
            if (rawValue != null) {
                TextTokens.tokenizeInto(language, rawValue, valueTokens);
            }
            deviceTerms = queryTerms.stream().filter(term -> !valueTokens.contains(term.token())).toList();
        }
        return new SearchQuery(intent, parsed.isAllScope(), rawUtterance, queryText, requiredLocation,
                preferredLocation, locationTokens, targetTokens, utteranceTieTokens, queryTerms, locationTerms,
                deviceTerms, language, temperatureByRelatedWord, colorValue, valueQuantity, nameCharacters);
    }
}
