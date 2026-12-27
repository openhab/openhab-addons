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

import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.HSBType;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.ShortCommand;
import org.openhab.voice.glinerhli.internal.item.ValueParser;

/**
 * Keyword-pattern based {@link LanguageSupport} implementation; subclasses only supply their keyword patterns and
 * vocabularies.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public abstract class AbstractPatternLanguageSupport implements LanguageSupport {

    /** Intents resolved from action keywords, in {@link Intent} ordinal (i.e. fallback priority) order. */
    private static final Set<Intent> ACTION_INTENTS = EnumSet
            .complementOf(EnumSet.of(Intent.QUERY_STATE, Intent.SET_VALUE));
    // Linear time RegExes
    private static final Pattern NUMERIC_VALUE_PATTERN = Pattern.compile("\\d");
    private static final Pattern NEXT_WORD = Pattern.compile("\\s*(\\p{L}+)");
    private static final Pattern PREPOSITION_TARGET_TAIL = Pattern.compile("^([^?!.,;:]+?)[?!.,;:]*$");
    private static final Pattern PERCENTAGE = Pattern.compile("\\d{1,3} ?%");
    private static final int MIN_COMPOUND_PART_LENGTH = 4;

    private final Locale locale;
    private final Map<Intent, Pattern> intentKeywords;
    private final Pattern allScopeKeywords;
    private final Pattern questionStart;
    private final Pattern absoluteTargetPreposition;
    private final Pattern relativeComparative;
    private final Map<String, HSBType> colors;
    private final Pattern numberWithUnit;
    private final List<Pattern> actionWordPatterns;
    private final Map<String, Pattern> speakerRoomPhrases;

    /**
     * @param intentKeywords keywords per {@link Intent}; {@link Intent#QUERY_STATE} holds query words and
     *            {@link Intent#SET_VALUE} holds set verbs
     * @param allScopeKeywords quantifiers denoting an all/every scope
     * @param questionStart utterance prefix marking a question, e.g. a leading auxiliary verb
     * @param absoluteTargetPreposition preposition introducing an absolute target value (e.g. "to")
     * @param relativeComparative cues for a relative change (e.g. "brighter", "by")
     * @param colors lowercase color names
     * @param spokenUnits unit symbols by the RegEx of their words
     * @param speakerRoomPhrases lowercase location phrases that mean the room the speaker is in, e.g. "this room"
     */
    protected AbstractPatternLanguageSupport(Locale locale, Map<Intent, Pattern> intentKeywords,
            Pattern allScopeKeywords, Pattern questionStart, Pattern absoluteTargetPreposition,
            Pattern relativeComparative, Map<String, HSBType> colors, Map<String, String> spokenUnits,
            Set<String> speakerRoomPhrases) {
        if (!intentKeywords.keySet().containsAll(EnumSet.allOf(Intent.class))) {
            throw new IllegalArgumentException("Keywords missing for intents of " + locale);
        }
        this.locale = locale;
        this.intentKeywords = new EnumMap<>(intentKeywords);
        this.allScopeKeywords = allScopeKeywords;
        this.questionStart = questionStart;
        this.absoluteTargetPreposition = absoluteTargetPreposition;
        this.relativeComparative = relativeComparative;
        this.colors = colors;
        String units = Stream.concat(spokenUnits.keySet().stream(), spokenUnits.values().stream())
                .collect(Collectors.joining("|"));
        this.numberWithUnit = Pattern.compile("(?iu)-?\\d+(?:[.,]\\d+)?(?:\\s*(?<unit>%|°\\s*[CF]|[CF]|prozent|percent"
                + "|(?:(?:degrees?|grad)\\s+)?(?:" + units + ")|degrees?|grad)(?!\\p{L}))?");
        this.actionWordPatterns = Stream.concat(intentKeywords.values().stream(),
                Stream.of(allScopeKeywords, absoluteTargetPreposition, relativeComparative)).toList();
        this.speakerRoomPhrases = speakerRoomPhrases.stream()
                .collect(Collectors.toUnmodifiableMap(phrase -> phrase, AbstractPatternLanguageSupport::wholeWords));
    }

    /**
     * Compiles case-insensitive whole-word alternatives, e.g. {@code keywords("on|turn\\s+on")}. Words are Unicode
     * words: by default, {@code \b} and {@code \w} only know ASCII letters, so that a word would end at an umlaut.
     */
    protected static Pattern keywords(String alternatives) {
        return Pattern.compile("(?iuU)(^|\\b)(" + alternatives + ")(\\b|$)");
    }

    @Override
    public Locale locale() {
        return locale;
    }

    /**
     * Optional mapping from lowercase words in this language to alternative canonical/English phrases used for
     * cross-lingual metadata matching during Stage 2 retrieval. Each alternative may consist of several space-separated
     * words that are all required, e.g. "living room".
     */
    protected Map<String, Set<String>> semanticTokenSynonyms() {
        return Map.of();
    }

    /**
     * Optional mapping from lowercase words to the phrases of {@link #fallbackSynonyms}, in the format of
     * {@link #semanticTokenSynonyms()}.
     */
    protected Map<String, Set<String>> fallbackTokenSynonyms() {
        return Map.of();
    }

    /**
     * Optional mapping from lowercase property adjectives (e.g. {@code warm}, {@code humid}) to the phrases of the
     * property they ask about. Only applied to state queries: in commands or statements such adjectives describe a
     * condition ("it is too warm") rather than name a target, and grounding on them could pick the wrong direction.
     */
    protected Map<String, Set<String>> queryPropertySynonyms() {
        return Map.of();
    }

    /**
     * Optional lowercase stop words filtered from query tokens during Stage 2 lexical matching.
     */
    protected Set<String> queryStopWords() {
        return Set.of();
    }

    /**
     * Words that keep an utterance from being a command to execute right away: negations, exceptions, times,
     * conditions, and the verbs of statements, e.g. "is". See {@link #excludesCommand}.
     */
    protected abstract Pattern commandExclusions();

    /**
     * Linking elements that may join the parts of compound nouns, tried in order when resolving the qualifier of a
     * compound. Defaults to direct concatenation only.
     */
    protected List<String> compoundLinkingElements() {
        return List.of("");
    }

    /**
     * Optional short commands by their lowercase words, e.g. "lights off".
     */
    protected Map<String, ShortCommand> shortCommands() {
        return Map.of();
    }

    /**
     * Optional short commands that are followed by a percentage, by their lowercase words, e.g. "lights" for "lights
     * 30%".
     */
    protected Map<String, ShortCommand> valueShortCommands() {
        return Map.of();
    }

    /**
     * Optional lowercase words such as "please" that are ignored when matching short commands.
     */
    protected Set<String> politeWords() {
        return Set.of();
    }

    /**
     * Optional lowercase words such as "so" or "okay" that are ignored at the start of short commands. Speech
     * recognition often adds them.
     */
    protected Set<String> fillerWords() {
        return Set.of();
    }

    /**
     * Optional words that are no unit after a number, although they are unit symbols as well. Case-sensitive, as "A" is
     * a unit. Stop words are never units.
     */
    protected Set<String> nonUnitWords() {
        return Set.of();
    }

    /**
     * Optional open and close command patterns, e.g. "close the blinds", with the groups "device" and "open" or
     * "close".
     */
    protected List<Pattern> openCloseCommands() {
        return List.of();
    }

    /**
     * Replaces unit words that follow a number with their symbols, e.g. "30 minutes" with "30 min". Words are tried in
     * the order of the map.
     *
     * @param units unit symbols by the RegEx of their words
     */
    protected static String withUnitSymbols(String value, Map<String, String> units) {
        String result = value;
        for (Map.Entry<String, String> unit : units.entrySet()) {
            result = result.replaceAll("(?iu)(?<=\\d)\\s*(?:" + unit.getKey() + ")\\b",
                    Matcher.quoteReplacement(" " + unit.getValue()));
        }
        return result;
    }

    /**
     * Appends a decimal point and the digits that the words spell, e.g. ".25" for "two five".
     *
     * @param smallNumbers the number words by their value, starting with zero
     * @return {@code false} if there is no word, or one that is not a digit
     */
    protected static boolean appendDecimals(StringBuilder digits, List<String> words, List<String> smallNumbers) {
        if (words.isEmpty()) {
            return false;
        }
        digits.append('.');
        for (String word : words) {
            int digit = smallNumbers.indexOf(word);
            if (digit < 0 || digit > 9) {
                return false;
            }
            digits.append(digit);
        }
        return true;
    }

    @Override
    public String withoutRepetitionAdverbs(String utterance) {
        return utterance;
    }

    @Override
    public boolean isAllQuantifier(@Nullable String quantifier) {
        return quantifier != null && allScopeKeywords.matcher(quantifier.trim()).find();
    }

    @Override
    public boolean isQuestion(String utterance) {
        return utterance.trim().endsWith("?") || asksForState(utterance);
    }

    @Override
    public boolean asksForState(String utterance) {
        String trimmed = utterance.trim();
        return matches(Intent.QUERY_STATE, trimmed) || questionStart.matcher(trimmed).find();
    }

    @Override
    public boolean excludesCommand(String utterance) {
        return commandExclusions().matcher(utterance).find();
    }

    @Override
    public boolean isActionWord(String token) {
        return actionWordPatterns.stream().anyMatch(pattern -> pattern.matcher(token).matches());
    }

    @Override
    public boolean isNameLetter(String letter, @Nullable String nextWord) {
        return true;
    }

    @Override
    public boolean isQueryStopWord(String word) {
        return queryStopWords().contains(word);
    }

    @Override
    public boolean namesSpeakerRoom(String location, String utterance) {
        String slot = singleSpacedLowerCase(location);
        if (slot.isEmpty()) {
            return false;
        }
        Pattern slotWords = wholeWords(slot);
        String text = singleSpacedLowerCase(utterance);
        return speakerRoomPhrases.entrySet().stream().anyMatch(
                phrase -> slotWords.matcher(phrase.getKey()).find() && phrase.getValue().matcher(text).find());
    }

    @Override
    public boolean mentionsSpeakerRoom(String utterance) {
        String text = singleSpacedLowerCase(utterance);
        return speakerRoomPhrases.values().stream().anyMatch(phrase -> phrase.matcher(text).find());
    }

    private String singleSpacedLowerCase(String text) {
        return text.trim().toLowerCase(locale).replaceAll("\\s+", " ");
    }

    private static Pattern wholeWords(String words) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(words) + "(?![\\p{L}\\p{N}])");
    }

    @Override
    public boolean hasAbsoluteTargetPreposition(@Nullable String actionPhrase, String utterance) {
        return (actionPhrase != null && absoluteTargetPreposition.matcher(actionPhrase).find())
                || absoluteTargetPreposition.matcher(utterance).find();
    }

    @Override
    public @Nullable String extractAbsoluteTargetValue(String utterance) {
        String trimmed = utterance.trim();
        Matcher matcher = absoluteTargetPreposition.matcher(trimmed);
        while (matcher.find()) {
            int end = matcher.end();
            if (end < trimmed.length() && Character.isWhitespace(trimmed.charAt(end))) {
                Matcher candidateMatcher = PREPOSITION_TARGET_TAIL.matcher(trimmed.substring(end).trim());
                if (candidateMatcher.matches() && !candidateMatcher.group(1).isBlank()) {
                    return candidateMatcher.group(1).trim();
                }
            }
        }
        return null;
    }

    @Override
    public @Nullable String extractAbsoluteTargetNumber(String utterance) {
        Matcher preposition = absoluteTargetPreposition.matcher(utterance);
        Matcher number = numberWithUnit.matcher(utterance);
        String last = null;
        while (preposition.find()) {
            int start = preposition.end();
            while (start < utterance.length() && Character.isWhitespace(utterance.charAt(start))) {
                start++;
            }
            if (start > preposition.end() && number.region(start, utterance.length()).lookingAt()) {
                last = number.group("unit") != null ? number.group()
                        : number.group() + followingUnit(utterance, number.end());
            }
        }
        return last;
    }

    /**
     * Returns the unit symbol at the position with a leading space, e.g. " cm", or an empty string if there is none.
     * Dropping the unit would change the value. Words such as "in" are no unit, although they are symbols as well.
     */
    private String followingUnit(String utterance, int position) {
        Matcher word = NEXT_WORD.matcher(utterance).region(position, utterance.length());
        if (!word.lookingAt() || nonUnitWords().contains(word.group(1))
                || isQueryStopWord(word.group(1).toLowerCase(locale))) {
            return "";
        }
        return ValueParser.parseQuantity("1 " + word.group(1)) != null ? " " + word.group(1) : "";
    }

    @Override
    public @Nullable Intent resolveFallbackIntent(@Nullable String actionPhrase, @Nullable String commandValue,
            String utterance) {
        String fullText = utterance.trim();
        String primary = actionPhrase != null && !actionPhrase.isBlank() ? actionPhrase.trim() : fullText;
        boolean hasValue = commandValue != null && !commandValue.isBlank();
        boolean hasNumericValue = commandValue != null && NUMERIC_VALUE_PATTERN.matcher(commandValue).find();

        if (inEither(Intent.QUERY_STATE, primary, fullText)) {
            return Intent.QUERY_STATE;
        }
        // A lock phrase may contain keywords of other actions, and a number in it names a door instead of a value. The
        // action phrase may be only a part of it.
        if (matches(Intent.LOCK, fullText)) {
            return Intent.LOCK;
        }
        if (matches(Intent.UNLOCK, fullText)) {
            return Intent.UNLOCK;
        }
        boolean hasAbsolutePreposition = inEither(absoluteTargetPreposition, primary, fullText)
                && (!hasNumericValue || extractAbsoluteTargetNumber(fullText) != null);
        if (hasNumericValue && (hasAbsolutePreposition || !inEither(relativeComparative, primary, fullText))) {
            return Intent.SET_VALUE;
        }
        boolean hasSetVerb = inEither(Intent.SET_VALUE, primary, fullText);
        // "Stell die Lampe auf blau": an extracted value after a set verb and target preposition is set, although the
        // preposition "auf" is also an open keyword
        if (hasValue && hasAbsolutePreposition && hasSetVerb) {
            return Intent.SET_VALUE;
        }
        Intent action = matchActionKeywords(primary);
        if (action != null) {
            return action;
        }
        if (!hasNumericValue && (hasValue || absoluteTargetPreposition.matcher(fullText).find()) && hasSetVerb) {
            return Intent.SET_VALUE;
        }
        if (!primary.equals(fullText)) {
            action = matchActionKeywords(fullText);
            if (action != null) {
                return action;
            }
        }
        return hasValue ? Intent.SET_VALUE : null;
    }

    @Override
    public @Nullable HSBType parseColor(String colorName) {
        return colors.get(colorName.trim().toLowerCase(Locale.ROOT));
    }

    @Override
    public Set<List<String>> synonyms(String word, boolean stateQuery) {
        Set<List<String>> phrases = new LinkedHashSet<>();
        addSynonyms(word, semanticTokenSynonyms(), phrases);
        if (stateQuery) {
            addSynonyms(word, queryPropertySynonyms(), phrases);
        }
        return phrases;
    }

    @Override
    public Set<List<String>> fallbackSynonyms(String word) {
        return fallbackTokenSynonyms().getOrDefault(word, Set.of()).stream().map(phrase -> List.of(phrase.split(" ")))
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public boolean hasCompleteSynonyms(String word) {
        // The synonyms of an unlisted word are those of its parts
        return semanticTokenSynonyms().containsKey(word) || synonyms(word, false).isEmpty();
    }

    @Override
    public Set<String> expandSemanticTokens(Set<String> words) {
        Set<String> expanded = new HashSet<>(words);
        for (String word : words) {
            synonyms(word, false).forEach(expanded::addAll);
            // The words of longer phrases, e.g. "station", mean something else on their own
            fallbackSynonyms(word).stream().filter(phrase -> phrase.size() == 1).forEach(expanded::addAll);
        }
        return Set.copyOf(expanded);
    }

    @Override
    public @Nullable ShortCommand shortCommand(String utterance) {
        // "Lights on?" asks whether they are on
        if (isQuestion(utterance)) {
            return null;
        }
        String words = shortCommandWords(utterance);
        ShortCommand command = shortCommands().get(words);
        if (command != null) {
            return command;
        }
        for (Map.Entry<String, ShortCommand> entry : valueShortCommands().entrySet()) {
            if (words.startsWith(entry.getKey() + " ")) {
                String value = normalizeValue(words.substring(entry.getKey().length() + 1));
                if (PERCENTAGE.matcher(value).matches()) {
                    return new ShortCommand(entry.getValue().intent(), entry.getValue().device(), value);
                }
            }
        }
        return null;
    }

    @Override
    public @Nullable ShortCommand openCloseCommand(String utterance) {
        // "Sind die Rollläden zu?" asks whether they are closed
        if (isQuestion(utterance) || excludesCommand(utterance)) {
            return null;
        }
        String words = shortCommandWords(utterance);
        for (Pattern pattern : openCloseCommands()) {
            Matcher matcher = pattern.matcher(words);
            if (matcher.matches()) {
                String device = matcher.group("device");
                return allScopeKeywords.matcher(device).find() ? null
                        : new ShortCommand(matcher.group("open") != null ? Intent.OPEN : Intent.CLOSE, device);
            }
        }
        return null;
    }

    /**
     * Returns the lowercase words without polite words and leading filler words. Digits are kept: "Light 2 off" is
     * not "light off".
     */
    private String shortCommandWords(String utterance) {
        return Arrays.stream(utterance.toLowerCase(locale).split("[^\\p{L}\\p{Nd}%]+"))
                .filter(word -> !word.isEmpty() && !politeWords().contains(word)).dropWhile(fillerWords()::contains)
                .collect(Collectors.joining(" "));
    }

    private void addSynonyms(String word, Map<String, Set<String>> synonyms, Set<List<String>> target) {
        Set<String> direct = synonyms.get(word);
        if (direct != null) {
            direct.forEach(phrase -> target.add(List.of(phrase.split(" "))));
            return;
        }
        // Compound nouns name their head last and may name a qualifier first (e.g. German "Kellerlicht" is a
        // cellar light), so match synonym keys as suffix and the remainder as prefix; short keys are excluded to avoid
        // accidental matches
        synonyms.forEach((key, phrases) -> {
            if (key.length() >= MIN_COMPOUND_PART_LENGTH && word.length() > key.length() && word.endsWith(key)) {
                phrases.forEach(phrase -> target.add(List.of(phrase.split(" "))));
                String prefix = word.substring(0, word.length() - key.length());
                for (String linkingElement : compoundLinkingElements()) {
                    Set<String> prefixPhrases = prefix.length() - linkingElement.length() >= MIN_COMPOUND_PART_LENGTH
                            && prefix.endsWith(linkingElement)
                                    ? synonyms.get(prefix.substring(0, prefix.length() - linkingElement.length()))
                                    : null;
                    if (prefixPhrases != null) {
                        prefixPhrases.forEach(phrase -> target.add(List.of(phrase.split(" "))));
                        break;
                    }
                }
            }
        });
    }

    private boolean matches(Intent intent, String text) {
        // The constructor requires keywords for all intents
        return Objects.requireNonNull(intentKeywords.get(intent)).matcher(text).find();
    }

    private boolean inEither(Intent intent, String primary, String fullText) {
        return matches(intent, primary) || matches(intent, fullText);
    }

    private static boolean inEither(Pattern pattern, String primary, String fullText) {
        return pattern.matcher(primary).find() || pattern.matcher(fullText).find();
    }

    private @Nullable Intent matchActionKeywords(String text) {
        for (Intent intent : ACTION_INTENTS) {
            if (matches(intent, text)) {
                return intent;
            }
        }
        return null;
    }
}
