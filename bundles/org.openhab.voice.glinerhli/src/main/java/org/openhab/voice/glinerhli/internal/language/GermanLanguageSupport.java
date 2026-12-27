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

import java.util.ArrayList;
import java.util.Comparator;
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
 * German {@link LanguageSupport} implementation.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public final class GermanLanguageSupport extends AbstractPatternLanguageSupport {

    private static final Pattern DECIMAL_COMMA_PATTERN = Pattern.compile("(?<=\\d),(?=\\d)");

    /**
     * A dot between groups of three digits, as speech-to-text may write "3.500" for 3500. Decimals are written with a
     * comma. A leading zero is no thousands group, so "0.125" stays a decimal.
     */
    private static final Pattern THOUSANDS_SEPARATOR_PATTERN = Pattern
            .compile("(?<![\\d.,])[1-9]\\d{0,2}(?:\\.\\d{3})+(?!\\d)");

    /** Linking elements ("Fugenlaute") joining compound parts, e.g. "Küche" + "n" + "fenster". */
    private static final List<String> COMPOUND_LINKING_ELEMENTS = List.of("", "s", "n", "en", "es");

    private static final Map<String, HSBType> COLORS = Map.ofEntries( //
            Map.entry("rot", HSBType.RED), //
            Map.entry("grün", HSBType.GREEN), //
            Map.entry("gruen", HSBType.GREEN), //
            Map.entry("blau", HSBType.BLUE), //
            Map.entry("weiß", HSBType.WHITE), //
            Map.entry("weiss", HSBType.WHITE), //
            Map.entry("warmweiß", new HSBType("36,35,100")), //
            Map.entry("warmweiss", new HSBType("36,35,100")), //
            Map.entry("kaltweiß", new HSBType("210,15,100")), //
            Map.entry("kaltweiss", new HSBType("210,15,100")), //
            Map.entry("tageslicht", new HSBType("50,5,100")), //
            Map.entry("gelb", HSBType.fromRGB(255, 224, 32)), //
            Map.entry("orange", HSBType.fromRGB(255, 160, 16)), //
            Map.entry("lila", HSBType.fromRGB(128, 0, 128)), //
            Map.entry("violett", HSBType.fromRGB(128, 0, 128)), //
            Map.entry("rosa", HSBType.fromRGB(255, 96, 208)), //
            Map.entry("türkis", HSBType.fromRGB(0, 255, 255)), //
            Map.entry("tuerkis", HSBType.fromRGB(0, 255, 255)));

    // "Wie" compares in "so hell wie möglich" or "genauso hell wie gestern"
    private static final String QUERY_HOW = "(?<!so\\s{1,2}\\p{L}{1,30}\\s{1,2})wie(?!\\s+(?:möglich|moeglich)\\b)";
    // "Status" asks for a state at the start or end and in "der Status von", but not in a name, e.g. "Status Licht"
    private static final String QUERY_STATUS = "^status|status(?=\\s+(?:von|vom|der|des)\\b|[\\s.!?]*$)";
    // A verb particle such as "auf" is also a preposition, which is followed by a determiner: "auf der Terrasse"
    private static final String NO_PLACE = "(?!\\s+(?:der|die|das|dem|den|des|ein|eine|einem|einen|einer|eines"
            + "|mein\\w*|unser\\w*|dies\\w*|jede\\w*)\\b)";

    private static final String DURATION = "(?:sekunden?|minuten?|stunden?|tag|tagen)";
    private static final Pattern COMMAND_EXCLUSIONS = keywords( //
            // Negations
            "nicht|kein\\w*|nie|niemals"
                    // Exceptions
                    + "|außer|ausser|ausgenommen|ohne|bis\\s+auf"
                    // Conditions
                    + "|wenn|falls|sobald|solange|bevor|nachdem"
                    // Times, e.g. "in zehn Minuten" or "um 8 Uhr". Not "um 5 Grad", nor "Guten Morgen".
                    + "|(?:in|für|fuer|nach)\\s+(?:\\S+\\s+){1,3}?" + DURATION
                    + "|um\\s+\\d{1,2}:\\d{2}|(?:\\d{1,2}|um\\s+\\S+)\\s+uhr|(?<!guten\\s{1,2})morgen|übermorgen|uebermorgen"
                    + "|später|spaeter|nachher|heute\\s+(?:abend|nacht)"
                    // Statements
                    + "|ist|sind|war|waren|bleibt|bleiben");

    public GermanLanguageSupport() {
        super(Locale.GERMAN, Map.ofEntries( //
                entry(Intent.QUERY_STATE, keywords(QUERY_HOW + "|" + QUERY_STATUS + "|ob|welche|welcher|welches")), //
                entry(Intent.SET_VALUE, keywords("stell\\w*|setz\\w*|änder\\w*|aender\\w*|mach\\w*|schalt\\w*")), //
                entry(Intent.INCREASE,
                        keywords("heller|wärmer|waermer|lauter|hoch|hinauf|herauf|höher|hoeher|erhöh\\w*|erhoeh\\w*")), //
                entry(Intent.DECREASE, keywords(
                        "dunkler|kälter|kaelter|kühler|kuehler|leiser|runter|herunter|hinunter|niedriger|verringer\\w*|senk\\w*|dimm\\w*")), //
                entry(Intent.TOGGLE, keywords("umschalt\\w*|wechsel\\w*")), //
                entry(Intent.STOP, keywords("stopp?\\w*|anhalt\\w*|halt")), //
                entry(Intent.PAUSE, keywords("paus\\w*")), //
                entry(Intent.PLAY, keywords("spiel|spiele|abspiel\\w*|fortsetz\\w*|weiterspiel\\w*|wiedergabe")), //
                entry(Intent.NEXT, keywords("nächst\\w*|naechst\\w*|überspring\\w*|ueberspring\\w*|weiter")), //
                entry(Intent.PREVIOUS, keywords("vorherig\\w*|zurück|zurueck")), //
                entry(Intent.OPEN, keywords("öffn\\w*|oeffn\\w*|aufmach\\w*|auf" + NO_PLACE)), //
                entry(Intent.CLOSE, keywords("schließ\\w*|schliess\\w*|zumach\\w*|zu" + NO_PLACE)), //
                entry(Intent.TURN_OFF, keywords("ausschalt\\w*|ausmach\\w*|deaktivier\\w*|aus" + NO_PLACE)), //
                entry(Intent.TURN_ON,
                        keywords("einschalt\\w*|anmach\\w*|aktivier\\w*|(?:ein|an)" + NO_PLACE + "|start\\w*")), //
                entry(Intent.LOCK, keywords(
                        "(?:verriegel|abschließ|abschliess|verschließ|verschliess|absperr|zusperr)\\w*|(?:schließ|schliess|sperr)\\w*\\s.*\\bab[\\s.!?]*$|sperr\\w*\\s.*\\bzu[\\s.!?]*$")), //
                entry(Intent.UNLOCK, keywords(
                        "(?:entriegel|entsperr|aufschließ|aufschliess|aufsperr)\\w*|(?:schließ|schliess|sperr)\\w*\\s.*\\bauf[\\s.!?]*$"))), //
                keywords("alle|allen|alles|sämtliche|saemtliche|beide|beiden|überall|ueberall"), //
                Pattern.compile(
                        "(?iu)^\\s*(ist|sind|war|waren|hat|haben|gibt|läuft|laeuft|was|wer|wo|wann|warum|sag\\s+mir|zeig\\w*)\\b"), //
                keywords("auf"), //
                keywords(
                        "heller|wärmer|waermer|lauter|höher|hoeher|dunkler|kälter|kaelter|kühler|kuehler|leiser|niedriger|um"), //
                COLORS, SPOKEN_UNITS, SPEAKER_ROOM_PHRASES);
    }

    private static final List<String> SMALL_NUMBERS = List.of("null", "eins", "zwei", "drei", "vier", "fünf", "sechs",
            "sieben", "acht", "neun", "zehn", "elf", "zwölf", "dreizehn", "vierzehn", "fünfzehn", "sechzehn",
            "siebzehn", "achtzehn", "neunzehn");
    private static final List<String> UNITS = List.of("ein", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht",
            "neun");
    private static final Map<String, Integer> TENS = Map.of("zwanzig", 20, "dreißig", 30, "dreissig", 30, "vierzig", 40,
            "fünfzig", 50, "sechzig", 60, "siebzig", 70, "achtzig", 80, "neunzig", 90);
    // Not converted, e.g. "zwanzig einhalb". A value with them is rejected rather than cut to "20".
    private static final Set<String> FRACTIONS = Set.of("halb", "halbe", "halben", "halber", "halbes", "einhalb",
            "anderthalb", "viertel", "dreiviertel", "drittel");
    private static final String NUMBER_WORD = numberWordPattern();
    // E.g. "dreihundertfünfzig", "drei hundert fünfzig" or "einundzwanzig komma fünf". Not "\b", which ends a word
    // at "ß".
    private static final Pattern SPELLED_NUMBER = Pattern.compile("(?iu)(?<!\\p{L})" + NUMBER_WORD + "(?:\\s+"
            + NUMBER_WORD + ")*+(?:\\s+komma(?:\\s+" + NUMBER_WORD + ")++)?");

    private static final Map<String, String> SPOKEN_UNITS = spokenUnits();

    private static Map<String, String> spokenUnits() {
        Map<String, String> units = new LinkedHashMap<>();
        units.put("celsius", "°C");
        units.put("fahrenheit", "°F");
        units.put("sekunden?", "s");
        units.put("minuten?", "min");
        units.put("stunden?", "h");
        units.put("kilowattstunden?", "kWh");
        units.put("kilowatt", "kW");
        units.put("watt", "W");
        return units;
    }

    @Override
    public String normalizeValue(String rawValue) {
        String normalized = SPELLED_NUMBER.matcher(rawValue.trim()).replaceAll(number -> {
            String digits = toDigits(number.group());
            return Matcher.quoteReplacement(digits != null ? digits : number.group());
        });
        normalized = THOUSANDS_SEPARATOR_PATTERN.matcher(normalized)
                .replaceAll(number -> number.group().replace(".", ""));
        normalized = DECIMAL_COMMA_PATTERN.matcher(normalized).replaceAll(".");
        normalized = normalized.replaceAll("(?iu)\\bprozent\\b", "%");
        normalized = normalized.replaceAll("(?iu)\\bgrad\\s+celsius\\b", "°C");
        normalized = normalized.replaceAll("(?iu)\\bgrad\\s+fahrenheit\\b", "°F");
        // A bare "Grad" does not name the scale, so the value is interpreted in the item's unit (°C or °F)
        normalized = normalized.replaceAll("(?iu)\\bgrad\\b", "");
        normalized = normalized.replaceAll("(?iu)\\bminus\\s+(?=\\d)", "-");
        normalized = normalized.replaceAll("\\s+", " ").trim();
        return withUnitSymbols(normalized, SPOKEN_UNITS);
    }

    /**
     * Matches a word made of number parts, e.g. "dreihundertfünfzig". The parts are tried longest first and never
     * again in other combinations, e.g. "achtzehn" rather than also "acht" + "zehn". That keeps matching linear and the
     * stack flat on long values.
     */
    private static String numberWordPattern() {
        List<String> parts = new ArrayList<>(SMALL_NUMBERS);
        parts.addAll(TENS.keySet());
        parts.addAll(List.of("ein", "und", "hundert", "tausend"));
        parts.sort(Comparator.comparingInt(String::length).reversed());
        return "(?:" + String.join("|", parts) + ")++(?!\\p{L})";
    }

    /**
     * Returns the number the words spell, e.g. "21.5" for "einundzwanzig komma fünf", or {@code null} if they do not
     * spell one number, e.g. "zwanzig dreißig".
     */
    private static @Nullable String toDigits(String words) {
        String[] parts = words.toLowerCase(Locale.ROOT).split("\\s+komma\\s+");
        // Speech recognition may split a number into words, e.g. "drei hundert"
        int whole = compoundValue(parts[0].replaceAll("\\s+", ""));
        if (whole < 0) {
            return null;
        }
        StringBuilder digits = new StringBuilder().append(whole);
        if (parts.length > 1 && !appendDecimals(digits, List.of(parts[1].split("\\s+")), SMALL_NUMBERS)) {
            return null;
        }
        return digits.toString();
    }

    /**
     * Returns the value of a number word such as "dreihundertfünfzig", or -1 if it is none.
     */
    private static int compoundValue(String word) {
        int thousand = word.indexOf("tausend");
        if (thousand < 0) {
            return belowThousand(word);
        }
        String multiplier = word.substring(0, thousand);
        String rest = word.substring(thousand + "tausend".length());
        int thousands = multiplier.isEmpty() || "ein".equals(multiplier) ? 1 : belowThousand(multiplier);
        int remainder = rest.isEmpty() ? 0 : belowThousand(rest);
        return thousands > 0 && remainder >= 0 ? thousands * 1000 + remainder : -1;
    }

    private static int belowThousand(String word) {
        int hundred = word.indexOf("hundert");
        if (hundred < 0) {
            return belowHundred(word);
        }
        String multiplier = word.substring(0, hundred);
        String rest = word.substring(hundred + "hundert".length());
        int hundreds = multiplier.isEmpty() ? 1 : UNITS.indexOf(multiplier) + 1;
        int remainder = rest.isEmpty() ? 0 : belowHundred(rest);
        return hundreds > 0 && remainder >= 0 ? hundreds * 100 + remainder : -1;
    }

    // E.g. "fünfunddreißig" for 35
    private static int belowHundred(String word) {
        int small = SMALL_NUMBERS.indexOf(word);
        if (small >= 0) {
            return small;
        }
        Integer tens = TENS.get(word);
        if (tens != null) {
            return tens;
        }
        int and = word.indexOf("und");
        if (and > 0) {
            int unit = UNITS.indexOf(word.substring(0, and)) + 1;
            tens = TENS.get(word.substring(and + "und".length()));
            if (unit > 0 && tens != null) {
                return tens + unit;
            }
        }
        return -1;
    }

    @Override
    public boolean isNumberWord(String word) {
        String lower = word.toLowerCase(Locale.ROOT);
        return compoundValue(lower) >= 0 || FRACTIONS.contains(lower) || "komma".equals(lower);
    }

    private static final Map<String, Set<String>> SEMANTIC_SYNONYMS = Map.ofEntries( //
            // Locations
            Map.entry("schlafzimmer", Set.of("bedroom")), //
            Map.entry("wohnzimmer", Set.of("living room")), //
            Map.entry("küche", Set.of("kitchen")), //
            Map.entry("kueche", Set.of("kitchen")), //
            Map.entry("waschküche", Set.of("laundry room")), //
            Map.entry("hauswirtschaftsraum", Set.of("utility room")), //
            Map.entry("toilette", Set.of("toilet")), //
            Map.entry("wc", Set.of("toilet")), //
            Map.entry("waschkueche", Set.of("laundry room")), //
            Map.entry("badezimmer", Set.of("bathroom")), //
            Map.entry("bad", Set.of("bathroom")), //
            Map.entry("büro", Set.of("office")), //
            Map.entry("buero", Set.of("office")), //
            Map.entry("arbeitszimmer", Set.of("office")), //
            Map.entry("kinderzimmer", Set.of("child")), //
            Map.entry("gästezimmer", Set.of("guestroom")), //
            Map.entry("gaestezimmer", Set.of("guestroom")), //
            Map.entry("flur", Set.of("corridor")), //
            Map.entry("diele", Set.of("corridor")), //
            Map.entry("keller", Set.of("cellar", "basement")), //
            Map.entry("erdgeschoss", Set.of("ground floor")), //
            Map.entry("obergeschoss", Set.of("first floor")), //
            Map.entry("dachgeschoss", Set.of("second floor", "attic")), //
            // Devices and properties
            Map.entry("licht", Set.of("light", "lightbulb", "downlight", "lampe", "lamp")), //
            Map.entry("lichter", Set.of("light", "lights")), //
            Map.entry("lampe", Set.of("light", "lightbulb", "lamp")), //
            Map.entry("lampen", Set.of("light", "lights", "lamp")), //
            Map.entry("steckdose", Set.of("socket", "outlet", "plug")), //
            Map.entry("steckdosen", Set.of("socket", "sockets", "outlet", "outlets")), //
            Map.entry("deckenlicht", Set.of("ceiling light")), //
            Map.entry("deckenlampe", Set.of("ceiling light", "ceiling lamp")), //
            Map.entry("stehlampe", Set.of("floor lamp")), //
            Map.entry("schreibtischlampe", Set.of("desk light", "desk lamp")), //
            Map.entry("lichtstreifen", Set.of("light stripe")), //
            Map.entry("spiegel", Set.of("mirror")), //
            Map.entry("regal", Set.of("shelf")), //
            Map.entry("schreibtischleuchte", Set.of("desk light", "desk lamp")), //
            Map.entry("heizung", Set.of("heating", "hvac", "temperature")), //
            Map.entry("heizkörper", Set.of("heating")), //
            Map.entry("heizkoerper", Set.of("heating")), //
            Map.entry("temperatur", Set.of("temperature")), //
            Map.entry("thermostat", Set.of("temperature", "setpoint")), //
            Map.entry("klimaanlage", Set.of("ac", "airconditioning")), //
            Map.entry("klimaanlagen", Set.of("ac", "airconditioning")), //
            Map.entry("rollladen", Set.of("shutter", "blinds")), //
            Map.entry("rollläden", Set.of("shutter", "shutters", "blinds")), //
            Map.entry("rolllaeden", Set.of("shutter", "shutters", "blinds")), //
            Map.entry("rollo", Set.of("shutter", "blinds")), //
            Map.entry("rollos", Set.of("shutter", "shutters", "blinds")), //
            Map.entry("jalousie", Set.of("shutter", "blinds")), //
            Map.entry("jalousien", Set.of("shutter", "shutters", "blinds")), //
            Map.entry("fenster", Set.of("window")), //
            Map.entry("tür", Set.of("door")), //
            Map.entry("tuer", Set.of("door")), //
            Map.entry("türen", Set.of("door", "doors")), //
            Map.entry("tueren", Set.of("door", "doors")), //
            Map.entry("haustür", Set.of("front door")), //
            Map.entry("garagentür", Set.of("garage door")), //
            Map.entry("garagentuer", Set.of("garage door")), //
            Map.entry("haustuer", Set.of("front door")), //
            Map.entry("schloss", Set.of("lock")), //
            Map.entry("abgeschlossen", Set.of("lock")), //
            Map.entry("draußen", Set.of("draussen", "außen", "aussen", "outdoor", "outside")), //
            Map.entry("draussen", Set.of("draußen", "außen", "aussen", "outdoor", "outside")), //
            Map.entry("außen", Set.of("draußen", "draussen", "aussen", "outdoor", "outside")), //
            Map.entry("aussen", Set.of("draußen", "draussen", "außen", "outdoor", "outside")), //
            Map.entry("verschlossen", Set.of("lock")), //
            Map.entry("lautsprecher", Set.of("speaker")), //
            Map.entry("lautstärke", Set.of("volume")), //
            Map.entry("lautstaerke", Set.of("volume")), //
            Map.entry("fernseher", Set.of("television", "tv")), //
            Map.entry("musik", Set.of("playback", "player", "speaker", "receiver")), //
            Map.entry("lied", Set.of("song", "playback", "player", "speaker", "receiver")), //
            Map.entry("titel", Set.of("song", "playback", "player", "speaker", "receiver")), //
            Map.entry("interpret", Set.of("artist")), //
            Map.entry("künstler", Set.of("artist")), //
            Map.entry("kuenstler", Set.of("artist")), //
            Map.entry("wiedergabe", Set.of("playback", "player")), //
            Map.entry("eingang", Set.of("input")), //
            Map.entry("quelle", Set.of("input")), //
            Map.entry("feuchtigkeit", Set.of("humidity")), //
            Map.entry("windgeschwindigkeit", Set.of("windspeed")), //
            Map.entry("mondphase", Set.of("moon phase")), //
            Map.entry("batterie", Set.of("battery")), //
            Map.entry("ladestand", Set.of("soc")), //
            Map.entry("leistung", Set.of("power")), //
            Map.entry("strom", Set.of("electricity")), //
            Map.entry("netz", Set.of("grid")), //
            Map.entry("tagesproduktion", Set.of("daily production")), //
            Map.entry("sonnenuntergang", Set.of("sunset")), //
            Map.entry("sonnenaufgang", Set.of("sunrise")), //
            Map.entry("tarif", Set.of("tariff")), //
            // Comparatives name the property they change, e.g. "mach es wärmer" targets a temperature setpoint
            Map.entry("wärmer", Set.of("temperature", "setpoint")), //
            Map.entry("waermer", Set.of("temperature", "setpoint")), //
            Map.entry("kälter", Set.of("temperature", "setpoint")), //
            Map.entry("kaelter", Set.of("temperature", "setpoint")), //
            Map.entry("kühler", Set.of("temperature", "setpoint")), //
            Map.entry("kuehler", Set.of("temperature", "setpoint")), //
            Map.entry("heller", Set.of("light")), //
            Map.entry("dunkler", Set.of("light")), //
            Map.entry("lauter", Set.of("volume")), //
            Map.entry("leiser", Set.of("volume")));

    // Outdoor values come from outdoor sensors or, without any, from a weather station or service
    private static final Set<String> WEATHER = Set.of("wetter", "wetterstation", "wetterdienst", "weather",
            "weather station", "weather service");
    private static final Map<String, Set<String>> FALLBACK_SYNONYMS = Map.of("draußen", WEATHER, "draussen", WEATHER,
            "außen", WEATHER, "aussen", WEATHER);

    private static final Map<String, Set<String>> QUERY_PROPERTY_SYNONYMS = Map.ofEntries( //
            // Item labels are not split into the parts of a compound noun
            Map.entry("draußen", Set.of("außentemperatur", "aussentemperatur")), //
            Map.entry("draussen", Set.of("außentemperatur", "aussentemperatur")), //
            Map.entry("außen", Set.of("außentemperatur", "aussentemperatur")), //
            Map.entry("aussen", Set.of("außentemperatur", "aussentemperatur")), //
            Map.entry("warm", Set.of("temperature")), //
            Map.entry("heiß", Set.of("temperature")), //
            Map.entry("heiss", Set.of("temperature")), //
            Map.entry("kalt", Set.of("temperature")), //
            Map.entry("kühl", Set.of("temperature")), //
            Map.entry("kuehl", Set.of("temperature")), //
            Map.entry("feucht", Set.of("humidity")), //
            Map.entry("windig", Set.of("wind", "windspeed")), //
            Map.entry("laut", Set.of("volume")));

    /**
     * Words that name nothing to control, query or play, e.g. "der" or "etwas".
     */
    private static final Set<String> STOP_WORDS = Set.of("im", "der", "die", "das", "dem", "den", "des", "ein", "eine",
            "einen", "einer", "am", "auf", "und", "wie", "was", "wer", "wann", "wo", "welche", "welcher", "welches",
            "ist", "sind", "war", "gibt", "haben", "hat", "wir", "uns", "unser", "unsere", "läuft", "laeuft", "gerade",
            "aktuell", "jetzt", "heute", "noch", "mal", "denn", "eigentlich", "hoch", "viel", "sag", "zeig", "ob",
            "offen", "geschlossen", "schalte", "dimme", "stell", "alle", "in", "es", "ich", "mir", "mich", "von",
            "bitte", "hier", "dieser", "diese", "dieses", "diesem", "diesen", "etwas", "ab", "wieder", "mein", "meine",
            "meinen", "du", "kannst", "könntest", "koenntest", "spielen", "sagen", "weißt", "weisst");

    private static final Set<String> SPEAKER_ROOM_PHRASES = Set.of("hier", "hier drin", "hier drinnen", "dieser raum",
            "diesem raum", "in diesem raum", "dieses zimmer", "diesem zimmer", "in diesem zimmer");

    private static final Map<String, ShortCommand> SHORT_COMMANDS = Map.ofEntries( //
            Map.entry("licht", new ShortCommand(Intent.TOGGLE, "licht")), //
            Map.entry("licht an", new ShortCommand(Intent.TURN_ON, "licht")), //
            Map.entry("licht ein", new ShortCommand(Intent.TURN_ON, "licht")), //
            Map.entry("licht aus", new ShortCommand(Intent.TURN_OFF, "licht")), //
            Map.entry("heller", new ShortCommand(Intent.INCREASE, "licht")), //
            Map.entry("mach es heller", new ShortCommand(Intent.INCREASE, "licht")), //
            Map.entry("mach das licht heller", new ShortCommand(Intent.INCREASE, "licht")), //
            Map.entry("dunkler", new ShortCommand(Intent.DECREASE, "licht")), //
            Map.entry("mach es dunkler", new ShortCommand(Intent.DECREASE, "licht")), //
            Map.entry("mach das licht dunkler", new ShortCommand(Intent.DECREASE, "licht")), //
            Map.entry("licht dimmen", new ShortCommand(Intent.DECREASE, "licht")), //
            Map.entry("stopp", new ShortCommand(Intent.PAUSE, null)), //
            Map.entry("stop", new ShortCommand(Intent.PAUSE, null)), //
            Map.entry("pause", new ShortCommand(Intent.PAUSE, null)), //
            Map.entry("weiter", new ShortCommand(Intent.PLAY, null)), //
            Map.entry("fortsetzen", new ShortCommand(Intent.PLAY, null)), //
            Map.entry("nächster", new ShortCommand(Intent.NEXT, null)), //
            Map.entry("naechster", new ShortCommand(Intent.NEXT, null)), //
            Map.entry("vorheriger", new ShortCommand(Intent.PREVIOUS, null)), //
            Map.entry("zurück", new ShortCommand(Intent.PREVIOUS, null)), //
            Map.entry("zurueck", new ShortCommand(Intent.PREVIOUS, null)), //
            Map.entry("lauter", new ShortCommand(Intent.INCREASE, "lautstärke")), //
            Map.entry("leiser", new ShortCommand(Intent.DECREASE, "lautstärke")), //
            Map.entry("mach lauter", new ShortCommand(Intent.INCREASE, "lautstärke")), //
            Map.entry("mach leiser", new ShortCommand(Intent.DECREASE, "lautstärke")), //
            Map.entry("lautstärke hoch", new ShortCommand(Intent.INCREASE, "lautstärke")), //
            Map.entry("lautstaerke hoch", new ShortCommand(Intent.INCREASE, "lautstärke")), //
            Map.entry("lautstärke runter", new ShortCommand(Intent.DECREASE, "lautstärke")), //
            Map.entry("lautstaerke runter", new ShortCommand(Intent.DECREASE, "lautstärke")), //
            Map.entry("wärmer", new ShortCommand(Intent.INCREASE, "temperatur")), //
            Map.entry("waermer", new ShortCommand(Intent.INCREASE, "temperatur")), //
            Map.entry("mach es wärmer", new ShortCommand(Intent.INCREASE, "temperatur")), //
            Map.entry("mach es waermer", new ShortCommand(Intent.INCREASE, "temperatur")), //
            Map.entry("kühler", new ShortCommand(Intent.DECREASE, "temperatur")), //
            Map.entry("kuehler", new ShortCommand(Intent.DECREASE, "temperatur")), //
            Map.entry("mach es kühler", new ShortCommand(Intent.DECREASE, "temperatur")), //
            Map.entry("mach es kuehler", new ShortCommand(Intent.DECREASE, "temperatur")), //
            Map.entry("kälter", new ShortCommand(Intent.DECREASE, "temperatur")), //
            Map.entry("kaelter", new ShortCommand(Intent.DECREASE, "temperatur")), //
            Map.entry("mach es kälter", new ShortCommand(Intent.DECREASE, "temperatur")), //
            Map.entry("mach es kaelter", new ShortCommand(Intent.DECREASE, "temperatur")));

    private static final Map<String, ShortCommand> VALUE_SHORT_COMMANDS = Map.ofEntries( //
            Map.entry("licht", new ShortCommand(Intent.SET_VALUE, "licht")), //
            Map.entry("licht auf", new ShortCommand(Intent.SET_VALUE, "licht")), //
            Map.entry("stell das licht auf", new ShortCommand(Intent.SET_VALUE, "licht")), //
            Map.entry("stelle das licht auf", new ShortCommand(Intent.SET_VALUE, "licht")), //
            Map.entry("dimm das licht auf", new ShortCommand(Intent.SET_VALUE, "licht")), //
            Map.entry("dimme das licht auf", new ShortCommand(Intent.SET_VALUE, "licht")), //
            Map.entry("lautstärke", new ShortCommand(Intent.SET_VALUE, "lautstärke")), //
            Map.entry("lautstaerke", new ShortCommand(Intent.SET_VALUE, "lautstärke")), //
            Map.entry("lautstärke auf", new ShortCommand(Intent.SET_VALUE, "lautstärke")), //
            Map.entry("lautstaerke auf", new ShortCommand(Intent.SET_VALUE, "lautstärke")), //
            Map.entry("stell die lautstärke auf", new ShortCommand(Intent.SET_VALUE, "lautstärke")), //
            Map.entry("stelle die lautstärke auf", new ShortCommand(Intent.SET_VALUE, "lautstärke")));

    private static final Set<String> POLITE_WORDS = Set.of("bitte");
    private static final Set<String> FILLER_WORDS = Set.of("also", "so", "ok", "okay", "äh", "ähm", "und");

    private static final String OPEN_CLOSE_DEVICE = "(?:(?:der|die|das|den) )?(?<device>\\p{L}{2,}(?: \\p{L}{2,})*)";
    private static final List<Pattern> OPEN_CLOSE_COMMANDS = List.of( //
            // Not "Schließ das Garagentor auf", which unlocks it, nor "abschließen" (lock) or "anschließen" (connect)
            Pattern.compile("(?:(?<open>öffne|öffnet|öffnen|oeffne|oeffnet|oeffnen)"
                    + "|(?<close>schließe|schließ|schließt|schließen|schliesse|schliess|schliesst|schliessen)) "
                    + OPEN_CLOSE_DEVICE + "(?<! auf| ab| an)"), //
            // Statements such as "Das Garagentor ist auf" are left out. So is "Schließ das Garagentor auf".
            Pattern.compile(
                    "(?!(?:.* )?(?:ist|sind|war|waren|bleibt|bleiben) )(?!(?:öffne|oeffne|schließ|schliess)\\p{L}* )"
                            + "(?:(?:mach|mache|macht|machen|fahr|fahre|fahrt|fahren) )?" + OPEN_CLOSE_DEVICE
                            + " (?:(?<open>auf|hoch|öffnen|oeffnen|aufmachen|hochfahren)"
                            + "|(?<close>zu|runter|herunter|schließen|schliessen|zumachen|runterfahren|herunterfahren))"));

    // Labels may be in English as well
    private static final Pattern COLOR_TEMPERATURE = Pattern.compile("(?iu)farb\\w*temp|colou?r.*temp|temp.*colou?r");
    private static final Pattern TEMPERATURE = Pattern.compile("(?iu)temp");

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
        return state == OnOffType.ON ? Set.of("an", "ein", "on") : Set.of("aus", "off");
    }

    @Override
    public List<String> lockWords(boolean lock) {
        return lock
                ? List.of("verriegeln", "abschließen", "absperren", "zusperren", "sperren", "sperre", "sperr", "lock",
                        "verriegelt", "abgeschlossen", "verschlossen", "abgesperrt", "zugesperrt", "gesperrt", "locked")
                : List.of("entriegeln", "aufschließen", "aufsperren", "entsperren", "entsperre", "entsperr", "unlock",
                        "entriegelt", "aufgeschlossen", "aufgesperrt", "entsperrt", "unlocked");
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
    protected Pattern commandExclusions() {
        return COMMAND_EXCLUSIONS;
    }

    @Override
    protected List<String> compoundLinkingElements() {
        return COMPOUND_LINKING_ELEMENTS;
    }
}
