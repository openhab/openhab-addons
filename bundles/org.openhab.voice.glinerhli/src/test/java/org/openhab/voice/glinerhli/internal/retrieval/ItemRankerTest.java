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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.GenericItem;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.ArithmeticGroupFunction;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.semantics.Equipment;
import org.openhab.core.semantics.Location;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.SemanticsService;
import org.openhab.core.types.CommandDescriptionBuilder;
import org.openhab.core.types.CommandOption;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.item.ItemSupport;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;

/**
 * Tests for {@link ItemRanker}. All items have the same embedding, so that the lexical evidence decides.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class ItemRankerTest {

    private interface Outdoor extends Location {
    }

    private interface Garden extends Outdoor {
    }

    private interface WeatherService extends Equipment {
    }

    private static final float[] EMBEDDING = { 1.0f };

    private final Map<String, Item> items = new HashMap<>();
    private final Set<String> inaccessible = new HashSet<>();
    private final Set<String> readOnly = new HashSet<>();
    private @NonNullByDefault({}) SemanticHierarchy hierarchy;
    private @NonNullByDefault({}) ItemNames names;
    private @NonNullByDefault({}) ItemRanker ranker;

    @BeforeEach
    void setUp() {
        ItemRegistry itemRegistry = mock(ItemRegistry.class);
        when(itemRegistry.get(anyString())).thenAnswer(invocation -> items.get(invocation.<String> getArgument(0)));
        SemanticTagRegistry tagRegistry = mock(SemanticTagRegistry.class);
        doReturn(Location.class).when(tagRegistry).getTagClassById("Room");
        doReturn(Equipment.class).when(tagRegistry).getTagClassById("Lightbulb");
        doReturn(Outdoor.class).when(tagRegistry).getTagClassById("Outdoor");
        doReturn(Garden.class).when(tagRegistry).getTagClassById("Garden");
        doReturn(Equipment.class).when(tagRegistry).getTagClassById("WebService");
        doReturn(WeatherService.class).when(tagRegistry).getTagClassById("WeatherService");
        SemanticsService semanticsService = mock(SemanticsService.class);
        when(semanticsService.getLabelAndSynonyms(Outdoor.class, Locale.ENGLISH)).thenReturn(List.of("outdoor"));
        when(semanticsService.getLabelAndSynonyms(Outdoor.class, Locale.GERMAN)).thenReturn(List.of("außen"));
        when(semanticsService.getLabelAndSynonyms(Garden.class, Locale.ENGLISH)).thenReturn(List.of("garden"));
        when(semanticsService.getLabelAndSynonyms(Garden.class, Locale.GERMAN)).thenReturn(List.of("garten"));
        when(semanticsService.getLabelAndSynonyms(WeatherService.class, Locale.ENGLISH))
                .thenReturn(List.of("weather service", "weather services"));
        when(semanticsService.getLabelAndSynonyms(WeatherService.class, Locale.GERMAN))
                .thenReturn(List.of("wetterdienst", "wetterdienste"));
        hierarchy = new SemanticHierarchy(itemRegistry, tagRegistry);
        names = new ItemNames(mock(MetadataRegistry.class), tagRegistry, semanticsService);
        Predicate<Item> accessible = item -> !inaccessible.contains(item.getName());
        ranker = new ItemRanker(itemRegistry, hierarchy, names, accessible, item -> !readOnly.contains(item.getName()));

        add(new GroupItem("Kitchen"), "Kitchen", null, "Room");
        add(new GroupItem("LivingRoom"), "Living Room", null, "Room");
        add(new SwitchItem("KitchenLight"), "Ceiling Light", "Kitchen", "Control", "Light");
        add(new SwitchItem("LivingRoomLight"), "Ceiling Light", "LivingRoom", "Control", "Light");
        add(new NumberItem("KitchenTemperature"), "Temperature", "Kitchen", "Measurement", "Temperature");
    }

    private void add(GenericItem item, String label, @Nullable String group, String... tags) {
        item.setLabel(label);
        item.addTags(tags);
        if (group != null) {
            item.addGroupName(group);
        }
        items.put(item.getName(), item);
    }

    @Test
    void tellsItemsApartByASingleLetter() {
        add(new SwitchItem("KitchenSocket"), "Socket A", "Kitchen", "Switch");
        add(new SwitchItem("LivingRoomSocket"), "Socket B", "LivingRoom", "Switch");

        assertEquals("LivingRoomSocket",
                rank(turnOn("socket B", null, false), "Turn on socket B", "Kitchen").getFirst());
        assertEquals("KitchenSocket",
                rank(turnOn("socket", null, false), "Turn on socket a.", "LivingRoom").getFirst());
        assertEquals(List.of(), rank(turnOn("socket C", null, false), "Turn on socket C", "Kitchen"));
        // An article, and the letters of contractions and abbreviations, name no item
        assertEquals("KitchenSocket", rank(turnOn("socket", null, false), "Turn on a socket", "Kitchen").getFirst());
        assertEquals("KitchenSocket",
                rank(turnOn("socket", null, false), "I'd like the kitchen's socket on", "Kitchen").getFirst());
        assertEquals(Set.of("b", "8"), TextTokens.singleCharacters("What's on at socket B at 8 p.m.?", null));
        assertEquals(Set.of(), TextTokens.singleCharacters("Set the setpoint to 22 °C and the light to 4000 K", null));
    }

    @Test
    void tellsItemsApartByASingleDigit() {
        add(new SwitchItem("KitchenSocket"), "Socket 1", "Kitchen", "Switch");
        add(new SwitchItem("LivingRoomSocket"), "Socket 2", "LivingRoom", "Switch");

        // Not the socket in the speaker's location
        assertEquals("LivingRoomSocket",
                rank(turnOn("socket 2", null, false), "Turn on socket 2", "Kitchen").getFirst());
        assertEquals("LivingRoomSocket", rank(turnOn("socket 2", null, false), "Turn on socket 2", null).getFirst());
        // The device slot may miss the digit
        assertEquals("KitchenSocket", rank(turnOn("socket", null, false), "Turn on socket 1", "LivingRoom").getFirst());
        assertEquals(List.of(), rank(turnOn("socket 3", null, false), "Turn on socket 3", "Kitchen"));
        // Without a digit, the speaker's location decides as before
        assertEquals("KitchenSocket", rank(turnOn("socket", null, false), "Turn on the socket", "Kitchen").getFirst());

        // The digits of the value do not name the item
        add(new NumberItem("KitchenFan"), "Fan Speed", "Kitchen", "Control");
        ParsedUtterance set = new ParsedUtterance(Intent.SET_VALUE, 0.9f, "fan speed", null, "3", false);
        assertEquals("KitchenFan", rank(set, "Set the fan speed to 3", null).getFirst());
    }

    @Test
    void picksALockOnlyIfItIsTheOnlyMatch() {
        add(new SwitchItem("CellarDoorLock"), "Door 1", "Kitchen", "Lock");
        ParsedUtterance unlock = new ParsedUtterance(Intent.UNLOCK, 0.9f, "door", null, null, false);

        assertEquals(List.of("CellarDoorLock"), rank(unlock, "Unlock the door", null));
        assertEquals(List.of("CellarDoorLock"), rank(unlock, "Unlock door 1", null));
        assertEquals(List.of(), rank(unlock, "Unlock door 2", null));
        assertEquals(List.of(), rank(unlock, "Unlock the door at 8", null));
        assertEquals(List.of(), rank(unlock, "Unlock the car door", null));

        add(new SwitchItem("PatioLock"), "Patio Sliding Door", "LivingRoom", "Lock");
        assertEquals(List.of(), rank(unlock, "Unlock the door", null));
        assertEquals(List.of("PatioLock"), rank(unlock, "Unlock the door", "LivingRoom"));
        // The model sometimes takes the door for a location
        assertEquals(List.of("PatioLock"), rank(new ParsedUtterance(Intent.UNLOCK, 0.9f, null, "door", null, false),
                "Unlock the door", "LivingRoom"));
        assertEquals(List.of("PatioLock"), rank(unlock, "Unlock the patio door", null));
        assertEquals(Set.of("CellarDoorLock", "PatioLock"), Set.copyOf(
                rank(new ParsedUtterance(Intent.LOCK, 0.9f, "doors", null, null, true), "Lock all doors", null)));
    }

    @Test
    void aLockExplainsWholeGermanCompounds() {
        add(new SwitchItem("GarageDoorLock"), "Garage Door Lock", null, "Lock");
        ParsedUtterance unlock = new ParsedUtterance(Intent.UNLOCK, 0.9f, null, null, null, false);
        List<IndexedItem> indexed = List.of(index(Objects.requireNonNull(items.get("GarageDoorLock"))));

        for (Map.Entry<String, Integer> expected : Map
                .of("Schließe die Garagentür auf", 1, "Schließe die Haustür auf", 0, "Schließe die Autotür auf", 0)
                .entrySet()) {
            SearchQuery query = SearchQuery.of(unlock, expected.getKey(), LanguageRegistry.forLocale(Locale.GERMAN),
                    null);
            assertNotNull(query);
            assertEquals(expected.getValue(), ranker.rank(query, EMBEDDING, indexed, 5).size(), expected.getKey());
        }
    }

    private List<String> rankOutdoorTemperature(Locale locale) {
        boolean german = Locale.GERMAN.equals(locale);
        String utterance = german ? "Wie warm ist es draußen?" : "How warm is it outside?";
        String outside = german ? "draußen" : "outside";
        List<IndexedItem> indexed = items.values().stream().filter(item -> !(item instanceof GroupItem)).map(item -> {
            ItemDocument document = ItemDocument.describe(item, hierarchy, names, locale);
            return new IndexedItem(item.getName(), document.text(), EMBEDDING, document.tokens());
        }).toList();
        List<List<String>> results = new ArrayList<>();
        // The model may take "outside" for the location, or miss it
        for (String location : new @Nullable String[] { outside, null }) {
            SearchQuery query = SearchQuery.of(
                    new ParsedUtterance(Intent.QUERY_STATE, 0.9f, null, location, null, false), utterance,
                    LanguageRegistry.forLocale(locale), "Kitchen");
            assertNotNull(query);
            results.add(
                    ranker.rank(query, EMBEDDING, indexed, 1).stream().map(match -> match.item().getName()).toList());
        }
        assertEquals(results.getFirst(), results.getLast());
        return results.getFirst();
    }

    private void addWeatherService(String label) {
        add(new GroupItem("Forecast"), label, null, "WeatherService");
        add(new NumberItem("Forecast_Value"), "Temperature", "Forecast", "Measurement", "Temperature");
    }

    @Test
    void findsOutdoorSensorsByLabel() {
        add(new NumberItem("Sensor"), "Outdoor Temperature", null, "Measurement", "Temperature");
        assertEquals(List.of("Sensor"), rankOutdoorTemperature(Locale.ENGLISH));
        add(new NumberItem("Sensor"), "Außentemperatur", null, "Measurement", "Temperature");
        assertEquals(List.of("Sensor"), rankOutdoorTemperature(Locale.GERMAN));
    }

    @Test
    void findsOutdoorSensorsByTheTagOfTheirLocation() {
        for (String tag : List.of("Outdoor", "Garden")) {
            add(new GroupItem("Behind"), "Behind the House", null, tag);
            add(new NumberItem("Sensor"), "Temperature", "Behind", "Measurement", "Temperature");
            assertEquals(List.of("Sensor"), rankOutdoorTemperature(Locale.ENGLISH), tag);
            assertEquals(List.of("Sensor"), rankOutdoorTemperature(Locale.GERMAN), tag);
        }
    }

    @Test
    void usesTheWeatherServiceWithoutAnOutdoorSensor() {
        assertEquals(List.of(), rankOutdoorTemperature(Locale.ENGLISH));
        for (String label : List.of("Weather", "OpenWeatherMap", "Forecast")) {
            addWeatherService(label);
            assertEquals(List.of("Forecast_Value"), rankOutdoorTemperature(Locale.ENGLISH), label);
            assertEquals(List.of("Forecast_Value"), rankOutdoorTemperature(Locale.GERMAN), label);
        }
        add(new GroupItem("Forecast"), "Wetter", null, "WebService");
        assertEquals(List.of("Forecast_Value"), rankOutdoorTemperature(Locale.GERMAN));
    }

    @Test
    void prefersOutdoorSensorsOverTheWeatherService() {
        addWeatherService("Weather");
        add(new GroupItem("Yard"), "Yard", null, "Garden");
        add(new NumberItem("Heater"), "Temperature", "Yard", "Setpoint", "Temperature");
        // A setpoint does not tell how warm it is
        assertEquals(List.of("Forecast_Value"), rankOutdoorTemperature(Locale.ENGLISH));

        add(new NumberItem("Sensor"), "Temperature", "Yard", "Measurement", "Temperature");
        assertEquals(List.of("Sensor"), rankOutdoorTemperature(Locale.ENGLISH));
        assertEquals(List.of("Sensor"), rankOutdoorTemperature(Locale.GERMAN));
    }

    @Test
    void prefersALabelNamingOutdoorOverAnOutdoorLocation() {
        add(new GroupItem("Yard"), "Yard", null, "Garden");
        add(new NumberItem("YardSensor"), "Temperature", "Yard", "Measurement", "Temperature");
        add(new NumberItem("Sensor"), "Outdoor Temperature", null, "Measurement", "Temperature");
        assertEquals(List.of("Sensor"), rankOutdoorTemperature(Locale.ENGLISH));
    }

    @Test
    void controlsOutdoorItems() {
        add(new SwitchItem("PorchLight"), "Outdoor Light", null, "Control", "Light");
        assertEquals("PorchLight",
                rank(turnOn("light", "outside", false), "turn on the outside light", null).getFirst());
        assertEquals("PorchLight",
                rank(turnOn("outside light", null, false), "turn on the outside light", null).getFirst());
    }

    private static @Nullable SearchQuery query(ParsedUtterance parsed, String utterance,
            @Nullable String speakerLocation) {
        return SearchQuery.of(parsed, utterance, LanguageRegistry.forLocale(Locale.ENGLISH), speakerLocation);
    }

    private IndexedItem index(Item item) {
        ItemDocument document = ItemDocument.describe(item, hierarchy, names, Locale.ENGLISH);
        return new IndexedItem(item.getName(), document.text(), EMBEDDING, document.tokens());
    }

    /**
     * Ranks the items for a query that {@link SearchQuery} accepts, so that an empty result shows a rejection by the
     * ranker.
     */
    private List<String> rank(ParsedUtterance parsed, String utterance, @Nullable String speakerLocation) {
        SearchQuery query = query(parsed, utterance, speakerLocation);
        if (query == null) {
            return fail("SearchQuery rejected the utterance before ranking");
        }
        List<IndexedItem> indexed = new ArrayList<>();
        for (Item item : items.values()) {
            if (!(item instanceof GroupItem) || ItemSupport.isAggregatingGroup(item)) {
                indexed.add(index(item));
            }
        }
        return ranker.rank(query, EMBEDDING, indexed, 3).stream().map(ScoredItem::item).map(Item::getName).toList();
    }

    private static ParsedUtterance turnOn(String device, @Nullable String location, boolean allScope) {
        return new ParsedUtterance(Intent.TURN_ON, 0.9f, device, location, null, allScope);
    }

    @Test
    void selectsTheItemInTheSpokenLocation() {
        assertEquals("KitchenLight",
                rank(turnOn("ceiling light", "kitchen", false), "turn on the kitchen ceiling light", null).getFirst());
    }

    @Test
    void rejectsRequestsMatchingSeveralItemsEqually() {
        assertEquals(List.of(), rank(turnOn("ceiling light", null, false), "turn on the ceiling light", null));
    }

    @Test
    void prefersTheSpeakersLocationUnlessAnotherLocationIsSpoken() {
        assertEquals("LivingRoomLight",
                rank(turnOn("ceiling light", null, false), "turn on the ceiling light", "LivingRoom").getFirst());
        assertEquals("KitchenLight",
                rank(turnOn("ceiling light", "kitchen", false), "turn on the kitchen ceiling light", "LivingRoom")
                        .getFirst());
    }

    @Test
    void limitsRequestsForThisRoomToTheSpeakersLocation() {
        assertEquals("KitchenLight",
                rank(turnOn("ceiling light", "here", false), "turn on the ceiling light here", "Kitchen").getFirst());
        // Without a known speaker location, the query is rejected without falling back to other locations
        assertNull(query(turnOn("ceiling light", "here", false), "turn on the ceiling light here", null));
    }

    @Test
    void appliesAllRequestsToEveryMatchingItem() {
        assertEquals(Set.of("KitchenLight", "LivingRoomLight"),
                Set.copyOf(rank(turnOn("ceiling lights", null, true), "turn on all ceiling lights", null)));
    }

    private void addLightGroup(String name, String label, String... members) {
        GroupItem group = new GroupItem(name, new SwitchItem("base"),
                new ArithmeticGroupFunction.Or(OnOffType.ON, OnOffType.OFF));
        add(group, label, null);
        for (String member : members) {
            group.addMember(Objects.requireNonNull(items.get(member)));
        }
    }

    private void addBedroomLight() {
        add(new GroupItem("Bedroom"), "Bedroom", null, "Room");
        add(new SwitchItem("BedroomLight"), "Ceiling Light", "Bedroom", "Control", "Light");
    }

    private List<String> turnOffAllLights(@Nullable String speakerLocation) {
        return rank(new ParsedUtterance(Intent.TURN_OFF, 0.9f, "lights", null, null, true), "Turn off all lights",
                speakerLocation);
    }

    @Test
    void appliesAllRequestsToItemsOutsideOfAMatchedGroup() {
        addBedroomLight();
        addLightGroup("KitchenLights", "Kitchen Lights", "KitchenLight");

        // The group commands the kitchen light, which is not commanded a second time
        for (String speakerLocation : new @Nullable String[] { null, "LivingRoom" }) {
            List<String> matches = turnOffAllLights(speakerLocation);
            assertEquals(3, matches.size());
            assertEquals(Set.of("KitchenLights", "LivingRoomLight", "BedroomLight"), Set.copyOf(matches));
        }
    }

    @Test
    void appliesAllRequestsToAMatchedGroupContainingAllOtherMatches() {
        addBedroomLight();
        addLightGroup("AllLights", "Lights", "KitchenLight", "LivingRoomLight", "BedroomLight");
        assertEquals(List.of("AllLights"), turnOffAllLights(null));

        // Also with a nested group among the matches
        addLightGroup("KitchenLights", "Kitchen Lights", "KitchenLight");
        addLightGroup("AllLights", "Lights", "KitchenLights", "LivingRoomLight", "BedroomLight");
        assertEquals(List.of("AllLights"), turnOffAllLights(null));
    }

    @Test
    void leavesReadOnlyItemsOutOfAllRequests() {
        addBedroomLight();
        readOnly.add("BedroomLight");
        assertEquals(Set.of("KitchenLight", "LivingRoomLight"), Set.copyOf(turnOffAllLights(null)));

        // A group that a read-only member makes read-only is replaced by its other members
        addLightGroup("AllLights", "Lights", "KitchenLight", "LivingRoomLight", "BedroomLight");
        readOnly.add("AllLights");
        assertEquals(Set.of("KitchenLight", "LivingRoomLight"), Set.copyOf(turnOffAllLights(null)));

        // Without any item to command, the read-only ones are kept for the request to be declined as such
        readOnly.addAll(Set.of("KitchenLight", "LivingRoomLight"));
        assertEquals(List.of("AllLights"), turnOffAllLights(null));
    }

    @Test
    void skipsItemsThatAreInaccessibleOrDoNotSupportTheIntent() {
        inaccessible.add("KitchenLight");
        assertEquals(List.of(),
                rank(turnOn("ceiling light", "kitchen", false), "turn on the kitchen ceiling light", null));
        assertEquals(List.of(), rank(turnOn("temperature", "kitchen", false), "turn on the kitchen temperature", null));
    }

    @Test
    void rejectsStateQueriesWithWordsTheItemDoesNotExplain() {
        ParsedUtterance known = new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "temperature", "kitchen", null, false);
        assertEquals("KitchenTemperature", rank(known, "what is the kitchen temperature", null).getFirst());
        ParsedUtterance unknown = new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "oven temperature", "kitchen", null,
                false);
        assertEquals(List.of(), rank(unknown, "what is the kitchen oven temperature", null));
    }

    @Test
    void prefersTheSwitchOfAnEquipmentOverAnOptionItDoesNotName() {
        add(new GroupItem("DeskLight"), "Desk Light", "LivingRoom", "Lightbulb");
        add(new SwitchItem("DeskLight_Power"), "Power", "DeskLight", "Switch");
        StringItem effect = spy(new StringItem("DeskLight_Effect"));
        doReturn(CommandDescriptionBuilder.create().withCommandOption(new CommandOption("off", "Off"))
                .withCommandOption(new CommandOption("colorloop", "Colorloop")).build()).when(effect)
                .getCommandDescription(Locale.ENGLISH);
        add(effect, "Desk Light Effect", "DeskLight", "Control");
        ParsedUtterance turnOffLight = new ParsedUtterance(Intent.TURN_OFF, 0.9f, "desk light", null, null, false);
        ParsedUtterance turnOffEffect = new ParsedUtterance(Intent.TURN_OFF, 0.9f, "desk light effect", null, null,
                false);

        // The effect's label repeats the light's name, but does not name the effect
        assertEquals("DeskLight_Power", rank(turnOffLight, "turn off the desk light", "LivingRoom").getFirst());
        assertEquals("DeskLight_Effect",
                rank(turnOffEffect, "turn off the desk light effect", "LivingRoom").getFirst());
    }
}
