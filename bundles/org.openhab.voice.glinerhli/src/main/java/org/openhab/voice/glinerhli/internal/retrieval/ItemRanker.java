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
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.ItemUtil;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.library.types.OnOffType;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.item.ItemCapabilities;
import org.openhab.voice.glinerhli.internal.item.ItemSupport;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;
import org.openhab.voice.glinerhli.internal.mapping.CommandMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Ranks the indexed items for a {@link SearchQuery} and selects the item(s) it identifies.
 * <p>
 * Candidates must fit the intent, the spoken value, and the spoken or required location, and name the device or
 * property with at least one utterance word. They are ranked by embedding similarity boosted by the overlap of their
 * location and target words with the utterance. The selected item must match the utterance words better than any
 * other candidate, otherwise the request is ambiguous and nothing is selected.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
final class ItemRanker {

    /** Boost for matching the spoken location, or the speaker's location if none was spoken, scaled by overlap. */
    static final float LOCATION_BOOST = 0.15f;
    /** Boost for an item without location whose name contains the spoken location, scaled by overlap. */
    static final float LOCATION_IN_NAME_BOOST = 0.06f;
    /** Boost for matching the spoken device, scaled by overlap. */
    static final float TARGET_BOOST = 0.12f;
    /** Boost for matching further utterance words, scaled by overlap. */
    static final float UTTERANCE_TIE_BOOST = 0.06f;
    /** Boost for a Color item when a color is requested. */
    static final float COLOR_BOOST = 0.06f;
    /** Boost for a group aggregating its members in an "all" request. */
    static final float AGGREGATING_GROUP_BOOST = 0.05f;
    /** Boost per point preference level, see {@link #pointPreference}. */
    static final float POINT_PREFERENCE_BOOST = 0.04f;
    /** How far below the best score an item may score and still be included in an "all" request. */
    static final float ALL_SCOPE_SIMILARITY_MARGIN = 0.05f;

    private final Logger logger = LoggerFactory.getLogger(ItemRanker.class);
    private final ItemRegistry itemRegistry;
    private final SemanticHierarchy hierarchy;
    private final ItemNames names;
    private final Predicate<Item> accessible;
    private final Predicate<Item> writable;

    /**
     * @param accessible whether the item may be accessed, checked for each candidate as access may change before the
     *            index is updated
     * @param writable whether the item may be commanded
     */
    ItemRanker(ItemRegistry itemRegistry, SemanticHierarchy hierarchy, ItemNames names, Predicate<Item> accessible,
            Predicate<Item> writable) {
        this.itemRegistry = itemRegistry;
        this.hierarchy = hierarchy;
        this.names = names;
        this.accessible = accessible;
        this.writable = writable;
    }

    /**
     * Returns no match unless the utterance names the item's device or property (location words alone do not count)
     * and identifies a single item: if another candidate matches the utterance words at least as well, the request is
     * ambiguous and rejected to prevent a wrong item being controlled.
     * <p>
     * If the speaker's location is known, items in that location that match the requested device are preferred. A
     * spoken location or an "all" request overrides the location. If the spoken location matches several rooms, e.g.
     * "the office" with a front and a back office, the speaker's location decides. Words of the floor around the
     * speaker's location name other rooms too and do not count. A spoken "this room" or "here" limits the request to
     * the speaker's location: it is rejected if nothing there matches. If the speaker's location is unknown, no
     * {@link SearchQuery} is created for such a request.
     *
     * @param query the query
     * @param queryVector embedding of {@link SearchQuery#queryText()}
     * @param indexedItems the items to rank
     * @param topK maximum results for normal single-target queries
     * @return descending score-sorted matches, with the selected item first, or no match if the query does not
     *         identify an item
     */
    List<ScoredItem> rank(SearchQuery query, float[] queryVector, Collection<IndexedItem> indexedItems, int topK) {
        Intent intent = query.intent();
        String requiredLocation = query.requiredLocation();
        String preferredLocation = query.preferredLocation();
        Set<String> outerLocationTokens = preferredLocation != null
                ? outerLocationTokens(preferredLocation, query.language().locale())
                : Set.of();
        Set<String> requestWords = QueryTerm.words(query.queryTerms());
        List<Candidate> candidates = new ArrayList<>();
        for (IndexedItem indexed : indexedItems) {
            Item item = itemRegistry.get(indexed.itemName());
            if (item == null) {
                // Removed, and the removal is still queued
                continue;
            }
            if (!query.nameCharacters().isEmpty()
                    && !TextTokens.singleCharacters(indexed.documentText(), null).containsAll(query.nameCharacters())) {
                continue;
            }
            ItemDocument.Tokens tokens = indexed.tokens();
            float targetEvidence = targetEvidence(query.queryTerms(), tokens.grounding().heardIn(requestWords));
            ItemWords.Heard locationWords = tokens.location().heardIn(requestWords);
            ItemWords.Heard itemWords = tokens.target().heardIn(requestWords).plus(locationWords);
            // A named location must be matched, by the item's location or its own name (e.g. "front door"), otherwise
            // an item elsewhere (or a group spanning all locations) would be controlled
            if (!query.locationTerms().isEmpty() && !namesLocation(query.locationTerms(), itemWords)) {
                continue;
            }
            // Reading the options is slow. Only do it for the items the request names.
            boolean throughOption = targetEvidence > 0.0f
                    && switchesThroughOption(intent, item, query.language().locale());
            if (!accessible.test(item) || !(ItemCapabilities.supports(intent, item) || throughOption)
                    || targetEvidence == 0.0f
                    || (query.colorValue() && intent == Intent.SET_VALUE
                            && !CoreItemFactory.COLOR.equals(ItemUtil.getMainItemType(item.getType())))
                    || !ItemCapabilities.acceptsUnit(query.valueQuantity(), item)
                    || (query.temperatureByRelatedWord() && isColorTemperature(item, query.language()))
                    || (requiredLocation != null && !hierarchy.isBelow(item, requiredLocation, Integer.MAX_VALUE))) {
                continue;
            }
            boolean fitsSpeakerLocation = preferredLocation != null
                    && hierarchy.isBelow(item, preferredLocation, Integer.MAX_VALUE)
                    && unexplainedTerms(query.deviceTerms(),
                            tokens.target().plus(tokens.location().minus(outerLocationTokens)).heardIn(requestWords))
                            .isEmpty();
            float score = dotProduct(queryVector, indexed.embedding());
            // Only the item's own words raise the score. Tag names are shared by too many items.
            Set<String> ownLocationTokens = tokens.location().own();
            Set<String> ownTargetTokens = tokens.target().own();
            if (!query.locationTokens().isEmpty()) {
                float locRatio = TextTokens.overlapRatio(query.locationTokens(), ownLocationTokens);
                if (locRatio > 0.0f) {
                    score += LOCATION_BOOST * locRatio;
                } else if (ownLocationTokens.isEmpty()) {
                    score += LOCATION_IN_NAME_BOOST * TextTokens.overlapRatio(query.locationTokens(), ownTargetTokens);
                }
            } else if (fitsSpeakerLocation) {
                // Scored like a spoken location to meet the same threshold as when the room is named
                score += LOCATION_BOOST;
            }
            if (!query.targetTokens().isEmpty()) {
                score += TARGET_BOOST * TextTokens.overlapRatio(query.targetTokens(), ownTargetTokens);
            }
            if (!query.utteranceTieTokens().isEmpty()) {
                score += UTTERANCE_TIE_BOOST * TextTokens.overlapRatio(query.utteranceTieTokens(), ownTargetTokens);
            }
            if (query.colorValue() && CoreItemFactory.COLOR.equals(ItemUtil.getMainItemType(item.getType()))) {
                score += COLOR_BOOST;
            }
            if (query.allScope() && ItemSupport.isAggregatingGroup(item)) {
                score += AGGREGATING_GROUP_BOOST;
            }
            int pointPreference = pointPreference(intent, item);
            score += POINT_PREFERENCE_BOOST * pointPreference;
            candidates.add(new Candidate(new ScoredItem(item, score, indexed.documentText()), itemWords, targetEvidence,
                    locationEvidence(query.queryTerms(), locationWords), coverage(query.queryTerms(), tokens.names()),
                    fitsSpeakerLocation, pointPreference, throughOption));
        }
        // Skip options of equipment that has its own on/off switch, e.g. a speaker's repeat mode or a light's effect.
        // Keep the option if the request names it, i.e. has a word the switch does not explain, e.g. "repeat". A label
        // repeating the equipment's name, e.g. "Ceiling Light Effect", does not name the option.
        List<Candidate> switches = candidates.stream().filter(candidate -> !candidate.throughOption()).toList();
        candidates.removeIf(candidate -> {
            if (!candidate.throughOption()) {
                return false;
            }
            String equipment = hierarchy.equipmentOf(candidate.scored().item());
            Set<String> unexplainedByOption = Set.copyOf(unexplainedTerms(query.queryTerms(), candidate.itemTokens()));
            return switches.stream().anyMatch(other -> equipment.equals(hierarchy.equipmentOf(other.scored().item()))
                    && unexplainedByOption.containsAll(unexplainedTerms(query.queryTerms(), other.itemTokens())));
        });

        resolveFallbacks(candidates, query.queryTerms());

        candidates.sort(Comparator.comparingDouble((Candidate c) -> c.scored().score()).reversed());
        if (candidates.isEmpty()) {
            return List.of();
        }

        if (intent.isLockAction()) {
            return selectLocks(candidates, query).stream().map(Candidate::scored).toList();
        }

        if (query.allScope()) {
            List<Candidate> matches = resolveAllScopeMatches(withoutReadOnly(candidates, intent));
            if (intent == Intent.QUERY_STATE || intent == Intent.PLAY) {
                // Same check as for a single match below. "How warm are all the planets" is not about the sensors.
                for (Candidate match : matches) {
                    List<String> unexplained = unexplainedTerms(query.queryTerms(), match.itemTokens());
                    if (!unexplained.isEmpty()) {
                        logger.debug("Rejecting '{}' as {} does not explain {}", query.rawUtterance(),
                                match.scored().item().getName(), unexplained);
                        return List.of();
                    }
                }
            }
            return matches.stream().map(Candidate::scored).toList();
        }

        List<Candidate> selectable = candidates;
        if (requiredLocation != null) {
            // Without the fallback to other locations, an item explaining only part of the device, e.g. the ceiling
            // light for "the porch light here", would be the only candidate left
            selectable = candidates.stream().filter(Candidate::fitsSpeakerLocation).toList();
            if (selectable.isEmpty()) {
                logger.debug("Rejecting '{}' as no item in the speaker's location fits", query.rawUtterance());
                return List.of();
            }
        } else if (query.locationTokens().isEmpty()) {
            // Items fitting the speaker's location are selected as if it had been named
            List<Candidate> fitting = candidates.stream().filter(Candidate::fitsSpeakerLocation).toList();
            if (!fitting.isEmpty()) {
                selectable = fitting;
            }
        }
        Candidate best = selectLexicallyBest(selectable);
        if (best == null) {
            logger.debug("Rejecting ambiguous match for '{}': {}", query.rawUtterance(),
                    selectable.stream().limit(3).map(c -> c.scored().item().getName()).toList());
            return List.of();
        }
        if (intent == Intent.QUERY_STATE || intent == Intent.PLAY) {
            // Words the item does not explain mean the request is about something else. "How warm is the sun" asks
            // about general knowledge. "Play Taylor Swift in the kitchen" names what to play. A play command cannot
            // carry that.
            List<String> unexplained = unexplainedTerms(query.queryTerms(), best.itemTokens());
            if (!unexplained.isEmpty()) {
                logger.debug("Rejecting '{}' as {} does not explain {}", query.rawUtterance(),
                        best.scored().item().getName(), unexplained);
                return List.of();
            }
        }
        List<ScoredItem> result = new ArrayList<>();
        result.add(best.scored());
        for (Candidate candidate : candidates) {
            if (result.size() >= Math.max(1, topK)) {
                break;
            }
            if (!candidate.equals(best)) {
                result.add(candidate.scored());
            }
        }
        return List.copyOf(result);
    }

    /**
     * @param itemTokens target and location words of the item that the request can match
     * @param fitsSpeakerLocation whether the item is in the speaker's location and explains every device word
     * @param throughOption whether the item is switched or locked through one of its options
     */
    record Candidate(ScoredItem scored, ItemWords.Heard itemTokens, float targetEvidence, float locationEvidence,
            float labelCoverage, boolean fitsSpeakerLocation, int pointPreference, boolean throughOption) {

        /**
         * Compares the lexical evidence. Ties are broken by the speaker's location, then by the point type.
         */
        boolean matchesAtLeastAsWellAs(Candidate other) {
            boolean lexicallyAtLeast = targetEvidence >= other.targetEvidence
                    && locationEvidence >= other.locationEvidence && labelCoverage >= other.labelCoverage;
            boolean lexicallyEqual = targetEvidence == other.targetEvidence
                    && locationEvidence == other.locationEvidence && labelCoverage == other.labelCoverage;
            if (!lexicallyEqual) {
                return lexicallyAtLeast;
            }
            if (fitsSpeakerLocation != other.fitsSpeakerLocation) {
                return fitsSpeakerLocation;
            }
            return pointPreference >= other.pointPreference;
        }

        boolean dominates(Candidate other) {
            return matchesAtLeastAsWellAs(other) && !other.matchesAtLeastAsWellAs(this);
        }
    }

    /**
     * Keeps either the items explaining the request by its own meaning or the ones that need a fallback, e.g. an
     * outdoor sensor or a weather service for "outside". The former are preferred, unless only the latter have the
     * right type of point: the setpoint of a patio heater does not tell how warm it is outside.
     */
    private static void resolveFallbacks(List<Candidate> candidates, List<QueryTerm> queryTerms) {
        if (queryTerms.stream().allMatch(term -> term.fallbacks().isEmpty())) {
            return;
        }
        List<QueryTerm> ownTerms = queryTerms.stream().map(QueryTerm::withoutFallbacks).toList();
        List<Candidate> direct = new ArrayList<>();
        List<Candidate> throughFallback = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (unexplainedTerms(ownTerms, candidate.itemTokens()).isEmpty()) {
                direct.add(candidate);
            } else if (unexplainedTerms(queryTerms, candidate.itemTokens()).isEmpty()) {
                throughFallback.add(candidate);
            }
        }
        if (direct.isEmpty() || throughFallback.isEmpty()) {
            return;
        }
        candidates.removeAll(
                bestPointPreference(direct) >= bestPointPreference(throughFallback) ? throughFallback : direct);
    }

    private static int bestPointPreference(List<Candidate> candidates) {
        return candidates.stream().mapToInt(Candidate::pointPreference).max().orElseThrow();
    }

    /**
     * Starts from the best embedding match and moves to any candidate that matches the utterance words strictly
     * better. Returns {@code null} if another candidate matches at least as well as the selected one: the ranking
     * then only reflects embedding noise and the utterance does not identify a single item.
     */
    private static @Nullable Candidate selectLexicallyBest(List<Candidate> sortedCandidates) {
        Candidate best = sortedCandidates.getFirst();
        for (Candidate candidate : sortedCandidates) {
            if (candidate.dominates(best)) {
                best = candidate;
            }
        }
        for (Candidate candidate : sortedCandidates) {
            if (!candidate.equals(best) && candidate.matchesAtLeastAsWellAs(best)) {
                return null;
            }
        }
        return best;
    }

    /**
     * Returns the utterance words, other than action words, that the item does not explain. The plural and singular
     * forms the tokenizer emits for a word count as one: "temperatures" is explained by a "Temperature" item.
     */
    static List<String> unexplainedTerms(List<QueryTerm> queryTerms, ItemWords.Heard itemTokens) {
        return unexplainedTerms(queryTerms, term -> term.hitsAny(itemTokens));
    }

    private static List<String> unexplainedTerms(List<QueryTerm> queryTerms, Predicate<QueryTerm> explainedByItem) {
        Set<String> explained = new HashSet<>();
        for (QueryTerm term : queryTerms) {
            if (term.actionWord() || explainedByItem.test(term)) {
                explained.add(term.token());
            }
        }
        return queryTerms.stream().map(QueryTerm::token)
                .filter(token -> !explained.contains(token) && !explained.contains(TextTokens.singular(token)))
                .toList();
    }

    /**
     * Selects the locks to operate. This is stricter than for other items, as a wrong door must never be unlocked: the
     * lock must explain the whole request, so that "unlock the car door" does not unlock the only door known. If
     * several locks do, only the speaker's location decides between them. A closer label does not tell which door is
     * meant.
     *
     * @return all matching locks for an "all" request, otherwise a single one, or none
     */
    private List<Candidate> selectLocks(List<Candidate> candidates, SearchQuery query) {
        List<Candidate> locks = candidates.stream().filter(candidate -> explainsLockRequest(query, candidate)).toList();
        if (query.allScope()) {
            // Not limited to the best scores, as that could leave a door unlocked
            return locks;
        }
        List<Candidate> fitting = locks.stream().filter(Candidate::fitsSpeakerLocation).toList();
        List<Candidate> selectable = fitting.isEmpty() ? locks : fitting;
        if (selectable.size() != 1) {
            logger.debug("Rejecting '{}' as it does not identify a single lock: {}", query.rawUtterance(),
                    selectable.stream().limit(3).map(c -> c.scored().item().getName()).toList());
            return List.of();
        }
        return selectable;
    }

    private static boolean explainsLockRequest(SearchQuery query, Candidate candidate) {
        Set<String> words = TextTokens.union(candidate.itemTokens().own(), candidate.itemTokens().fromTags());
        // "door" alone does not explain a word that means "front door", nor one whose synonyms may miss a part of it
        return unexplainedTerms(query.queryTerms(),
                term -> term.hitsExactly(words)
                        || (query.language().hasCompleteSynonyms(term.token()) && term.hitsWholeAlternative(words)))
                .isEmpty() && explainsSingleCharacters(query, candidate.scored().documentText());
    }

    /**
     * Returns {@code true} if the item's text has all single digits and letters of the utterance, e.g. for "door 2".
     * The tokenizer drops them, so {@link #unexplainedTerms} does not notice them.
     */
    private static boolean explainsSingleCharacters(SearchQuery query, String documentText) {
        String utterance = query.rawUtterance();
        return utterance == null || TextTokens.singleCharacters(documentText, null)
                .containsAll(TextTokens.singleCharacters(utterance, query.language()));
    }

    /**
     * Sums how well the utterance words that may name a device or property match the given item tokens.
     */
    static float targetEvidence(List<QueryTerm> queryTerms, ItemWords.Heard itemTokens) {
        float evidence = 0.0f;
        for (QueryTerm term : queryTerms) {
            if (term.names()) {
                evidence += term.match(itemTokens, false);
            }
        }
        return evidence;
    }

    private static float locationEvidence(List<QueryTerm> queryTerms, ItemWords.Heard itemTokens) {
        float evidence = 0.0f;
        for (QueryTerm term : queryTerms) {
            evidence += term.match(itemTokens, true);
        }
        return evidence;
    }

    /**
     * Returns true if the item's location or its own name matches the location in the request. A match on tag names
     * alone needs every word of the requested location to match. Many locations share a tag such as "Room". "Guest
     * room" must not match every room.
     */
    private static boolean namesLocation(List<QueryTerm> locationTerms, ItemWords.Heard itemTokens) {
        if (locationTerms.stream().anyMatch(term -> term.hitsAny(itemTokens.own()))) {
            return true;
        }
        return locationEvidence(locationTerms, itemTokens) > 0.0f
                && unexplainedTerms(locationTerms, itemTokens).isEmpty();
    }

    /**
     * Returns the share of the words of the item's label or synonym that are in the request. The best label or
     * synonym is used. Words of the location are left out.
     */
    static float coverage(List<QueryTerm> queryTerms, List<Set<String>> names) {
        float best = 0.0f;
        for (Set<String> tokens : names) {
            if (!tokens.isEmpty()) {
                long covered = tokens.stream()
                        .filter(token -> queryTerms.stream().anyMatch(term -> term.hitsAny(Set.of(token)))).count();
                best = Math.max(best, (float) covered / tokens.size());
            }
        }
        return best;
    }

    /**
     * Returns {@code true} if the item is locked and unlocked through its options, e.g. "Locked" and "Unlocked", or if
     * it does not take ON or OFF but has an "Off" option, e.g. a thermostat. To be turned on, it needs an "On" option
     * too. A fan mode of "Auto" or "On" is not switched on and off. A status such as "Running State" with an "Off"
     * option is not switched either.
     */
    private static boolean switchesThroughOption(Intent intent, Item item, Locale locale) {
        if ((intent != Intent.TURN_ON && intent != Intent.TURN_OFF && !intent.isLockAction())
                || ItemCapabilities.supports(intent, item) || item.getTags().contains("Status")
                || item.getTags().contains("Measurement")) {
            return false;
        }
        Item effective = ItemSupport.effectiveItem(item);
        if (effective == null || ItemCapabilities.isReadOnly(effective)) {
            return false;
        }
        if (intent.isLockAction()) {
            return CommandMapper.matchLockOption(item, intent, locale) != null;
        }
        return CommandMapper.matchOnOffOption(item, OnOffType.OFF, locale) != null
                && (intent == Intent.TURN_OFF || CommandMapper.matchOnOffOption(item, OnOffType.ON, locale) != null);
    }

    static boolean isColorTemperature(Item item, LanguageSupport language) {
        String label = item.getLabel();
        return item.getTags().contains("ColorTemperature") || (label != null && language.namesColorTemperature(label));
    }

    private static int pointPreference(Intent intent, Item item) {
        Set<String> tags = item.getTags();
        if (intent == Intent.QUERY_STATE) {
            return tags.contains("Measurement") || tags.contains("Status") ? 1 : 0;
        }
        if (tags.contains("Setpoint") || tags.contains("Control")) {
            return 1;
        }
        return tags.contains("Measurement") ? -1 : 0;
    }

    /**
     * Leaves items that may not be commanded out of an "all" request, as a single one of them would decline the whole
     * request. A group that a read-only member makes read-only is thus replaced by its other matching members. If no
     * candidate may be commanded, all are kept for the request to be declined as read-only.
     */
    private List<Candidate> withoutReadOnly(List<Candidate> sortedCandidates, Intent intent) {
        if (intent == Intent.QUERY_STATE) {
            return sortedCandidates;
        }
        List<Candidate> commandable = sortedCandidates.stream()
                .filter(candidate -> writable.test(candidate.scored().item())).toList();
        return commandable.isEmpty() ? sortedCandidates : commandable;
    }

    /**
     * Selects the items an "all" request applies to: all candidates scoring close to the best item. Of these, members
     * of a matched group with a group function are left out, as the group stands for them. The group is thus selected
     * on
     * its own only if it contains all other matches, e.g. not "Kitchen Lights" for "all lights" if there are lights in
     * other rooms. A common parent group that does not match itself is never used, as it may contain more items, e.g.
     * all lights of the house for "all kitchen lights".
     */
    private static List<Candidate> resolveAllScopeMatches(List<Candidate> sortedCandidates) {
        // A group often scores higher than the items, as its label names them in the plural like the request does.
        // So the items are compared with the best of them, not with the group.
        Candidate best = sortedCandidates.stream()
                .filter(candidate -> !ItemSupport.isAggregatingGroup(candidate.scored().item())).findFirst()
                .orElseGet(sortedCandidates::getFirst);
        float cutoff = best.scored().score() - ALL_SCOPE_SIMILARITY_MARGIN;
        List<Candidate> matches = new ArrayList<>();
        for (Candidate candidate : sortedCandidates) {
            if (candidate.scored().score() < cutoff) {
                break;
            }
            if (matches.stream().noneMatch(match -> aggregates(match, candidate))) {
                matches.removeIf(match -> aggregates(candidate, match));
                matches.add(candidate);
            }
        }
        return matches;
    }

    /**
     * Returns {@code true} if the first candidate is a group with a group function that contains the second one,
     * directly or through other groups.
     */
    private static boolean aggregates(Candidate group, Candidate member) {
        Item memberItem = member.scored().item();
        return group.scored().item() instanceof GroupItem groupItem && ItemSupport.isAggregatingGroup(groupItem)
                && !groupItem.getMembers(item -> item.getName().equals(memberItem.getName())).isEmpty();
    }

    /**
     * Returns the words of the locations the given location is in, e.g. "ground floor" for a living room. Such words
     * name other rooms too. Words of the location's own names are left out.
     */
    Set<String> outerLocationTokens(String location, Locale locale) {
        Item group = itemRegistry.get(location);
        if (group == null) {
            return Set.of();
        }
        Set<String> tokens = new HashSet<>();
        names.allNamesOf(hierarchy.outerLocations(group), locale)
                .forEach(name -> TextTokens.tokenizeInto(null, name, tokens));
        Set<String> ownTokens = new HashSet<>();
        names.allNamesOf(List.of(group), locale).forEach(name -> TextTokens.tokenizeInto(null, name, ownTokens));
        tokens.removeAll(ownTokens);
        return tokens;
    }

    /**
     * Returns the cosine similarity of two embeddings, which is their dot product since embeddings are L2-normalized.
     */
    private static float dotProduct(float[] a, float[] b) {
        int len = Math.min(a.length, b.length);
        double sum = 0.0;
        for (int i = 0; i < len; i++) {
            sum += (double) a[i] * b[i];
        }
        return (float) sum;
    }
}
