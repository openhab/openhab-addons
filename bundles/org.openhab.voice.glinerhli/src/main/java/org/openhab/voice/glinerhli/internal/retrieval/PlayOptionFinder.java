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

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.voice.security.ItemPermission;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.item.ItemCapabilities;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds the option a play request names, e.g. the "Morning Jazz" favorite of a speaker.
 *
 * @author Dan Cunningham - Initial contribution
 */
@NonNullByDefault
final class PlayOptionFinder {

    private final Logger logger = LoggerFactory.getLogger(PlayOptionFinder.class);
    private final ItemRegistry itemRegistry;
    private final SemanticHierarchy hierarchy;
    private final ItemPermissionResolver itemPermissionResolver;

    PlayOptionFinder(ItemRegistry itemRegistry, SemanticHierarchy hierarchy,
            ItemPermissionResolver itemPermissionResolver) {
        this.itemRegistry = itemRegistry;
        this.hierarchy = hierarchy;
        this.itemPermissionResolver = itemPermissionResolver;
    }

    /**
     * Finds the option a play request names, e.g. "Morning Jazz" in "play Morning Jazz in the kitchen". The option
     * belongs to a writable item of equipment with a player. Its label must be in the request as a whole and name
     * something the item and the player do not. The item must explain all other words, e.g. the room. Of several
     * matches, the one in the speaker's location is preferred.
     *
     * @param parsed Stage 1 extraction result
     * @param utterance original user utterance
     * @param language language of the utterance
     * @param locale locale of the option labels
     * @param speakerLocation location group item of the speaker, if known
     * @param indexedItems the items to search
     * @return the option, or {@code null} if none or several match
     */
    @Nullable
    PlayOption find(ParsedUtterance parsed, String utterance, LanguageSupport language, Locale locale,
            @Nullable String speakerLocation, Collection<IndexedItem> indexedItems) {
        // An option is played on one player only
        if (parsed.isAllScope()) {
            return null;
        }
        String location = parsed.location();
        String requiredLocation = null;
        Set<String> speakerRoomTokens = new HashSet<>();
        // "Here" may be missing from the location slot
        if (location != null ? language.namesSpeakerRoom(location, utterance)
                : language.mentionsSpeakerRoom(utterance)) {
            if (speakerLocation == null) {
                return null;
            }
            requiredLocation = speakerLocation;
            if (location != null) {
                TextTokens.tokenizeInto(language, location, speakerRoomTokens);
            }
        }
        // The words of the players of each equipment. A label such as "Music" names the player itself.
        Map<String, ItemWords> playerWords = new HashMap<>();
        for (IndexedItem indexed : indexedItems) {
            Item item = itemRegistry.get(indexed.itemName());
            if (item != null && ItemCapabilities.supports(Intent.PLAY, item)) {
                playerWords.merge(hierarchy.equipmentOf(item), indexed.tokens().target(), ItemWords::plus);
            }
        }
        List<String> words = words(utterance);
        Set<String> characters = spokenCharacters(utterance);
        List<PlayOption> matches = new ArrayList<>();
        for (IndexedItem indexed : indexedItems) {
            Item item = itemRegistry.get(indexed.itemName());
            ItemWords players = item != null ? playerWords.get(hierarchy.equipmentOf(item)) : null;
            if (item == null || players == null
                    || (requiredLocation != null && !hierarchy.isBelow(item, requiredLocation, Integer.MAX_VALUE))
                    || itemPermissionResolver.getPermission(item) != ItemPermission.READ_WRITE
                    || !ItemCapabilities.supports(Intent.SET_VALUE, item)) {
                continue;
            }
            ItemWords itemWords = indexed.tokens().target().plus(indexed.tokens().location());
            for (String label : ItemDocument.optionLabels(item, locale)) {
                String rest = withoutPhrase(words, words(label));
                if (rest != null && words(rest).stream().noneMatch(characters::contains)
                        && !explains(itemWords.plus(players), label, Set.of(), language)
                        && explains(itemWords, rest, speakerRoomTokens, language) && !stopsPlayback(rest, language)) {
                    matches.add(new PlayOption(item, label));
                }
            }
        }
        if (matches.size() > 1 && speakerLocation != null) {
            List<PlayOption> inSpeakerLocation = matches.stream()
                    .filter(match -> hierarchy.isBelow(match.item(), speakerLocation, Integer.MAX_VALUE)).toList();
            if (!inSpeakerLocation.isEmpty()) {
                matches = inSpeakerLocation;
            }
        }
        if (matches.size() != 1) {
            if (!matches.isEmpty()) {
                logger.debug("Rejecting ambiguous play option for '{}': {}", utterance,
                        matches.stream().map(match -> match.item().getName() + "=" + match.label()).toList());
            }
            return null;
        }
        return matches.getFirst();
    }

    /**
     * Returns whether the item explains all words of the text except the ignored ones.
     */
    private static boolean explains(ItemWords itemWords, String text, Set<String> ignored, LanguageSupport language) {
        List<QueryTerm> terms = QueryTerm.extract(language, Intent.PLAY, null, null, text).stream()
                .filter(term -> !ignored.contains(term.token())).toList();
        return ItemRanker.unexplainedTerms(terms, itemWords.heardIn(QueryTerm.words(terms))).isEmpty();
    }

    /**
     * Returns whether the words ask to stop playback, e.g. "stop playing" in "Stop playing Morning Jazz".
     */
    private static boolean stopsPlayback(String words, LanguageSupport language) {
        Intent action = language.resolveFallbackIntent(null, null, words);
        return action == Intent.STOP || action == Intent.PAUSE;
    }

    /**
     * Returns the single letters and digits spoken as words, e.g. "2" in "Play Radio 2". Word matching skips them.
     */
    private static Set<String> spokenCharacters(String utterance) {
        return Set.copyOf(Stream.of(utterance.toLowerCase(Locale.ROOT).split("\\s+"))
                .map(word -> word.replaceAll("^[^\\p{L}\\p{Nd}]+|[^\\p{L}\\p{Nd}]+$", ""))
                .filter(word -> word.length() == 1).toList());
    }

    private static List<String> words(String text) {
        return Stream.of(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{Nd}]+")).filter(word -> !word.isEmpty())
                .toList();
    }

    /**
     * Removes the first run of words that spells the phrase and joins the rest with spaces. Spaces are ignored.
     * "chill wave" matches "Chillwave".
     *
     * @return the remaining words, or {@code null} if no run spells the phrase
     */
    private static @Nullable String withoutPhrase(List<String> words, List<String> phrase) {
        String spelled = String.join("", phrase);
        if (spelled.isEmpty()) {
            return null;
        }
        for (int start = 0; start < words.size(); start++) {
            StringBuilder run = new StringBuilder();
            for (int end = start; end < words.size() && run.length() < spelled.length(); end++) {
                run.append(words.get(end));
                if (run.toString().equals(spelled)) {
                    List<String> rest = new ArrayList<>(words.subList(0, start));
                    rest.addAll(words.subList(end + 1, words.size()));
                    return String.join(" ", rest);
                }
            }
        }
        return null;
    }
}
