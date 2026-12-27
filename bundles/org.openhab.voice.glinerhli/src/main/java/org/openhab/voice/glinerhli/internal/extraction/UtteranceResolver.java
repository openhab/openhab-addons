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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.GlinerOnnxModel.ClassificationScore;
import org.openhab.voice.glinerhli.internal.extraction.GlinerPromptBuilder.WordSpan;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves the {@link ParsedUtterance} from the GLiNER outputs with deterministic language rules: recovers command
 * values the entity extractor missed, detects all-scope quantifiers, and resolves the intent from keywords when the
 * classifier is absent, not confident, or contradicted by an explicit keyword. Utterances that name an action but are
 * not a command to execute right away, e.g. negated ones or statements, get no intent.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class UtteranceResolver {

    private static final float FALLBACK_CONFIDENCE = 0.80f;
    private static final int MAX_OPTION_VALUE_WORDS = 2;

    private record TargetSlots(@Nullable String device, @Nullable String value) {
    }

    private record ScoredIntent(@Nullable Intent intent, float score) {
    }

    private final Logger logger = LoggerFactory.getLogger(UtteranceResolver.class);
    private final boolean dualHeadMode;

    /**
     * @param dualHeadMode whether the classifier head is in use
     */
    UtteranceResolver(boolean dualHeadMode) {
        this.dualHeadMode = dualHeadMode;
    }

    /**
     * @param locale active user locale
     * @param text raw user utterance
     * @param words the words of the utterance
     * @param slots the extracted entity slots
     * @param classified the intent of the classifier head, or {@code null} if there is none
     * @param confidenceThreshold minimum classifier score before falling back to deterministic keyword matching
     */
    ParsedUtterance resolve(Locale locale, String text, List<WordSpan> words, Map<EntityType, String> slots,
            @Nullable ClassificationScore classified, float confidenceThreshold) {
        LanguageSupport language = LanguageRegistry.forLocale(locale);
        String location = slots.get(EntityType.LOCATION);
        String value = slots.get(EntityType.COMMAND_VALUE);
        String quantifier = slots.get(EntityType.QUANTIFIER);
        String actionPhrase = slots.get(EntityType.ACTION_PHRASE);
        boolean valueIsAll = isAllQuantifier(locale, value);
        if (valueIsAll) {
            value = null;
        }
        boolean isAllScope = isAllQuantifier(locale, quantifier) || valueIsAll || containsAllQuantifier(locale, words);

        Intent intent = null;
        float intentScore = 0.0f;
        // The classifier labels most declarative statements (e.g. "it is too dark in the kitchen") as state queries,
        // so only trust that label for utterances phrased as a question
        if (classified != null && (classified.intent() != Intent.QUERY_STATE || language.isQuestion(text))) {
            intent = classified.intent();
            intentScore = classified.score();
        }

        TargetSlots target = new TargetSlots(slots.get(EntityType.DEVICE_OR_PROPERTY), value);
        if (value == null && language.hasAbsoluteTargetPreposition(actionPhrase, text)) {
            target = recoverValue(locale, text, actionPhrase, intent, target);
        }
        ScoredIntent resolved = resolveIntent(locale, text, actionPhrase, target.value(),
                new ScoredIntent(intent, intentScore), confidenceThreshold);
        intent = resolved.intent();
        intentScore = resolved.score();

        // Conversely, questions such as "what is the electricity tariff" or "how loud is the speaker" are
        // sometimes labeled as commands or classified with low confidence, but asking for information is a state query
        if (language.asksForState(text)) {
            intent = Intent.QUERY_STATE;
            intentScore = Math.max(intentScore, confidenceThreshold);
        } else if (intent != null && intent != Intent.QUERY_STATE
                && excludesCommand(language, text, intent, target.value())) {
            logger.debug("Ignoring intent '{}' as the utterance is not a command to execute right away", intent);
            intent = null;
        }
        return new ParsedUtterance(intent, intentScore, target.device(), location, target.value(), isAllScope);
    }

    /**
     * Checks for words that keep the utterance from being executed. A duration that is the value to set does not defer
     * or limit the command, e.g. in "set the timer for 30 minutes".
     */
    private static boolean excludesCommand(LanguageSupport language, String text, Intent intent,
            @Nullable String value) {
        if (intent == Intent.SET_VALUE && value != null && !language.excludesCommand(value)) {
            String masked = text.replaceAll("(?U)\\b" + Pattern.quote(value) + "\\b", "x");
            // Not if the text names another action, e.g. "turn on the heater for 30 minutes"
            if (language.resolveFallbackIntent(null, "x", masked) == Intent.SET_VALUE) {
                return language.excludesCommand(masked);
            }
        }
        return language.excludesCommand(text);
    }

    /**
     * Recovers the value of a request with an absolute target preposition that the entity extractor missed.
     *
     * @param intent the trusted classified intent, or {@code null}
     * @param slots the extracted device, and no value
     */
    private static TargetSlots recoverValue(Locale locale, String text, @Nullable String actionPhrase,
            @Nullable Intent intent, TargetSlots slots) {
        LanguageSupport language = LanguageRegistry.forLocale(locale);
        String device = slots.device();
        String value = language.extractAbsoluteTargetNumber(text);
        boolean relative = intent == Intent.INCREASE || intent == Intent.DECREASE;
        if (value == null && (intent == Intent.SET_VALUE || relative
                || resolveFallbackIntent(locale, actionPhrase, null, text) == Intent.SET_VALUE)) {
            String tail = language.extractAbsoluteTargetValue(text);
            // A relative change only has a target if a number follows the preposition, e.g. "to fifty percent".
            // Otherwise the preposition introduces something else, e.g. a place.
            if (tail != null && (!relative || startsWithNumberWord(language, tail))) {
                value = tail;
                if (value.equalsIgnoreCase(device)) {
                    device = null;
                }
            }
        }
        if (value == null) {
            // Recover a value the entity extractor missed: a color name, or a short option label after a set verb
            // ("set the input to TV"); longer tails are rather a location, as in German the preposition of a
            // target value also introduces locations
            String target = language.extractAbsoluteTargetValue(text);
            if (target != null && (language.parseColor(target) != null || (isShortOptionValue(locale, target)
                    && resolveFallbackIntent(locale, actionPhrase, target, text) == Intent.SET_VALUE))) {
                value = target;
            }
        }
        return new TargetSlots(device, value);
    }

    /**
     * Falls back to the keyword intent if the classifier is not in use or not confident, and otherwise corrects the
     * classified intent with the keyword rules. Locking and unlocking always need a keyword: "garage door lock" names
     * no action, and the classifier alone is not reliable enough to operate a lock.
     */
    private ScoredIntent resolveIntent(Locale locale, String text, @Nullable String actionPhrase,
            @Nullable String value, ScoredIntent classified, float confidenceThreshold) {
        Intent intent = classified.intent();
        float intentScore = classified.score();
        if (!dualHeadMode || intent == null || intentScore < confidenceThreshold) {
            Intent fallbackIntent = resolveFallbackIntent(locale, actionPhrase, value, text);
            if (fallbackIntent != null) {
                logger.debug("Resolved intent '{}' via {} fallback (action='{}', value='{}')", fallbackIntent,
                        locale.getLanguage(), actionPhrase, value);
                return new ScoredIntent(fallbackIntent,
                        Math.max(intentScore, Math.max(confidenceThreshold, FALLBACK_CONFIDENCE)));
            }
        } else if ((intent == Intent.INCREASE || intent == Intent.DECREASE) && value != null && !value.isBlank()
                && LanguageRegistry.forLocale(locale).hasAbsoluteTargetPreposition(actionPhrase, text)) {
            return new ScoredIntent(Intent.SET_VALUE, intentScore);
        } else {
            Intent deterministic = resolveFallbackIntent(locale, actionPhrase, value, text);
            if (deterministic == null && intent.isLockAction()) {
                logger.debug("Ignoring classified intent '{}' as no keyword confirms it", intent);
                return new ScoredIntent(null, intentScore);
            }
            if (deterministic != null && contradictsKeyword(intent, deterministic)) {
                logger.debug("Overriding classified intent '{}' with keyword intent '{}'", intent, deterministic);
                return new ScoredIntent(deterministic, intentScore);
            }
        }
        return classified;
    }

    /**
     * Returns {@code true} if an explicit action keyword of the utterance contradicts the classified intent: the
     * classifier sometimes picks the opposite action (e.g. "on" for "switch the light off") or another action for an
     * explicit on/off request (e.g. "close" for "switch the lock on", "increase" for "switch all lights off").
     * The keyword resolver only yields on/off when no other action keyword is present; set value requests are exempt,
     * as the on keyword may also be a preposition there (e.g. "on" in English, "an" in German).
     * <p>
     * A lock or unlock keyword always wins, so that such a request is never mistaken for another action. Conversely,
     * any other action keyword wins over a classified lock or unlock, e.g. "close the front door".
     */
    static boolean contradictsKeyword(Intent classified, Intent keyword) {
        boolean onOffKeyword = keyword == Intent.TURN_ON || keyword == Intent.TURN_OFF;
        if (classified != keyword && (classified.isLockAction() || keyword.isLockAction())) {
            return true;
        }
        return classified.opposite() == keyword || (onOffKeyword && classified != keyword
                && classified != Intent.SET_VALUE && classified != Intent.QUERY_STATE);
    }

    static @Nullable Intent resolveFallbackIntent(Locale locale, @Nullable String actionPhrase,
            @Nullable String commandValue, String utterance) {
        return LanguageRegistry.forLocale(locale).resolveFallbackIntent(actionPhrase, commandValue, utterance);
    }

    static boolean isAllQuantifier(Locale locale, @Nullable String quantifier) {
        return LanguageRegistry.forLocale(locale).isAllQuantifier(quantifier);
    }

    private static boolean isShortOptionValue(Locale locale, String value) {
        List<WordSpan> valueWords = GlinerPromptBuilder.splitWords(value);
        return valueWords.size() <= MAX_OPTION_VALUE_WORDS && valueWords.stream()
                .noneMatch(word -> LanguageRegistry.forLocale(locale).isActionWord(word.lowerText()));
    }

    private static boolean containsAllQuantifier(Locale locale, List<WordSpan> words) {
        for (WordSpan word : words) {
            String clean = GlinerPromptBuilder.stripTrailingPunctuation(word.lowerText());
            if (LanguageRegistry.forLocale(locale).isAllQuantifier(clean)) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWithNumberWord(LanguageSupport language, String text) {
        List<WordSpan> textWords = GlinerPromptBuilder.splitWords(text);
        return !textWords.isEmpty() && language
                .isNumberWord(GlinerPromptBuilder.stripTrailingPunctuation(textWords.getFirst().lowerText()));
    }
}
