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

import static java.util.Map.entry;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.ShortCommand;

/**
 * English {@link LanguageSupport} implementation.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class EnglishLanguageSupport extends AbstractPatternLanguageSupport {

    /**
     * Words that name nothing to control, query or play, e.g. "the" or "some".
     */
    private static final Set<String> STOP_WORDS = Set.of("the", "an", "and", "in", "on", "of", "at", "to", "for",
            "from", "is", "are", "was", "were", "be", "been", "do", "does", "did", "has", "have", "can", "could",
            "would", "will", "what", "which", "who", "when", "where", "how", "much", "many", "high", "level", "value",
            "there", "here", "this", "that", "these", "those", "turn", "switch", "set", "dim", "stop", "toggle", "all",
            "every", "both", "state", "status", "playing", "current", "currently", "right", "now", "still", "today",
            "it", "its", "my", "our", "me", "us", "you", "your", "please", "tell", "show", "give", "get", "make",
            "some", "again", "if", "whether", "wonder", "know");

    private static final Set<String> SPEAKER_ROOM_PHRASES = Set.of("here", "in here", "right here", "this room",
            "in this room");

    /**
     * A comma between groups of three digits, as speech-to-text may write "3,500" for 3500. English has no decimal
     * comma, so any other comma in a number is left for the value to be rejected.
     */
    private static final Pattern THOUSANDS_SEPARATOR_PATTERN = Pattern
            .compile("(?<![\\d.,])[1-9]\\d{0,2}(?:,\\d{3})+(?!\\d)");

    private static final Map<String, HSBType> COLORS = Map.ofEntries( //
            Map.entry("red", HSBType.RED), //
            Map.entry("green", HSBType.GREEN), //
            Map.entry("blue", HSBType.BLUE), //
            Map.entry("white", HSBType.WHITE), //
            Map.entry("warm white", new HSBType("36,35,100")), //
            Map.entry("cool white", new HSBType("210,15,100")), //
            Map.entry("daylight", new HSBType("50,5,100")), //
            Map.entry("yellow", HSBType.fromRGB(255, 224, 32)), //
            Map.entry("orange", HSBType.fromRGB(255, 160, 16)), //
            Map.entry("purple", HSBType.fromRGB(128, 0, 128)), //
            Map.entry("pink", HSBType.fromRGB(255, 96, 208)), //
            Map.entry("cyan", HSBType.fromRGB(0, 255, 255)));

    // "Status" asks for a state at the start or end and in "the status of", but not in a name, e.g. "status light"
    private static final String QUERY_STATUS = "^status|status(?=\\s+(?:of|for)\\b|[\\s.!?]*$)";

    // "If" asks for a state after e.g. "tell me" or "I wonder". Elsewhere it names a condition.
    private static final String QUERY_IF = "(?<=\\b(?:me|wonder|know|check|see)\\s{1,2})if";

    private static final String SWITCH_VERB = "(?:turn|switch|put|flip|power)";
    // "On" is also a preposition, e.g. in "reduce the volume on the TV". It is an action
    // - right after a switch verb: "put on the light"
    // - later after a switch verb, unless a place follows or something is turned up or down: "turn the light on"
    // - elsewhere only at the end or before words that name no place: "lights on in the kitchen"
    private static final String ON = SWITCH_VERB + "\\s+on" //
            + "|" + SWITCH_VERB + "\\b(?!.*\\b(?:up|down)\\b).*\\bon"
            + "(?!\\s+(?:(?:the|an?|my|our|your|his|her|their|this|that|these|those|all|every|both)\\b|\\p{L}+['’]s\\b))"
            + "|on(?=\\s*(?:$|[.,;!?])|\\s+(?:in|at|for|and|please|now|again|here|there|upstairs|downstairs|outside|inside|everywhere)\\b)";

    private static final String DURATION = "(?:seconds?|minutes?|hours?|days?)";
    private static final Pattern COMMAND_EXCLUSIONS = keywords( //
            // Negations
            "\\w+n['’]t|dont|not|never"
                    // Exceptions
                    + "|except|excluding|but|besides|without|apart\\s+from|other\\s+than"
                    // Conditions
                    + "|if|unless|when|while|once|until|before|after"
                    // Times, e.g. "in ten minutes", "at 8 pm" or "at 22:00"
                    + "|(?:in|for)\\s+(?:\\S+\\s+){1,3}?" + DURATION
                    + "|at\\s+\\d{1,2}(?::\\d{2})?\\s*(?:am|pm|a\\.m|p\\.m|o['’]?clock)|at\\s+\\d{1,2}[:.]\\d{2}"
                    + "|at\\s+(?:noon|midnight|night|sunrise|sunset)|tomorrow|tonight|later"
                    // Statements
                    + "|is|are|was|were|it['’]s|that['’]s|there['’]s|i['’]m");

    public EnglishLanguageSupport() {
        super(Locale.ENGLISH, Map.ofEntries( //
                entry(Intent.QUERY_STATE,
                        keywords(QUERY_STATUS + "|" + QUERY_IF + "|whether|what|how|check|how\\s+much")), //
                entry(Intent.SET_VALUE, keywords("set|change")), //
                entry(Intent.INCREASE,
                        keywords("increase|brighter|brighten|warmer|hotter|louder|turn\\s+up|raise\\s+temp\\w*")), //
                entry(Intent.DECREASE, keywords("dim\\w*|lower|cooler|colder|darker|quieter|decrease|turn\\s+down")), //
                entry(Intent.TOGGLE, keywords("toggl\\w*")), //
                entry(Intent.STOP, keywords("stopp?\\w*|halt")), //
                entry(Intent.PAUSE, keywords("paus\\w*")), //
                entry(Intent.PLAY, keywords("play|resum\\w*|continue|unpaus\\w*")), //
                entry(Intent.NEXT, keywords("next|skip\\w*")), //
                entry(Intent.PREVIOUS, keywords("prev\\w*")), //
                entry(Intent.OPEN, keywords("open\\w*|raise")), //
                entry(Intent.CLOSE, keywords("clos\\w*|shut")), //
                entry(Intent.TURN_OFF, keywords("off|turn\\s+off|switch\\s+off")), //
                entry(Intent.TURN_ON, keywords(ON + "|start\\w*")), //
                entry(Intent.LOCK, keywords("lock\\s+(?:the|all|every|both|my|our|it|this|that|up)"
                        + "|^(?:(?:please|can|could|would|will|you|so|ok|okay|and)[\\s,]+)*lock\\s+(?!.*\\b(?:on|off|open)\\b)\\p{L}+")), //
                entry(Intent.UNLOCK, keywords("unlock|unlocking"))), //
                keywords("all|every|both"), //
                Pattern.compile(
                        "(?iu)^\\s*(is|are|was|were|does|do|did|has|have|which|who|where|when|why|tell\\s+me|show\\s+me)\\b"), //
                keywords("to"), //
                keywords("brighter|warmer|hotter|louder|cooler|colder|darker|quieter|by"), //
                COLORS, SPOKEN_UNITS, SPEAKER_ROOM_PHRASES);
    }

    private static final List<String> SMALL_NUMBERS = List.of("zero", "one", "two", "three", "four", "five", "six",
            "seven", "eight", "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
            "seventeen", "eighteen", "nineteen");
    private static final List<String> TENS = List.of("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty",
            "ninety");
    // Not converted, e.g. "twenty two and a half". A value with them is rejected rather than cut to "22".
    private static final Set<String> FRACTIONS = Set.of("half", "halves", "quarter", "quarters", "third", "thirds");
    private static final String NUMBER_WORD = "\\b(?:" + String.join("|", SMALL_NUMBERS) + "|" + String.join("|", TENS)
            + "|hundred|thousand|point)\\b";
    // E.g. "a hundred and twenty" or "twenty-one point five". The possessive loop keeps the stack flat on long values.
    private static final Pattern SPELLED_NUMBER = Pattern.compile("(?iu)(?:\\ba\\s+(?=hundred|thousand))?" + NUMBER_WORD
            + "(?:(?:[\\s-]+|\\s+and\\s+)" + NUMBER_WORD + ")*+");

    private static final Map<String, String> SPOKEN_UNITS = spokenUnits();

    private static Map<String, String> spokenUnits() {
        Map<String, String> units = new LinkedHashMap<>();
        units.put("celsius", "°C");
        units.put("fahrenheit", "°F");
        units.put("seconds?", "s");
        units.put("minutes?", "min");
        units.put("hours?", "h");
        units.put("kilowatt\\s*hours?", "kWh");
        units.put("kilowatts?", "kW");
        units.put("watts?", "W");
        return units;
    }

    @Override
    public String normalizeValue(String rawValue) {
        String normalized = SPELLED_NUMBER.matcher(rawValue.trim()).replaceAll(number -> {
            String digits = toDigits(number.group());
            return Matcher.quoteReplacement(digits != null ? digits : number.group());
        });
        normalized = THOUSANDS_SEPARATOR_PATTERN.matcher(normalized)
                .replaceAll(number -> number.group().replace(",", ""));
        normalized = normalized.replaceAll("(?iu)\\bpercent\\b", "%");
        normalized = normalized.replaceAll("(?iu)\\bdegrees?\\s+celsius\\b", "°C");
        normalized = normalized.replaceAll("(?iu)\\bdegrees?\\s+fahrenheit\\b", "°F");
        // A bare "degrees" does not name the scale, so the value is interpreted in the item's unit (°C or °F)
        normalized = normalized.replaceAll("(?iu)\\bdegrees?\\b", "");
        normalized = normalized.replaceAll("(?iu)\\b(?:minus|negative)\\s+(?=\\d)", "-");
        normalized = normalized.replaceAll("\\s+", " ").trim();
        return withUnitSymbols(normalized, SPOKEN_UNITS);
    }

    /**
     * Returns the number the words spell, e.g. "350" for "three hundred fifty", or {@code null} if they do not spell
     * one number, e.g. "twenty thirty".
     */
    private static @Nullable String toDigits(String words) {
        List<String> tokens = Arrays.stream(words.toLowerCase(Locale.ROOT).split("[\\s-]+"))
                .filter(token -> !"a".equals(token) && !"and".equals(token)).toList();
        int point = tokens.indexOf("point");
        List<String> whole = point < 0 ? tokens : tokens.subList(0, point);
        long thousands = 0;
        long rest = 0;
        for (String token : whole) {
            if ("hundred".equals(token)) {
                if (rest >= 100) {
                    return null;
                }
                rest = Math.max(rest, 1) * 100;
            } else if ("thousand".equals(token)) {
                if (thousands > 0) {
                    return null;
                }
                thousands = Math.max(rest, 1) * 1000;
                rest = 0;
            } else {
                int small = SMALL_NUMBERS.indexOf(token);
                int value = small >= 0 ? small : 20 + 10 * TENS.indexOf(token);
                long lastTwoDigits = rest % 100;
                // "twenty one" but not "one two", "twenty fifteen" or "zero five"
                boolean follows = value >= 10 ? lastTwoDigits == 0
                        : lastTwoDigits == 0 || (lastTwoDigits >= 20 && lastTwoDigits % 10 == 0);
                if (!follows || (value == 0 && whole.size() > 1)) {
                    return null;
                }
                rest += value;
            }
        }
        StringBuilder digits = new StringBuilder().append(thousands + rest);
        if (point >= 0 && !appendDecimals(digits, tokens.subList(point + 1, tokens.size()), SMALL_NUMBERS)) {
            return null;
        }
        return digits.toString();
    }

    @Override
    public boolean isNumberWord(String word) {
        String lower = word.toLowerCase(Locale.ROOT);
        return SMALL_NUMBERS.contains(lower) || TENS.contains(lower) || FRACTIONS.contains(lower)
                || "hundred".equals(lower) || "thousand".equals(lower) || "point".equals(lower);
    }

    private static final Map<String, Set<String>> SEMANTIC_SYNONYMS = Map.ofEntries( //
            Map.entry("light", Set.of("light", "lightbulb", "downlight", "lamp")), //
            Map.entry("lamp", Set.of("light", "lamp")), //
            Map.entry("lamps", Set.of("light", "lamp")), //
            Map.entry("bulb", Set.of("light", "lightbulb")), //
            Map.entry("blind", Set.of("shutter", "blinds")), //
            Map.entry("blinds", Set.of("shutter", "blinds")), //
            Map.entry("shade", Set.of("shutter", "blinds")), //
            Map.entry("shades", Set.of("shutter", "blinds")), //
            Map.entry("heater", Set.of("heating")), //
            Map.entry("thermostat", Set.of("temperature", "setpoint")), //
            Map.entry("conditioning", Set.of("ac", "airconditioning")), //
            Map.entry("conditioner", Set.of("ac", "airconditioning")), //
            Map.entry("conditioners", Set.of("ac", "airconditioning")), //
            Map.entry("aircon", Set.of("ac", "airconditioning")), //
            Map.entry("music", Set.of("playback", "player", "speaker", "receiver")), //
            Map.entry("song", Set.of("playback", "player", "speaker", "receiver")), //
            Map.entry("track", Set.of("playback", "player", "speaker", "receiver")), //
            Map.entry("sound", Set.of("volume")), //
            Map.entry("television", Set.of("television", "tv")), //
            Map.entry("locked", Set.of("lock")), //
            Map.entry("outside", Set.of("outdoor")), //
            Map.entry("outdoor", Set.of("outside")), //
            Map.entry("outdoors", Set.of("outdoor", "outside")), //
            Map.entry("unlocked", Set.of("lock")), //
            // Comparatives name the property they change, e.g. "make it warmer" targets a temperature setpoint
            Map.entry("warmer", Set.of("temperature", "setpoint")), //
            Map.entry("hotter", Set.of("temperature", "setpoint")), //
            Map.entry("cooler", Set.of("temperature", "setpoint")), //
            Map.entry("colder", Set.of("temperature", "setpoint")), //
            Map.entry("brighter", Set.of("light")), //
            Map.entry("brighten", Set.of("light")), //
            Map.entry("darker", Set.of("light")), //
            Map.entry("louder", Set.of("volume")), //
            Map.entry("quieter", Set.of("volume")));

    // Outdoor values come from outdoor sensors or, without any, from a weather station or service
    private static final Set<String> WEATHER = Set.of("weather", "weather station", "weather service");
    private static final Map<String, Set<String>> FALLBACK_SYNONYMS = Map.of("outside", WEATHER, "outdoor", WEATHER,
            "outdoors", WEATHER);

    private static final Map<String, Set<String>> QUERY_PROPERTY_SYNONYMS = Map.ofEntries( //
            Map.entry("warm", Set.of("temperature")), //
            Map.entry("hot", Set.of("temperature")), //
            Map.entry("cold", Set.of("temperature")), //
            Map.entry("cool", Set.of("temperature")), //
            Map.entry("humid", Set.of("humidity")), //
            Map.entry("windy", Set.of("wind", "windspeed")), //
            Map.entry("loud", Set.of("volume")));

    private static final Map<String, ShortCommand> SHORT_COMMANDS = Map.ofEntries( //
            Map.entry("lights", new ShortCommand(Intent.TOGGLE, "light")), //
            Map.entry("light", new ShortCommand(Intent.TOGGLE, "light")), //
            Map.entry("lights on", new ShortCommand(Intent.TURN_ON, "light")), //
            Map.entry("light on", new ShortCommand(Intent.TURN_ON, "light")), //
            Map.entry("lights off", new ShortCommand(Intent.TURN_OFF, "light")), //
            Map.entry("light off", new ShortCommand(Intent.TURN_OFF, "light")), //
            Map.entry("brighter", new ShortCommand(Intent.INCREASE, "light")), //
            Map.entry("make it brighter", new ShortCommand(Intent.INCREASE, "light")), //
            Map.entry("darker", new ShortCommand(Intent.DECREASE, "light")), //
            Map.entry("make it darker", new ShortCommand(Intent.DECREASE, "light")), //
            Map.entry("dim the lights", new ShortCommand(Intent.DECREASE, "light")), //
            Map.entry("dim the light", new ShortCommand(Intent.DECREASE, "light")), //
            Map.entry("dim lights", new ShortCommand(Intent.DECREASE, "light")), //
            Map.entry("dim light", new ShortCommand(Intent.DECREASE, "light")), //
            Map.entry("stop", new ShortCommand(Intent.PAUSE, null)), //
            Map.entry("pause", new ShortCommand(Intent.PAUSE, null)), //
            Map.entry("play", new ShortCommand(Intent.PLAY, null)), //
            Map.entry("resume", new ShortCommand(Intent.PLAY, null)), //
            Map.entry("next", new ShortCommand(Intent.NEXT, null)), //
            Map.entry("previous", new ShortCommand(Intent.PREVIOUS, null)), //
            Map.entry("louder", new ShortCommand(Intent.INCREASE, "volume")), //
            Map.entry("quieter", new ShortCommand(Intent.DECREASE, "volume")), //
            Map.entry("volume up", new ShortCommand(Intent.INCREASE, "volume")), //
            Map.entry("volume down", new ShortCommand(Intent.DECREASE, "volume")), //
            Map.entry("turn it up", new ShortCommand(Intent.INCREASE, "volume")), //
            Map.entry("turn it down", new ShortCommand(Intent.DECREASE, "volume")), //
            Map.entry("turn up the volume", new ShortCommand(Intent.INCREASE, "volume")), //
            Map.entry("turn down the volume", new ShortCommand(Intent.DECREASE, "volume")), //
            Map.entry("turn the volume up", new ShortCommand(Intent.INCREASE, "volume")), //
            Map.entry("turn the volume down", new ShortCommand(Intent.DECREASE, "volume")), //
            Map.entry("warmer", new ShortCommand(Intent.INCREASE, "temperature")), //
            Map.entry("make it warmer", new ShortCommand(Intent.INCREASE, "temperature")), //
            Map.entry("cooler", new ShortCommand(Intent.DECREASE, "temperature")), //
            Map.entry("make it cooler", new ShortCommand(Intent.DECREASE, "temperature")));

    private static final Map<String, ShortCommand> VALUE_SHORT_COMMANDS = Map.ofEntries( //
            Map.entry("lights", new ShortCommand(Intent.SET_VALUE, "light")), //
            Map.entry("light", new ShortCommand(Intent.SET_VALUE, "light")), //
            Map.entry("set the lights to", new ShortCommand(Intent.SET_VALUE, "light")), //
            Map.entry("set the light to", new ShortCommand(Intent.SET_VALUE, "light")), //
            Map.entry("set lights to", new ShortCommand(Intent.SET_VALUE, "light")), //
            Map.entry("dim the lights to", new ShortCommand(Intent.SET_VALUE, "light")), //
            Map.entry("dim the light to", new ShortCommand(Intent.SET_VALUE, "light")), //
            Map.entry("dim lights to", new ShortCommand(Intent.SET_VALUE, "light")), //
            Map.entry("volume", new ShortCommand(Intent.SET_VALUE, "volume")), //
            Map.entry("set the volume to", new ShortCommand(Intent.SET_VALUE, "volume")), //
            Map.entry("set volume to", new ShortCommand(Intent.SET_VALUE, "volume")));

    private static final Set<String> POLITE_WORDS = Set.of("please");
    private static final Set<String> FILLER_WORDS = Set.of("so", "ok", "okay", "um", "uh", "and");

    // Speech recognition often adds an ending, e.g. "Closed the blinds"
    private static final List<Pattern> OPEN_CLOSE_COMMANDS = List.of(Pattern.compile(
            "(?:(?<open>open|opens|opened|opening|raise|raises|raised|raising)|(?<close>close|closes|closed|closing|shut|shuts|lower|lowers|lowered|lowering)) "
                    + "(?:the )?(?<device>\\p{L}{2,}(?: \\p{L}{2,})*)"));

    private static final Pattern REPETITION_BACK = Pattern
            .compile("(?iu)(?<!\\b(?:the|in|at|out)\\s)\\bback\\s+(?=(?:on|off|up|down|to)\\b)");

    private static final Pattern COLOR_TEMPERATURE = Pattern.compile("(?iu)colou?r.*temp|temp.*colou?r");
    private static final Pattern TEMPERATURE = Pattern.compile("(?iu)\\btemp");

    @Override
    public String withoutRepetitionAdverbs(String utterance) {
        return REPETITION_BACK.matcher(utterance).replaceAll("");
    }

    @Override
    protected Map<String, Set<String>> semanticTokenSynonyms() {
        return SEMANTIC_SYNONYMS;
    }

    @Override
    protected Map<String, Set<String>> fallbackTokenSynonyms() {
        return FALLBACK_SYNONYMS;
    }

    @Override
    protected Map<String, ShortCommand> shortCommands() {
        return SHORT_COMMANDS;
    }

    @Override
    protected Map<String, ShortCommand> valueShortCommands() {
        return VALUE_SHORT_COMMANDS;
    }

    @Override
    protected Set<String> politeWords() {
        return POLITE_WORDS;
    }

    @Override
    protected Set<String> fillerWords() {
        return FILLER_WORDS;
    }

    @Override
    protected List<Pattern> openCloseCommands() {
        return OPEN_CLOSE_COMMANDS;
    }

    @Override
    public boolean namesColorTemperature(String label) {
        return COLOR_TEMPERATURE.matcher(label).find();
    }

    @Override
    public boolean namesTemperature(String label) {
        return TEMPERATURE.matcher(label).find();
    }

    @Override
    public Set<String> onOffWords(OnOffType state) {
        return state == OnOffType.ON ? Set.of("on") : Set.of("off");
    }

    @Override
    public List<String> lockWords(boolean lock) {
        return lock ? List.of("lock", "locked") : List.of("unlock", "unlocked");
    }

    @Override
    protected Map<String, Set<String>> queryPropertySynonyms() {
        return QUERY_PROPERTY_SYNONYMS;
    }

    @Override
    protected Set<String> queryStopWords() {
        return STOP_WORDS;
    }

    @Override
    public boolean isNameLetter(String letter, @Nullable String nextWord) {
        return switch (letter) {
            case "i" -> false;
            // The article is followed by what it refers to: "a socket", but "socket A in the office" or "socket A off"
            case "a" -> nextWord == null || isQueryStopWord(nextWord) || isActionWord(nextWord);
            default -> true;
        };
    }

    @Override
    protected Set<String> nonUnitWords() {
        // E.g. "5 a bit" or "10 as well"
        return Set.of("a", "as");
    }

    @Override
    protected Pattern commandExclusions() {
        return COMMAND_EXCLUSIONS;
    }
}
