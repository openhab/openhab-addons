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

    /**
     * @param accessible whether the item may be accessed, checked for each candidate as access may change before the
     *            index is updated
     */
    ItemRanker(ItemRegistry itemRegistry, SemanticHierarchy hierarchy, ItemNames names, Predicate<Item> accessible) {
        this.itemRegistry = itemRegistry;
        this.hierarchy = hierarchy;
        this.names = names;
        this.accessible = accessible;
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

        candidates.sort(Comparator.comparingDouble((Candidate c) -> c.scored().score()).reversed());
        if (candidates.isEmpty()) {
            return List.of();
        }

        if (query.allScope()) {
            List<Candidate> matches = resolveAllScopeMatches(candidates);
            if (intent == Intent.QUERY_STATE) {
                // As for a single item, every matched item must explain the whole question, otherwise a general
                // knowledge question such as "how warm are all the planets" would be answered with sensor values
                for (Candidate match : matches) {
                    List<String> unexplained = unexplainedTerms(query.queryTerms(), match.itemTokens());
                    if (!unexplained.isEmpty()) {
                        logger.debug("Rejecting state query '{}' as {} does not explain {}", query.rawUtterance(),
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
        if (intent == Intent.QUERY_STATE) {
            // A state query must be about the item as a whole: in "how much electricity does a power plant produce" or
            // "how warm is the sun", words remain that the item does not explain, so the question is about something
            // else, e.g. general knowledge
            List<String> unexplained = unexplainedTerms(query.queryTerms(), best.itemTokens());
            if (!unexplained.isEmpty()) {
                logger.debug("Rejecting state query '{}' as {} does not explain {}", query.rawUtterance(),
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
     * @param throughOption whether the item is switched on or off through one of its options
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
        Set<String> explained = new HashSet<>();
        for (QueryTerm term : queryTerms) {
            if (term.actionWord() || term.hitsAny(itemTokens)) {
                explained.add(term.token());
            }
        }
        return queryTerms.stream().map(QueryTerm::token)
                .filter(token -> !explained.contains(token) && !explained.contains(TextTokens.singular(token)))
                .toList();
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
     * Returns {@code true} if the item does not take ON or OFF but has an "Off" option, e.g. a thermostat. To be
     * turned on, it needs an "On" option too. A fan mode of "Auto" or "On" is not switched on and off. A status such as
     * "Running State" with an "Off" option is not switched either.
     */
    private static boolean switchesThroughOption(Intent intent, Item item, Locale locale) {
        if ((intent != Intent.TURN_ON && intent != Intent.TURN_OFF) || ItemCapabilities.supports(intent, item)
                || item.getTags().contains("Status") || item.getTags().contains("Measurement")) {
            return false;
        }
        Item effective = ItemSupport.effectiveItem(item);
        return effective != null && !ItemCapabilities.isReadOnly(effective)
                && CommandMapper.matchOnOffOption(item, OnOffType.OFF, locale) != null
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
     * Selects the items an "all" request applies to: a matched group with a group function on its own, otherwise all
     * candidates scoring close to the best one. The matched items are commanded directly rather than through a common
     * parent group, as such a group may contain more items, e.g. all lights of the house for "all kitchen lights".
     */
    private static List<Candidate> resolveAllScopeMatches(List<Candidate> sortedCandidates) {
        Candidate first = sortedCandidates.getFirst();
        if (ItemSupport.isAggregatingGroup(first.scored().item())) {
            return List.of(first);
        }

        float cutoff = first.scored().score() - ALL_SCOPE_SIMILARITY_MARGIN;
        List<Candidate> withinMargin = new ArrayList<>();
        for (Candidate candidate : sortedCandidates) {
            if (candidate.scored().score() < cutoff) {
                break;
            }
            withinMargin.add(candidate);
        }
        return withinMargin;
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
