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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.GroupFunction;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ManagedMetadataProvider;
import org.openhab.core.items.Metadata;
import org.openhab.core.items.MetadataKey;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.PlayerItem;
import org.openhab.core.library.items.RollershutterItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.semantics.ManagedSemanticTagProvider;
import org.openhab.core.semantics.SemanticTagImpl;
import org.openhab.core.types.CommandDescriptionBuilder;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.StateDescriptionFragment;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.types.StateOption;
import org.openhab.core.voice.security.ItemPermission;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.voice.glinerhli.internal.AbstractGlinerHliOSGiTest;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.TestItemProvider;
import org.openhab.voice.glinerhli.internal.embedding.TextEmbedder;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;

/**
 * Integration tests for {@link SemanticItemIndex} semantic model serialization and retrieval, using openHAB's real
 * item registry, semantic tag registry, and state/command description services.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class SemanticItemIndexOSGiTest extends AbstractGlinerHliOSGiTest {

    private TestItemProvider createHomeItems() {
        GroupItem groundFloor = new GroupItem("SII_GroundFloor");
        groundFloor.setLabel("Ground Floor");
        groundFloor.addTag("GroundFloor");

        GroupItem livingRoom = new GroupItem("SII_LivingRoom");
        livingRoom.setLabel("Living Room");
        livingRoom.addTag("LivingRoom");
        livingRoom.addGroupName("SII_GroundFloor");

        GroupItem kitchen = new GroupItem("SII_Kitchen");
        kitchen.setLabel("Kitchen");
        kitchen.addTag("Kitchen");
        kitchen.addGroupName("SII_GroundFloor");

        GroupItem ceilingLight = new GroupItem("SII_CeilingLight");
        ceilingLight.setLabel("Ceiling Light");
        ceilingLight.addTag("Lightbulb");
        ceilingLight.addGroupName("SII_LivingRoom");

        GroupItem thermostat = new GroupItem("SII_Thermostat");
        thermostat.setLabel("Thermostat");
        thermostat.addTag("HVAC");
        thermostat.addGroupName("SII_LivingRoom");

        GroupItem kitchenLights = new GroupItem("SII_KitchenLights", new SwitchItem("SII_KitchenLights_base"),
                new GroupFunction.Equality());
        kitchenLights.setLabel("Kitchen Lights");
        kitchenLights.addGroupName("SII_Kitchen");

        DimmerItem dimmer = new DimmerItem("SII_LivingRoom_CeilingLight_Brightness");
        dimmer.setLabel("Ceiling Light Brightness");
        dimmer.addTag("Control");
        dimmer.addTag("Light");
        dimmer.addGroupName("SII_CeilingLight");

        SwitchItem kitchenLight = new SwitchItem("SII_Kitchen_Light_Power");
        kitchenLight.setLabel("Kitchen Light");
        kitchenLight.addTag("Switch");
        kitchenLight.addTag("Light");
        kitchenLight.addGroupName("SII_Kitchen");
        kitchenLight.addGroupName("SII_KitchenLights");

        SwitchItem counterLight = new SwitchItem("SII_Kitchen_Counter_Light");
        counterLight.setLabel("Kitchen Counter Light");
        counterLight.addTag("Switch");
        counterLight.addGroupName("SII_KitchenLights");

        NumberItem temperature = new NumberItem("Number:Temperature", "SII_LivingRoom_Thermostat_Temp", unitProvider);
        temperature.setLabel("Living Room Temperature");
        temperature.addTag("Measurement");
        temperature.addTag("Temperature");
        temperature.addGroupName("SII_Thermostat");

        SwitchItem scene = new SwitchItem("SII_LivingRoom_Scene");
        scene.setLabel("Lichtszene");
        scene.addTag("Control");
        scene.addGroupName("SII_LivingRoom");

        SwitchItem orphan = new SwitchItem("SII_OrphanSwitch");

        SwitchItem leftSpot = new SwitchItem("SII_Hallway_Spot_Left");
        leftSpot.setLabel("Hallway Spot Left");
        SwitchItem rightSpot = new SwitchItem("SII_Hallway_Spot_Right");
        rightSpot.setLabel("Hallway Spot Right");

        return new TestItemProvider().add(groundFloor).add(livingRoom).add(kitchen).add(ceilingLight).add(thermostat)
                .add(kitchenLights).add(dimmer).add(kitchenLight).add(counterLight).add(temperature).add(scene)
                .add(orphan).add(leftSpot).add(rightSpot)
                .withStateDescription("SII_LivingRoom_Scene", StateDescriptionFragmentBuilder.create()
                        .withOptions(List.of(new StateOption("100", "Hell"), new StateOption("0", "Aus"))).build())
                .withCommandDescription("SII_LivingRoom_Scene", CommandDescriptionBuilder.create()
                        .withCommandOption(new CommandOption("50", "Gemütlich")).build());
    }

    private String serialize(String itemName) {
        Item item = Objects.requireNonNull(itemRegistry.get(itemName));
        return SemanticItemIndex.serializeItem(item, itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, Locale.ENGLISH);
    }

    @Test
    public void serializesSemanticHierarchyOfPoints() {
        registerItems(createHomeItems());

        assertEquals(
                "Location: Living Room, Ground Floor | Equipment: Ceiling Light | Point: Ceiling Light Brightness | Type: Dimmer | Semantic Tags: Control, Light",
                serialize("SII_LivingRoom_CeilingLight_Brightness"));
        assertEquals(
                "Location: Kitchen, Ground Floor | Equipment: Standalone | Point: Kitchen Light | Type: Switch | Semantic Tags: Light, Switch",
                serialize("SII_Kitchen_Light_Power"));
        assertEquals(
                "Location: Living Room, Ground Floor | Equipment: Thermostat | Point: Living Room Temperature | Type: Number:Temperature | Semantic Tags: Measurement, Temperature",
                serialize("SII_LivingRoom_Thermostat_Temp"));
        assertEquals(
                "Location: General | Equipment: Standalone | Point: SII_OrphanSwitch | Type: Switch | Semantic Tags: ",
                serialize("SII_OrphanSwitch"));
    }

    @Test
    public void includesStateAndCommandDescriptionOptions() {
        registerItems(createHomeItems());

        String serialized = serialize("SII_LivingRoom_Scene");
        assertTrue(serialized.contains("| Options: Hell, Aus, Gemütlich"), serialized);
    }

    @Test
    public void searchFiltersByIntentCompatibilityAndResolvesAllScopeGroup() {
        registerItems(createHomeItems());

        TextEmbedder stubEmbedder = new TextEmbedder() {
            @Override
            public float[] embedDocument(String title, String content) {
                if (content.contains("Kitchen") && content.contains("Switch")) {
                    return new float[] { 0.99f, 0.14f, 0.0f };
                }
                if (content.contains("Temperature")) {
                    return new float[] { 0.0f, 0.0f, 1.0f };
                }
                return new float[] { 0.1f, 0.99f, 0.0f };
            }

            @Override
            public float[] embedQuery(String query) {
                return query.contains("temperature") ? new float[] { 0.0f, 0.0f, 1.0f }
                        : new float[] { 1.0f, 0.0f, 0.0f };
            }
        };
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, stubEmbedder, null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        List<ScoredItem> queryResults = index.search(
                new ParsedUtterance(Intent.QUERY_STATE, 0.95f, "temperature", "living room", null, false),
                "What is the temperature in the living room?", Locale.ENGLISH, 5, null);
        assertFalse(queryResults.isEmpty());
        assertEquals("SII_LivingRoom_Thermostat_Temp", queryResults.getFirst().item().getName());

        List<ScoredItem> allResults = index.search(
                new ParsedUtterance(Intent.TURN_OFF, 0.95f, "lights", "kitchen", null, true),
                "Turn off all lights in the kitchen", Locale.ENGLISH, 5, null);
        assertFalse(allResults.isEmpty());
        assertTrue(allResults.stream().noneMatch(r -> r.item().getName().equals("SII_LivingRoom_Thermostat_Temp")));
    }

    @Test
    public void rejectsCandidatesNotNamedByTheUtterance() {
        registerItems(createHomeItems());

        TextEmbedder uniformEmbedder = new TextEmbedder() {
            @Override
            public float[] embedDocument(String title, String content) {
                return new float[] { 1.0f };
            }

            @Override
            public float[] embedQuery(String query) {
                return new float[] { 1.0f };
            }
        };
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder, null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        // Only the location is named: no item may be chosen even though all candidates are equally similar
        assertTrue(index.search(new ParsedUtterance(Intent.QUERY_STATE, 0.9f, null, "kitchen", null, false),
                "Is it too dark in the kitchen?", Locale.ENGLISH, 5, null).isEmpty());
        // Two spots are named equally well: the request is ambiguous
        assertTrue(index.search(new ParsedUtterance(Intent.TURN_ON, 0.9f, "hallway spot", null, null, false),
                "Turn on the hallway spot", Locale.ENGLISH, 5, null).isEmpty());
        // The fully named "Kitchen Light" is preferred over the "Kitchen Counter Light"
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "light", "kitchen", null, false),
                "Turn on the light in the kitchen", "SII_Kitchen_Light_Power");
        // A state query must be fully explained by the item: the temperature item does not explain "sun"
        assertTopMatch(index, new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "temperature", "living room", null, false),
                "What is the temperature in the living room?", "SII_LivingRoom_Thermostat_Temp");
        assertTrue(index.search(new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "temperature", null, null, false),
                "What is the temperature of the sun?", Locale.ENGLISH, 5, null).isEmpty());
        // Naming the counter light selects it
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "counter light", "kitchen", null, false),
                "Turn on the counter light in the kitchen", "SII_Kitchen_Counter_Light");
    }

    @Test
    public void removingALocationGroupRemovesItFromItsMembers() {
        TestItemProvider provider = createHomeItems();
        registerItems(provider);
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.activate();
        try {
            // The item names include their room, so use the floor, which only the location hierarchy names
            ParsedUtterance parsed = new ParsedUtterance(Intent.TURN_ON, 0.9f, "ceiling light", "ground floor", null,
                    false);
            String utterance = "Turn on the ceiling light on the ground floor";
            assertTopMatch(index, parsed, utterance, "SII_LivingRoom_CeilingLight_Brightness");

            provider.remove("SII_GroundFloor");
            waitForAssert(() -> assertNull(itemRegistry.get("SII_GroundFloor")));

            // The registry has already emptied the removed group, but the items below it must not keep its location
            assertTrue(index.search(parsed, utterance, Locale.ENGLISH, 5, null).isEmpty());
            assertTopMatch(index,
                    new ParsedUtterance(Intent.TURN_ON, 0.9f, "ceiling light", "living room", null, false),
                    "Turn on the ceiling light in the living room", "SII_LivingRoom_CeilingLight_Brightness");
        } finally {
            index.deactivate();
        }
    }

    @Test
    public void followsItemAccessChanges() {
        registerItems(createHomeItems());
        ManagedMetadataProvider metadataProvider = Objects.requireNonNull(getService(ManagedMetadataProvider.class));
        MetadataKey counterLightAccess = new MetadataKey(ItemPermissionResolver.VOICE_SYSTEM_NAMESPACE,
                "SII_Kitchen_Counter_Light");
        metadataProvider.add(
                new Metadata(counterLightAccess, "", Map.of(ItemPermissionResolver.PERMISSION_PROPERTY, "NO_ACCESS")));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        try {
            index.activate();
            int accessibleSize = index.size();
            ParsedUtterance parsed = new ParsedUtterance(Intent.TURN_ON, 0.9f, "counter light", "kitchen", null, false);
            String utterance = "Turn on the counter light in the kitchen";
            assertTrue(index.search(parsed, utterance, Locale.ENGLISH, 5, null).stream()
                    .noneMatch(match -> match.item().getName().equals("SII_Kitchen_Counter_Light")));

            metadataProvider.remove(counterLightAccess);
            waitForAssert(() -> assertEquals(accessibleSize + 1, index.size()));
            assertTopMatch(index, parsed, utterance, "SII_Kitchen_Counter_Light");

            metadataProvider.add(new Metadata(counterLightAccess, "",
                    Map.of(ItemPermissionResolver.PERMISSION_PROPERTY, "NO_ACCESS")));
            waitForAssert(() -> assertEquals(accessibleSize, index.size()));
            assertTrue(index.search(parsed, utterance, Locale.ENGLISH, 5, null).stream()
                    .noneMatch(match -> match.item().getName().equals("SII_Kitchen_Counter_Light")));
        } finally {
            index.deactivate();
            metadataProvider.remove(counterLightAccess);
        }
    }

    @Test
    public void indexesOnlyLabeledItems() {
        registerItems(createHomeItems());
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        // Semantic container groups without a base item and the unlabeled switch are not indexed
        assertEquals(8, index.size());
    }

    @Test
    public void allScopeCommandsTheMatchedItemsRatherThanAHouseWideGroup() {
        GroupItem basement = new GroupItem("SII_Basement");
        basement.setLabel("Basement");
        basement.addTag("Basement");

        GroupItem allLights = new GroupItem("SII_AllLights", new SwitchItem("SII_AllLights_base"),
                new GroupFunction.Equality());
        allLights.setLabel("All Lights");

        SwitchItem workbenchLight = new SwitchItem("SII_Workbench_Light");
        workbenchLight.setLabel("Workbench Light");
        workbenchLight.addTag("Light");
        workbenchLight.addGroupName("SII_Basement");
        workbenchLight.addGroupName("SII_AllLights");

        SwitchItem shelfLight = new SwitchItem("SII_Shelf_Light");
        shelfLight.setLabel("Shelf Light");
        shelfLight.addTag("Light");
        shelfLight.addGroupName("SII_Basement");
        shelfLight.addGroupName("SII_AllLights");

        SwitchItem porchLight = new SwitchItem("SII_Porch_Light");
        porchLight.setLabel("Porch Light");
        porchLight.addTag("Light");
        porchLight.addGroupName("SII_AllLights");

        registerItems(new TestItemProvider().add(basement).add(allLights).add(workbenchLight).add(shelfLight)
                .add(porchLight));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        // Both basement lights belong to the group of all lights, which must not be commanded in their place
        List<String> matches = index
                .search(new ParsedUtterance(Intent.TURN_OFF, 0.9f, "lights", "basement", null, true),
                        "Turn off all lights in the basement", Locale.ENGLISH, 5, null)
                .stream().map(match -> match.item().getName()).sorted().toList();
        assertEquals(List.of("SII_Shelf_Light", "SII_Workbench_Light"), matches);
    }

    @Test
    public void allScopeStateQueryMustBeExplainedByTheItems() {
        registerItems(createHomeItems());
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        // "warm" names a temperature, but no item explains "planets"
        assertTrue(index.search(new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "planets", null, null, true),
                "How warm are all the planets?", Locale.ENGLISH, 5, null).isEmpty());
        // The plural "temperatures" is explained by the temperature item
        List<ScoredItem> matches = index.search(
                new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "temperatures", null, null, true),
                "Tell me all the temperatures", Locale.ENGLISH, 5, null);
        assertEquals(List.of("SII_LivingRoom_Thermostat_Temp"),
                matches.stream().map(match -> match.item().getName()).toList());
    }

    @Test
    public void playRequestMustBeExplainedByThePlayer() {
        GroupItem kitchen = new GroupItem("SII_Kitchen");
        kitchen.setLabel("Kitchen");
        kitchen.addTag("Kitchen");

        GroupItem office = new GroupItem("SII_Office");
        office.setLabel("Office");
        office.addTag("Office");

        PlayerItem kitchenSpeaker = new PlayerItem("SII_Kitchen_Speaker");
        kitchenSpeaker.setLabel("Speaker");
        kitchenSpeaker.addTag("MediaControl");
        kitchenSpeaker.addGroupName("SII_Kitchen");

        PlayerItem officeSpeaker = new PlayerItem("SII_Office_Speaker");
        officeSpeaker.setLabel("Speaker");
        officeSpeaker.addTag("MediaControl");
        officeSpeaker.addGroupName("SII_Office");

        registerItems(new TestItemProvider().add(kitchen).add(office).add(kitchenSpeaker).add(officeSpeaker));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        assertTopMatch(index, new ParsedUtterance(Intent.PLAY, 0.9f, "music", "kitchen", null, false),
                "Play some music in the kitchen", "SII_Kitchen_Speaker");
        assertTopMatch(index, new ParsedUtterance(Intent.PLAY, 0.9f, "music", null, null, false), "Play us some music",
                "SII_Office", "SII_Office_Speaker");
        assertTopMatch(index, new ParsedUtterance(Intent.PLAY, 0.9f, "music", "kitchen", null, false),
                "Continue the music in the kitchen", "SII_Kitchen_Speaker");
        // Playing the speaker would drop what to play
        assertNull(topMatch(index, new ParsedUtterance(Intent.PLAY, 0.9f, "speaker", "kitchen", null, false),
                "Play Taylor Swift on the kitchen speaker"));
        ParsedUtterance allSpeakers = new ParsedUtterance(Intent.PLAY, 0.9f, "speakers", null, null, true);
        assertEquals(List.of("SII_Kitchen_Speaker", "SII_Office_Speaker"),
                index.search(allSpeakers, "Play music on all speakers", Locale.ENGLISH, 5, null).stream()
                        .map(match -> match.item().getName()).sorted().toList());
        assertTrue(index.search(allSpeakers, "Play Taylor Swift on all speakers", Locale.ENGLISH, 5, null).isEmpty());

        SemanticItemIndex germanIndex = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.GERMAN);
        germanIndex.rebuildIndex();
        ParsedUtterance kitchenMusic = new ParsedUtterance(Intent.PLAY, 0.9f, "Musik", "Küche", null, false);
        for (String utterance : List.of("Spiel etwas Musik in der Küche",
                "Kannst du meine Musik in der Küche wieder abspielen")) {
            List<ScoredItem> matches = germanIndex.search(kitchenMusic, utterance, Locale.GERMAN, 5, null);
            assertFalse(matches.isEmpty(), utterance);
            assertEquals("SII_Kitchen_Speaker", matches.getFirst().item().getName(), utterance);
        }
        assertTrue(
                germanIndex
                        .search(new ParsedUtterance(Intent.PLAY, 0.9f, "Lautsprecher", "Küche", null, false),
                                "Spiel Taylor Swift auf dem Lautsprecher in der Küche", Locale.GERMAN, 5, null)
                        .isEmpty());
    }

    @Test
    public void findsTheOptionAPlayRequestNames() {
        GroupItem kitchen = new GroupItem("SII_Kitchen");
        kitchen.setLabel("Kitchen");
        kitchen.addTag("Kitchen");

        GroupItem office = new GroupItem("SII_Office");
        office.setLabel("Office");
        office.addTag("Office");

        GroupItem livingRoom = new GroupItem("SII_LivingRoom");
        livingRoom.setLabel("Living Room");
        livingRoom.addTag("LivingRoom");

        TestItemProvider provider = new TestItemProvider().add(kitchen).add(office).add(livingRoom);
        for (GroupItem location : List.of(kitchen, office, livingRoom)) {
            GroupItem speaker = new GroupItem(location.getName() + "_Speaker");
            speaker.setLabel(location.getLabel() + " Speaker");
            speaker.addTag("Speaker");
            speaker.addGroupName(location.getName());

            PlayerItem player = new PlayerItem(speaker.getName() + "_Playback");
            player.setLabel("Playback");
            player.addTag("MediaControl");
            player.addGroupName(speaker.getName());

            StringItem favorite = new StringItem(speaker.getName() + "_Favorite");
            favorite.setLabel("Favorite");
            favorite.addTag("MediaControl");
            favorite.addGroupName(speaker.getName());
            provider.add(speaker).add(player).add(favorite);
        }
        provider.withCommandDescription("SII_Kitchen_Speaker_Favorite",
                CommandDescriptionBuilder.create().withCommandOption(new CommandOption("fav1", "Top Hits"))
                        .withCommandOption(new CommandOption("fav2", "Morning Jazz"))
                        .withCommandOption(new CommandOption("fav4", "Music"))
                        .withCommandOption(new CommandOption("fav6", "Chillwave Radio")).build());
        provider.withCommandDescription("SII_Office_Speaker_Favorite",
                CommandDescriptionBuilder.create().withCommandOption(new CommandOption("fav1", "Top Hits"))
                        .withCommandOption(new CommandOption("fav3", "BBC Radio Four")).build());
        provider.withCommandDescription("SII_LivingRoom_Speaker_Favorite",
                CommandDescriptionBuilder.create().withCommandOption(new CommandOption("fav1", "Top Hits"))
                        .withCommandOption(new CommandOption("fav5", "Classic Rock")).build());

        StringItem preset = new StringItem("SII_LivingRoom_Speaker_Preset");
        preset.setLabel("Preset");
        preset.addTag("MediaControl");
        preset.addGroupName("SII_LivingRoom_Speaker");
        provider.add(preset).withCommandDescription(preset.getName(),
                CommandDescriptionBuilder.create().withCommandOption(new CommandOption("p1", "Classic Rock")).build());

        NumberItem officePreset = new NumberItem("SII_Office_Speaker_Preset");
        officePreset.setLabel("Preset");
        officePreset.addTag("MediaControl");
        officePreset.addGroupName("SII_Office_Speaker");
        provider.add(officePreset).withStateDescription(officePreset.getName(), StateDescriptionFragmentBuilder.create()
                .withOptions(List.of(new StateOption("1", "Coffee House Radio"))).build());

        GroupItem television = new GroupItem("SII_LivingRoom_TV");
        television.setLabel("Living Room TV");
        television.addTag("Television");
        television.addGroupName("SII_LivingRoom");

        PlayerItem remote = new PlayerItem("SII_LivingRoom_TV_Remote");
        remote.setLabel("Remote");
        remote.addTag("MediaControl");
        remote.addGroupName(television.getName());

        StringItem app = new StringItem("SII_LivingRoom_TV_App");
        app.setLabel("App");
        app.addTag("Control");
        app.addGroupName(television.getName());
        provider.add(television).add(remote).add(app).withCommandDescription(app.getName(),
                CommandDescriptionBuilder.create().withCommandOption(new CommandOption("music", "Music")).build());

        StringItem input = new StringItem("SII_Office_Speaker_Input");
        input.setLabel("Input");
        input.addTag("MediaControl");
        input.addGroupName("SII_Office_Speaker");

        GroupItem thermostat = new GroupItem("SII_Office_Thermostat");
        thermostat.setLabel("Thermostat");
        thermostat.addTag("HVAC");
        thermostat.addGroupName("SII_Office");

        StringItem mode = new StringItem("SII_Office_Thermostat_Mode");
        mode.setLabel("Mode");
        mode.addTag("Control");
        mode.addGroupName("SII_Office_Thermostat");

        registerItems(provider.add(input).add(thermostat).add(mode)
                .withCommandDescription("SII_Office_Speaker_Input",
                        CommandDescriptionBuilder.create().withCommandOption(new CommandOption("FM", "Radio")).build())
                .withCommandDescription("SII_Office_Thermostat_Mode",
                        CommandDescriptionBuilder.create().withCommandOption(new CommandOption("eco", "Eco")).build()));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        assertEquals("SII_Kitchen_Speaker_Favorite=Top Hits", playOption(index, "Play Top Hits in the kitchen", null));
        assertEquals("SII_Kitchen_Speaker_Favorite=Morning Jazz",
                playOption(index, "Play Morning Jazz on the kitchen speaker", null));
        assertEquals("SII_Kitchen_Speaker_Favorite=Chillwave Radio",
                playOption(index, "Play chill wave radio in the kitchen", null));
        assertNull(playOption(index, "Play chill waves radio in the kitchen", null));
        // "Radio" of the input leaves "BBC" and "Four" unexplained
        assertEquals("SII_Office_Speaker_Favorite=BBC Radio Four",
                playOption(index, "Play BBC Radio Four in the office", null));
        assertEquals("SII_Office_Speaker_Input=Radio", playOption(index, "Play the radio in the office", null));
        // Word matching skips the "2"
        assertNull(playOption(index, "Play Radio 2 in the office", null));
        assertEquals("SII_Office_Speaker_Preset=Coffee House Radio",
                playOption(index, "Play Coffee House Radio in the office", null));
        assertNull(playOption(index, "Stop playing Top Hits in the kitchen", null));
        // Only the kitchen has Morning Jazz. "Here" still means the speaker's room.
        assertEquals("SII_Kitchen_Speaker_Favorite=Morning Jazz",
                playOption(index, "Play Morning Jazz here", "SII_Kitchen"));
        assertNull(playOption(index, "Play Morning Jazz here", "SII_Office"));
        assertNull(playOption(index, "Play Morning Jazz here", null));
        // All speakers have Top Hits. The speaker's location decides.
        assertNull(playOption(index, "Play Top Hits", null));
        assertEquals("SII_Office_Speaker_Favorite=Top Hits", playOption(index, "Play Top Hits", "SII_Office"));
        ParsedUtterance thisRoom = new ParsedUtterance(Intent.PLAY, 0.9f, null, "this room", null, false);
        assertEquals("SII_Kitchen_Speaker_Favorite=Top Hits",
                playOption(index, thisRoom, "Play Top Hits in this room", "SII_Kitchen"));
        assertNull(playOption(index, thisRoom, "Play Top Hits in this room", null));
        ParsedUtterance allSpeakers = new ParsedUtterance(Intent.PLAY, 0.9f, null, null, null, true);
        assertNull(playOption(index, allSpeakers, "Play Top Hits on all speakers", "SII_Office"));
        assertNull(playOption(index, "Play Morning Jazz in the office", null));
        assertNull(playOption(index, "Play Top Hits and Taylor Swift in the kitchen", null));
        // The thermostat has no player
        assertNull(playOption(index, "Play Eco in the office", null));
        // "Music" names the speaker itself
        assertNull(playOption(index, "Play music in the kitchen", null));
        // "Music" names the TV's player too
        assertNull(playOption(index, "Play music in the living room", null));
        // The favorite and the preset both have it
        assertNull(playOption(index, "Play Classic Rock in the living room", null));

        ManagedMetadataProvider metadataProvider = Objects.requireNonNull(getService(ManagedMetadataProvider.class));
        MetadataKey presetAccess = new MetadataKey(ItemPermissionResolver.VOICE_SYSTEM_NAMESPACE, preset.getName());
        try {
            metadataProvider.add(
                    new Metadata(presetAccess, "", Map.of(ItemPermissionResolver.PERMISSION_PROPERTY, "READ_ONLY")));
            waitForAssert(() -> assertEquals(ItemPermission.READ_ONLY,
                    permissionResolver.getPermission(Objects.requireNonNull(itemRegistry.get(preset.getName())))));
            assertEquals("SII_LivingRoom_Speaker_Favorite=Classic Rock",
                    playOption(index, "Play Classic Rock in the living room", null));
        } finally {
            metadataProvider.remove(presetAccess);
        }

        SemanticItemIndex germanIndex = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.GERMAN);
        germanIndex.rebuildIndex();
        PlayOption playOption = germanIndex.findPlayOption(
                new ParsedUtterance(Intent.PLAY, 0.9f, null, null, null, false), "Spiel Top Hits in der Küche",
                Locale.GERMAN, null);
        assertNotNull(playOption);
        assertEquals("SII_Kitchen_Speaker_Favorite", playOption.item().getName());
    }

    private static @Nullable String playOption(SemanticItemIndex index, String utterance,
            @Nullable String speakerLocation) {
        return playOption(index, new ParsedUtterance(Intent.PLAY, 0.9f, null, null, null, false), utterance,
                speakerLocation);
    }

    private static @Nullable String playOption(SemanticItemIndex index, ParsedUtterance parsed, String utterance,
            @Nullable String speakerLocation) {
        PlayOption playOption = index.findPlayOption(parsed, utterance, Locale.ENGLISH, speakerLocation);
        return playOption != null ? playOption.item().getName() + "=" + playOption.label() : null;
    }

    @Test
    public void prefersItemsInTheSpeakerLocation() {
        GroupItem frontOffice = new GroupItem("SII_FrontOffice");
        frontOffice.setLabel("Front Office");
        frontOffice.addTag("Office");

        GroupItem backOffice = new GroupItem("SII_BackOffice");
        backOffice.setLabel("Back Office");
        backOffice.addTag("Office");

        SwitchItem frontLight = new SwitchItem("SII_Light_A");
        frontLight.setLabel("Ceiling Light");
        frontLight.addTag("Light");
        frontLight.addGroupName("SII_FrontOffice");

        SwitchItem backLight = new SwitchItem("SII_Light_B");
        backLight.setLabel("Ceiling Light");
        backLight.addTag("Light");
        backLight.addGroupName("SII_BackOffice");

        SwitchItem leftReadingLight = new SwitchItem("SII_Reading_Light_Left");
        leftReadingLight.setLabel("Left Reading Light");
        leftReadingLight.addTag("Light");
        leftReadingLight.addGroupName("SII_BackOffice");

        SwitchItem rightReadingLight = new SwitchItem("SII_Reading_Light_Right");
        rightReadingLight.setLabel("Right Reading Light");
        rightReadingLight.addTag("Light");
        rightReadingLight.addGroupName("SII_BackOffice");

        GroupItem den = new GroupItem("SII_Den");
        den.setLabel("Den");
        den.addTag("Room");

        SwitchItem denReadingLight = new SwitchItem("SII_Den_Reading_Light");
        denReadingLight.setLabel("Reading Light");
        denReadingLight.addTag("Light");
        denReadingLight.addGroupName("SII_Den");

        SwitchItem porchLight = new SwitchItem("SII_Porch_Light");
        porchLight.setLabel("Porch Light");
        porchLight.addTag("Light");

        NumberItem outdoorTemperature = new NumberItem("Number:Temperature", "SII_Outdoor_Temperature", unitProvider);
        outdoorTemperature.setLabel("Temperature");
        outdoorTemperature.addTag("Measurement");
        outdoorTemperature.addTag("Temperature");

        NumberItem poolTemperature = new NumberItem("Number:Temperature", "SII_Pool_Temperature", unitProvider);
        poolTemperature.setLabel("Pool Temperature");
        poolTemperature.addTag("Measurement");
        poolTemperature.addTag("Temperature");

        NumberItem officeTemperature = new NumberItem("Number:Temperature", "SII_Current_Temperature", unitProvider);
        officeTemperature.setLabel("Current Temperature");
        officeTemperature.addTag("Measurement");
        officeTemperature.addTag("Temperature");
        officeTemperature.addGroupName("SII_BackOffice");

        registerItems(new TestItemProvider().add(frontOffice).add(backOffice).add(frontLight).add(backLight)
                .add(leftReadingLight).add(rightReadingLight).add(den).add(denReadingLight).add(porchLight)
                .add(outdoorTemperature).add(poolTemperature).add(officeTemperature));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        ParsedUtterance ceilingLight = new ParsedUtterance(Intent.TURN_ON, 0.9f, "ceiling light", null, null, false);
        String utterance = "Turn on the ceiling light";
        assertTrue(index.search(ceilingLight, utterance, Locale.ENGLISH, 5, null).isEmpty());
        assertTopMatch(index, ceilingLight, utterance, "SII_BackOffice", "SII_Light_B");
        assertTrue(index.search(ceilingLight, utterance, Locale.ENGLISH, 5, "SII_Unknown").isEmpty());

        // A spoken location naming both offices is decided by the speaker's location
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "ceiling light", "office", null, false),
                "Turn on the ceiling light in the office", "SII_FrontOffice", "SII_Light_A");
        // A spoken location naming one office wins over the speaker's location
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "ceiling light", "front office", null, false),
                "Turn on the ceiling light in the front office", "SII_BackOffice", "SII_Light_A");
        // An item in the speaker's location wins over one elsewhere that covers more of its label
        ParsedUtterance temperature = new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "temperature", null, null, false);
        assertTopMatch(index, temperature, "What is the temperature?", "SII_BackOffice", "SII_Current_Temperature");
        assertTopMatch(index, temperature, "What is the temperature?", "SII_FrontOffice", "SII_Outdoor_Temperature");
        // Without a device slot, the words of the value do not need to be explained
        assertTopMatch(index, new ParsedUtterance(Intent.SET_VALUE, 0.9f, null, null, "21 degrees", false),
                "Set the temperature to 21 degrees", "SII_BackOffice", "SII_Current_Temperature");
        // The device slot misses "porch". The only light in the front office does not explain it.
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "light", null, null, false),
                "Turn on the porch light", "SII_FrontOffice", "SII_Porch_Light");
        // The thermometer in the back office does not explain "pool"
        assertTopMatch(index, new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "temperature", null, null, false),
                "What is the pool temperature?", "SII_BackOffice", "SII_Pool_Temperature");
        // Nor does it explain "night", which no item explains
        assertTrue(index.search(new ParsedUtterance(Intent.TURN_ON, 0.9f, "night light", null, null, false),
                "Turn on the night light", Locale.ENGLISH, 5, "SII_FrontOffice").isEmpty());
        // Items named equally well within the speaker's location remain ambiguous
        assertTrue(index.search(new ParsedUtterance(Intent.TURN_ON, 0.9f, "reading light", null, null, false),
                "Turn on the reading light", Locale.ENGLISH, 5, "SII_BackOffice").isEmpty());
        // The den's reading light is named better but only chosen from a location without a reading light
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "reading light", null, null, false),
                "Turn on the reading light", "SII_FrontOffice", "SII_Den_Reading_Light");

        // "All" requests cover the whole home
        List<String> allLights = index.search(new ParsedUtterance(Intent.TURN_OFF, 0.9f, "lights", null, null, true),
                "Turn off all lights", Locale.ENGLISH, 5, "SII_BackOffice").stream()
                .map(match -> match.item().getName()).toList();
        assertTrue(allLights.containsAll(List.of("SII_Light_A", "SII_Light_B", "SII_Porch_Light")),
                allLights.toString());

        // "This room" and "here" mean the speaker's location. Stage 1 may leave "this" out of the location.
        ParsedUtterance ceilingLightHere = new ParsedUtterance(Intent.TURN_ON, 0.9f, "ceiling light", "room", null,
                false);
        assertTopMatch(index, ceilingLightHere, "Turn on the ceiling light in this room", "SII_FrontOffice",
                "SII_Light_A");
        assertTopMatch(index, new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "temperature", "this room", null, false),
                "What is the temperature in this room?", "SII_BackOffice", "SII_Current_Temperature");
        // Unlike other requests, it never falls back to the whole home
        ParsedUtterance poolTemperatureHere = new ParsedUtterance(Intent.QUERY_STATE, 0.9f, "pool temperature", "here",
                null, false);
        assertTrue(index
                .search(poolTemperatureHere, "What is the pool temperature here?", Locale.ENGLISH, 5, "SII_BackOffice")
                .isEmpty());
        assertTrue(index.search(new ParsedUtterance(Intent.TURN_ON, 0.9f, "porch light", "here", null, false),
                "Turn on the porch light here", Locale.ENGLISH, 5, "SII_FrontOffice").isEmpty());
        // It is rejected if the speaker's location is unknown
        assertTrue(index.search(ceilingLightHere, "Turn on the ceiling light in this room", Locale.ENGLISH, 5, null)
                .isEmpty());
        assertTrue(index.search(poolTemperatureHere, "What is the pool temperature here?", Locale.ENGLISH, 5, null)
                .isEmpty());
        // "All" requests are limited to the speaker's location too
        ParsedUtterance allLightsHere = new ParsedUtterance(Intent.TURN_OFF, 0.9f, "lights", "here", null, true);
        List<String> lightsHere = index
                .search(allLightsHere, "Turn off all lights here", Locale.ENGLISH, 5, "SII_BackOffice").stream()
                .map(match -> match.item().getName()).toList();
        assertTrue(lightsHere.contains("SII_Light_B"), lightsHere.toString());
        assertFalse(lightsHere.contains("SII_Light_A") || lightsHere.contains("SII_Porch_Light"),
                lightsHere.toString());
        assertTrue(index.search(allLightsHere, "Turn off all lights here", Locale.ENGLISH, 5, null).isEmpty());
    }

    @Test
    public void leavesOutFloorWordsOfTheSpeakerLocation() {
        registerItems(createGroundFloorShades());
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        assertTopMatch(index, new ParsedUtterance(Intent.CLOSE, 0.9f, "shade", null, null, false), "Close the shade",
                "SII_Office", "SII_Shade_A");
        assertEquals(Set.of("SII_Shade_A"),
                names(index.findInLocation(Intent.CLOSE, "office shades", Locale.ENGLISH, "SII_Office")));
        // The ground floor has more shades than the one in the office
        assertTrue(index.search(new ParsedUtterance(Intent.CLOSE, 0.9f, "ground floor shade", null, null, false),
                "Close the ground floor shade", Locale.ENGLISH, 5, "SII_Office").isEmpty());
        assertTrue(index.findInLocation(Intent.CLOSE, "ground floor shades", Locale.ENGLISH, "SII_Office").isEmpty());
        assertTrue(index.search(new ParsedUtterance(Intent.CLOSE, 0.9f, "shade", "ground floor", null, false),
                "Close the shade on the ground floor", Locale.ENGLISH, 5, "SII_Office").isEmpty());
    }

    @Test
    public void findsItemsDeepBelowTheSpeakerLocation() {
        // The shade is in the blinds of a kitchen window, four groups below the floor
        GroupItem window = new GroupItem("SII_Window");
        window.addTag("Window");
        window.addGroupName("SII_Kitchen");
        GroupItem blinds = new GroupItem("SII_Blinds");
        blinds.addTag("Blinds");
        blinds.addGroupName("SII_Window");
        RollershutterItem deepShade = new RollershutterItem("SII_Shade_C");
        deepShade.setLabel("Roller Shade");
        deepShade.addGroupName("SII_Blinds");
        RollershutterItem otherShade = new RollershutterItem("SII_Shade_D");
        otherShade.setLabel("Roller Shade");
        registerItems(createGroundFloorShades().add(window).add(blinds).add(deepShade).add(otherShade));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        assertTopMatch(index, new ParsedUtterance(Intent.CLOSE, 0.9f, "roller shade", null, null, false),
                "Close the roller shade", "SII_Ground_Floor", "SII_Shade_C");
    }

    private TestItemProvider createGroundFloorShades() {
        GroupItem groundFloor = new GroupItem("SII_Ground_Floor");
        groundFloor.setLabel("Ground Floor");
        groundFloor.addTag("GroundFloor");

        GroupItem office = new GroupItem("SII_Office");
        office.setLabel("Office");
        office.addTag("Office");
        office.addGroupName("SII_Ground_Floor");

        GroupItem kitchen = new GroupItem("SII_Kitchen");
        kitchen.setLabel("Kitchen");
        kitchen.addTag("Kitchen");
        kitchen.addGroupName("SII_Ground_Floor");

        RollershutterItem officeShade = new RollershutterItem("SII_Shade_A");
        officeShade.setLabel("Shade");
        officeShade.addGroupName("SII_Office");

        RollershutterItem kitchenShade = new RollershutterItem("SII_Shade_B");
        kitchenShade.setLabel("Shade");
        kitchenShade.addGroupName("SII_Kitchen");

        return new TestItemProvider().add(groundFloor).add(office).add(kitchen).add(officeShade).add(kitchenShade);
    }

    @Test
    public void appliesItemChangesDuringTheInitialBuild() throws Exception {
        TestItemProvider provider = createHomeItems();
        registerItems(provider);
        CountDownLatch embedding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean firstEmbedding = new AtomicBoolean(true);
        TextEmbedder blockingEmbedder = new TextEmbedder() {
            @Override
            public float[] embedDocument(String title, String content) {
                if (firstEmbedding.getAndSet(false)) {
                    embedding.countDown();
                    try {
                        release.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return new float[] { 1.0f };
            }

            @Override
            public float[] embedQuery(String query) {
                return new float[] { 1.0f };
            }
        };
        ExecutorService indexExecutor = Executors.newSingleThreadExecutor();
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, blockingEmbedder, indexExecutor, () -> Locale.ENGLISH);
        try {
            CompletableFuture<Void> activation = CompletableFuture.runAsync(index::activate);
            assertTrue(embedding.await(30, TimeUnit.SECONDS));

            // Change the registry while the index is being built from a snapshot of it
            provider.remove("SII_Kitchen_Counter_Light");
            SwitchItem garageLight = new SwitchItem("SII_Garage_Light");
            garageLight.setLabel("Garage Light");
            provider.add(garageLight);
            release.countDown();
            activation.get(30, TimeUnit.SECONDS);

            waitForAssert(() -> assertTopMatch(index,
                    new ParsedUtterance(Intent.TURN_ON, 0.9f, "garage light", null, null, false),
                    "Turn on the garage light", "SII_Garage_Light"));
            waitForAssert(() -> assertTrue(index
                    .search(new ParsedUtterance(Intent.TURN_ON, 0.9f, "counter light", null, null, false),
                            "Turn on the counter light", Locale.ENGLISH, 5, null)
                    .stream().noneMatch(match -> match.item().getName().equals("SII_Kitchen_Counter_Light"))));
            assertNull(itemRegistry.get("SII_Kitchen_Counter_Light"));
        } finally {
            release.countDown();
            index.deactivate();
            indexExecutor.shutdownNow();
        }
    }

    @Test
    public void reindexesWhenTheLocaleChanges() {
        registerItems(createHomeItems());
        AtomicReference<Locale> locale = new AtomicReference<>(Locale.ENGLISH);
        AtomicInteger embeddings = new AtomicInteger();
        TextEmbedder countingEmbedder = new TextEmbedder() {
            @Override
            public float[] embedDocument(String title, String content) {
                embeddings.incrementAndGet();
                return new float[] { 1.0f };
            }

            @Override
            public float[] embedQuery(String query) {
                return new float[] { 1.0f };
            }
        };
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, countingEmbedder, null, locale::get);
        index.rebuildIndex();
        int indexed = embeddings.get();
        assertEquals(index.size(), indexed);

        ParsedUtterance parsed = new ParsedUtterance(Intent.TURN_ON, 0.9f, "light", "kitchen", null, false);
        index.search(parsed, "Turn on the light in the kitchen", Locale.ENGLISH, 5, null);
        assertEquals(indexed, embeddings.get());

        // Option labels are read in the system language. Changing it reads them again. Items whose text did not
        // change keep their embeddings.
        locale.set(Locale.GERMAN);
        index.search(parsed, "Turn on the light in the kitchen", Locale.ENGLISH, 5, null);
        assertEquals(Locale.GERMAN, index.locale());
        assertEquals(indexed, embeddings.get());
    }

    @Test
    public void findsAllMatchingItemsInALocation() {
        GroupItem study = new GroupItem("SII_Study");
        study.setLabel("Study");
        study.addTag("Room");

        GroupItem studyLights = new GroupItem("SII_Study_Lights", new SwitchItem("SII_Study_Lights_base"),
                new GroupFunction.Equality());
        studyLights.setLabel("Study Lights");
        studyLights.addTag("Light");
        studyLights.addGroupName("SII_Study");

        SwitchItem deskLight = new SwitchItem("SII_Study_Desk_Light");
        deskLight.setLabel("Desk Light");
        deskLight.addTag("Light");
        deskLight.addGroupName("SII_Study_Lights");

        DimmerItem floorLamp = new DimmerItem("SII_Study_Floor_Lamp");
        floorLamp.setLabel("Floor Lamp");
        floorLamp.addTag("Control");
        floorLamp.addTag("Light");
        floorLamp.addGroupName("SII_Study");
        floorLamp.setState(PercentType.ZERO);

        DimmerItem ceilingLight = new DimmerItem("SII_Study_Ceiling_Light");
        ceilingLight.setLabel("Ceiling Light");
        ceilingLight.addTag("Light");
        ceilingLight.addGroupName("SII_Study");
        ceilingLight.setState(new PercentType(40));

        SwitchItem readingLamp = new SwitchItem("SII_Study_Reading_Lamp");
        readingLamp.setLabel("Reading Lamp");
        readingLamp.addTag("Lightbulb");
        readingLamp.addGroupName("SII_Study");

        SwitchItem deskLamp = new SwitchItem("SII_Study_Desk_Lamp");
        deskLamp.setLabel("Desk Lamp");
        deskLamp.addGroupName("SII_Study");

        GroupItem shelfLights = new GroupItem("SII_Study_Shelf_Lights", new SwitchItem("SII_Study_Shelf_Lights_base"));
        shelfLights.setLabel("Shelf Lights");
        shelfLights.addTag("Light");
        shelfLights.addGroupName("SII_Study");

        SwitchItem shelfLight = new SwitchItem("SII_Study_Shelf_Light_1");
        shelfLight.addGroupName("SII_Study_Shelf_Lights");

        GroupItem wallSwitch = new GroupItem("SII_Study_Wall_Switch");
        wallSwitch.setLabel("Wall Light");
        wallSwitch.addTag("Lightbulb");
        wallSwitch.addGroupName("SII_Study");

        SwitchItem childLock = new SwitchItem("SII_Study_Child_Lock");
        childLock.setLabel("Child Lock");
        childLock.addTag("Switch");
        childLock.addGroupName("SII_Study_Wall_Switch");

        DimmerItem barLevel = new DimmerItem("SII_Study_Light_Bar_Level");
        barLevel.setLabel("Color Level Control");
        barLevel.addTag("Point");
        barLevel.addGroupName("SII_Study");

        DimmerItem lampTemperature = new DimmerItem("SII_Study_Lamp_Temp");
        lampTemperature.setLabel("Lamp Temp");
        lampTemperature.addTag("Light");
        lampTemperature.addGroupName("SII_Study");

        DimmerItem ceilingColorTemperature = new DimmerItem("SII_Study_Ceiling_Color_Temperature");
        ceilingColorTemperature.setLabel("Ceiling Light Color");
        ceilingColorTemperature.addTag("Control");
        ceilingColorTemperature.addTag("ColorTemperature");
        ceilingColorTemperature.addGroupName("SII_Study");

        DimmerItem barColorTemperature = new DimmerItem("SII_Study_Bar_Color_Temperature");
        barColorTemperature.setLabel("Color Temperature");
        barColorTemperature.addTag("Point");
        barColorTemperature.addGroupName("SII_Study");

        NumberItem temperature = new NumberItem("Number:Temperature", "SII_Study_Temperature", unitProvider);
        temperature.setLabel("Temperature");
        temperature.addTag("Measurement");
        temperature.addTag("Temperature");
        temperature.addGroupName("SII_Study");

        NumberItem heatSetpoint = new NumberItem("Number:Temperature", "SII_Study_Heat_Setpoint", unitProvider);
        heatSetpoint.setLabel("Heat Setpoint");
        heatSetpoint.addTag("Setpoint");
        heatSetpoint.addTag("Temperature");
        heatSetpoint.addGroupName("SII_Study");
        heatSetpoint.setState(new QuantityType<>("20 °C"));

        NumberItem coolSetpoint = new NumberItem("Number:Temperature", "SII_Study_Cool_Setpoint", unitProvider);
        coolSetpoint.setLabel("Cool Setpoint");
        coolSetpoint.addTag("Setpoint");
        coolSetpoint.addTag("Temperature");
        coolSetpoint.addGroupName("SII_Study");
        coolSetpoint.setState(new QuantityType<>("24 °C"));

        NumberItem floorSetpoint = new NumberItem("Number:Temperature", "SII_Study_Floor_Setpoint", unitProvider);
        floorSetpoint.setLabel("Floor Heating Setpoint");
        floorSetpoint.addTag("Setpoint");
        floorSetpoint.addTag("Temperature");
        floorSetpoint.addGroupName("SII_Study");

        NumberItem calibration = new NumberItem("Number:Temperature", "SII_Study_Calibration", unitProvider);
        calibration.setLabel("Temperature Calibration");
        calibration.addGroupName("SII_Study");
        calibration.setState(new QuantityType<>("0 °C"));

        NumberItem colorTemperature = new NumberItem("Number:Temperature", "SII_Study_Floor_Lamp_ColorTemperature",
                unitProvider);
        colorTemperature.setLabel("Floor Lamp");
        colorTemperature.addGroupName("SII_Study");

        GroupItem receiver = new GroupItem("SII_Study_Receiver");
        receiver.setLabel("Receiver");
        receiver.addTag("Receiver");
        receiver.addGroupName("SII_Study");

        DimmerItem volume = new DimmerItem("SII_Study_Volume");
        volume.setLabel("Volume");
        volume.addTag("Point");
        volume.addGroupName("SII_Study_Receiver");
        volume.setState(new PercentType(20));

        DimmerItem slaveVolume = new DimmerItem("SII_Study_Slave_Volume");
        slaveVolume.setLabel("Slave Volume");
        slaveVolume.addTag("Point");
        slaveVolume.addGroupName("SII_Study_Receiver");
        slaveVolume.setState(new PercentType(20));

        PlayerItem player = new PlayerItem("SII_Study_Player");
        player.setLabel("Speaker");
        player.addTag("Control");
        player.addTag("MediaControl");
        player.addGroupName("SII_Study");

        SwitchItem hallLight = new SwitchItem("SII_Hall_Light");
        hallLight.setLabel("Hall Light");
        hallLight.addTag("Light");

        registerItems(new TestItemProvider().add(study).add(studyLights).add(deskLight).add(floorLamp).add(ceilingLight)
                .add(readingLamp).add(deskLamp).add(shelfLights).add(shelfLight).add(wallSwitch).add(childLock)
                .add(barLevel).add(lampTemperature).add(ceilingColorTemperature).add(barColorTemperature)
                .add(temperature).add(heatSetpoint).add(coolSetpoint).add(floorSetpoint).add(calibration)
                .add(colorTemperature).add(receiver).add(volume).add(slaveVolume).add(player).add(hallLight));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        // The desk light is switched rather than its group. The shelf lights have no label, so their group is
        // switched. The desk lamp has no tag, but its label names a lamp. Left out are color temperatures, the child
        // lock of the wall light, and an item with "light" only in its name.
        Set<String> lights = Set.of("SII_Study_Desk_Light", "SII_Study_Floor_Lamp", "SII_Study_Ceiling_Light",
                "SII_Study_Reading_Lamp", "SII_Study_Desk_Lamp", "SII_Study_Shelf_Lights");
        assertEquals(lights, names(index.findInLocation(Intent.TURN_ON, "light", Locale.ENGLISH, "SII_Study")));
        assertEquals(lights, names(index.findInLocation(Intent.TURN_ON, "licht", Locale.GERMAN, "SII_Study")));
        // Only dimmers can be made brighter. Only the ceiling light's label names a light. The floor lamp is another
        // device and is kept too. The lamp temperature is left out.
        assertEquals(Set.of("SII_Study_Floor_Lamp", "SII_Study_Ceiling_Light"),
                names(index.findInLocation(Intent.INCREASE, "light", Locale.ENGLISH, "SII_Study")));
        // Left out are the thermometer, the color temperatures, the calibration, which is no setpoint, and the floor
        // heating setpoint, whose state is unknown
        assertEquals(Set.of("SII_Study_Heat_Setpoint", "SII_Study_Cool_Setpoint"),
                names(index.findInLocation(Intent.INCREASE, "temperature", Locale.ENGLISH, "SII_Study")));
        assertEquals(Set.of("SII_Study_Volume"),
                names(index.findInLocation(Intent.INCREASE, "volume", Locale.ENGLISH, "SII_Study")));
        assertEquals(Set.of("SII_Study_Player"),
                names(index.findInLocation(Intent.PAUSE, null, Locale.ENGLISH, "SII_Study")));
        assertTrue(index.findInLocation(Intent.TURN_ON, "light", Locale.ENGLISH, "SII_Unknown").isEmpty());
    }

    @Test
    public void switchesThroughOnOrOffOptions() {
        GroupItem office = new GroupItem("SII_Office");
        office.setLabel("Office");
        office.addTag("Office");

        GroupItem thermostat = new GroupItem("SII_Office_Thermostat");
        thermostat.setLabel("Office Thermostat");
        thermostat.addTag("Thermostat");
        thermostat.addGroupName("SII_Office");

        StringItem mode = new StringItem("SII_Office_Thermostat_Mode");
        mode.setLabel("Mode");
        mode.addTag("Control");
        mode.addGroupName("SII_Office_Thermostat");

        StringItem fanMode = new StringItem("SII_Office_Thermostat_Fan_Mode");
        fanMode.setLabel("Fan Mode");
        fanMode.addTag("Control");
        fanMode.addGroupName("SII_Office_Thermostat");

        NumberItem setpoint = new NumberItem("Number:Temperature", "SII_Office_Thermostat_Setpoint", unitProvider);
        setpoint.setLabel("Heat Setpoint");
        setpoint.addTag("Setpoint");
        setpoint.addTag("Temperature");
        setpoint.addGroupName("SII_Office_Thermostat");

        GroupItem ledBar = new GroupItem("SII_Office_LedBar");
        ledBar.setLabel("LED Bar");
        ledBar.addTag("Lightbulb");
        ledBar.addGroupName("SII_Office");

        DimmerItem colorTemperature = new DimmerItem("SII_Office_LedBar_ColorTemperature");
        colorTemperature.setLabel("Color Temperature");
        colorTemperature.addTag("Point");
        colorTemperature.addGroupName("SII_Office_LedBar");

        GroupItem speaker = new GroupItem("SII_Office_Speaker");
        speaker.setLabel("Speaker");
        speaker.addTag("Speaker");
        speaker.addGroupName("SII_Office");

        SwitchItem power = new SwitchItem("SII_Office_Speaker_Power");
        power.setLabel("Power");
        power.addTag("Switch");
        power.addGroupName("SII_Office_Speaker");

        // Not marked read-only
        StringItem runningState = new StringItem("SII_Office_Thermostat_Running_State");
        runningState.setLabel("Thermostat Running State");
        runningState.addTag("Status");
        runningState.addGroupName("SII_Office_Thermostat");

        StringItem repeat = new StringItem("SII_Office_Speaker_Repeat");
        repeat.setLabel("Repeat");
        repeat.addTag("Point");
        repeat.addGroupName("SII_Office_Speaker");

        StateDescriptionFragment runningStates = StateDescriptionFragmentBuilder.create()
                .withOptions(List.of(new StateOption("off", "Off"), new StateOption("heating", "Heating"))).build();
        registerItems(new TestItemProvider().add(office).add(thermostat).add(mode).add(fanMode).add(setpoint)
                .add(ledBar).add(colorTemperature).add(speaker).add(power).add(repeat)
                .withCommandDescription("SII_Office_Thermostat_Mode",
                        CommandDescriptionBuilder.create().withCommandOption(new CommandOption("off", "Off"))
                                .withCommandOption(new CommandOption("heat", "Heat")).build())
                .withCommandDescription("SII_Office_Thermostat_Fan_Mode",
                        CommandDescriptionBuilder.create().withCommandOption(new CommandOption("auto", "Auto"))
                                .withCommandOption(new CommandOption("on", "On")).build())
                .withStateDescription("SII_Office_Speaker_Repeat", StateDescriptionFragmentBuilder.create()
                        .withOptions(List.of(new StateOption("off", "Off"), new StateOption("all", "All"))).build())
                .add(runningState).withStateDescription("SII_Office_Thermostat_Running_State", runningStates));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        assertTopMatch(index, new ParsedUtterance(Intent.TURN_OFF, 0.9f, "thermostat", null, null, false),
                "Turn the thermostat off", "SII_Office", "SII_Office_Thermostat_Mode");
        // A status is not switched, even when it is named
        assertTrue(index
                .search(new ParsedUtterance(Intent.TURN_OFF, 0.9f, "thermostat running state", null, null, false),
                        "Turn off the thermostat running state", Locale.ENGLISH, 5, "SII_Office")
                .stream().noneMatch(match -> "SII_Office_Thermostat_Running_State".equals(match.item().getName())));
        // The mode has no "On" option. The fan mode has no "Off" option. "Thermostat" is not a color temperature.
        assertTrue(index.search(new ParsedUtterance(Intent.TURN_ON, 0.9f, "thermostat", null, null, false),
                "Turn the thermostat on", Locale.ENGLISH, 5, "SII_Office").isEmpty());
        // "Colder" changes the color temperature. It does not name a temperature.
        assertTopMatch(index, new ParsedUtterance(Intent.DECREASE, 0.9f, "led bar", null, null, false),
                "Make the LED bar colder", "SII_Office", "SII_Office_LedBar_ColorTemperature");
        // The speaker has its own power switch. Its repeat mode can still be turned off by name
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_OFF, 0.9f, "speaker", null, null, false),
                "Turn off the speaker", "SII_Office", "SII_Office_Speaker_Power");
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_OFF, 0.9f, "repeat", null, null, false),
                "Turn off repeat", "SII_Office", "SII_Office_Speaker_Repeat");
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_OFF, 0.9f, "speaker repeat", null, null, false),
                "Turn off the speaker repeat", "SII_Office", "SII_Office_Speaker_Repeat");
    }

    @Test
    public void matchesItemsAndLocationsBySynonyms() {
        registerItems(createHomeItems());
        ManagedMetadataProvider metadataProvider = Objects.requireNonNull(getService(ManagedMetadataProvider.class));
        MetadataKey counterLightSynonyms = new MetadataKey("synonyms", "SII_Kitchen_Counter_Light");
        MetadataKey livingRoomSynonyms = new MetadataKey("synonyms", "SII_LivingRoom");
        AtomicInteger embeddings = new AtomicInteger();
        TextEmbedder countingEmbedder = new TextEmbedder() {
            @Override
            public float[] embedDocument(String title, String content) {
                embeddings.incrementAndGet();
                return new float[] { 1.0f };
            }

            @Override
            public float[] embedQuery(String query) {
                return new float[] { 1.0f };
            }
        };
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, countingEmbedder, null, () -> Locale.ENGLISH);
        try {
            index.activate();
            int embedded = embeddings.get();
            ParsedUtterance deskLamp = new ParsedUtterance(Intent.TURN_ON, 0.9f, "desk lamp", null, null, false);
            String deskLampUtterance = "Turn on the desk lamp";
            ParsedUtterance denLight = new ParsedUtterance(Intent.TURN_ON, 0.9f, "ceiling light", "den", null, false);
            String denLightUtterance = "Turn on the ceiling light in the den";
            assertNotEquals("SII_Kitchen_Counter_Light", topMatch(index, deskLamp, deskLampUtterance));
            assertNull(topMatch(index, denLight, denLightUtterance));

            // Changes to synonyms are picked up. A location's synonyms find the items in it.
            metadataProvider.add(new Metadata(counterLightSynonyms, "Desk Lamp, Work Light", Map.of()));
            metadataProvider.add(new Metadata(livingRoomSynonyms, "Den", Map.of()));
            waitForAssert(() -> assertTopMatch(index, deskLamp, deskLampUtterance, "SII_Kitchen_Counter_Light"));
            waitForAssert(
                    () -> assertTopMatch(index, denLight, denLightUtterance, "SII_LivingRoom_CeilingLight_Brightness"));
            assertTrue(serialize("SII_Kitchen_Counter_Light")
                    .contains("| Point: Kitchen Counter Light | Synonyms: Desk Lamp, Work Light | Type: Switch |"));
            // Only the text of the counter light has changed. The items in the living room keep their embeddings.
            assertEquals(embedded + 1, embeddings.get());
            // Short commands find items in the room by their synonyms too
            assertEquals(Set.of("SII_Kitchen_Counter_Light"),
                    names(index.findInLocation(Intent.TURN_ON, "desk", Locale.ENGLISH, "SII_Kitchen")));

            metadataProvider.remove(counterLightSynonyms);
            waitForAssert(
                    () -> assertNotEquals("SII_Kitchen_Counter_Light", topMatch(index, deskLamp, deskLampUtterance)));
        } finally {
            index.deactivate();
            metadataProvider.remove(counterLightSynonyms);
            metadataProvider.remove(livingRoomSynonyms);
        }
    }

    @Test
    public void matchesTheLabelsAndSynonymsOfSemanticTags() {
        GroupItem windowUnit = new GroupItem("SII_WindowUnit");
        windowUnit.setLabel("Window Unit");
        windowUnit.addTag("AirConditioner");
        windowUnit.addGroupName("SII_LivingRoom");

        SwitchItem windowUnitPower = new SwitchItem("SII_WindowUnit_Power");
        windowUnitPower.setLabel("Window Unit Power");
        windowUnitPower.addTag("Switch");
        windowUnitPower.addGroupName("SII_WindowUnit");

        SwitchItem plug = new SwitchItem("SII_Kitchen_Coffee");
        plug.setLabel("Coffee Corner");
        plug.addTag("PowerOutlet");
        plug.addGroupName("SII_Kitchen");

        GroupItem bathroom = new GroupItem("SII_AreaA");
        bathroom.setLabel("Bathroom");
        bathroom.addTag("Bathroom");

        SwitchItem bathroomLight = new SwitchItem("SII_AreaA_Light");
        bathroomLight.setLabel("Light");
        bathroomLight.addTag("Light");
        bathroomLight.addGroupName("SII_AreaA");

        GroupItem toilet = new GroupItem("SII_AreaB");
        toilet.setLabel("Toilet");
        toilet.addTag("Bathroom");

        SwitchItem toiletLight = new SwitchItem("SII_AreaB_Light");
        toiletLight.setLabel("Light");
        toiletLight.addTag("Light");
        toiletLight.addGroupName("SII_AreaB");

        GroupItem den = new GroupItem("SII_AreaC");
        den.setLabel("Den");
        den.addTag("Office");

        SwitchItem denLamp = new SwitchItem("SII_AreaC_Lamp");
        denLamp.setLabel("Lamp");
        denLamp.addTag("Light");
        denLamp.addGroupName("SII_AreaC");

        registerItems(createHomeItems().add(windowUnit).add(windowUnitPower).add(plug).add(bathroom).add(bathroomLight)
                .add(toilet).add(toiletLight).add(den).add(denLamp));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        index.rebuildIndex();

        // Found by the tag of its equipment, of the item itself and of its floor
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "AC", null, null, false), "Turn on the AC",
                "SII_WindowUnit_Power");
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "smart plug", null, null, false),
                "Turn on the smart plug", "SII_Kitchen_Coffee");
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "ceiling light", "downstairs", null, false),
                "Turn on the ceiling light downstairs", "SII_LivingRoom_CeilingLight_Brightness");

        // Both rooms are tagged Bathroom. Only one is labeled Bathroom.
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "light", "bathroom", null, false),
                "Turn on the light in the bathroom", "SII_AreaA_Light");

        // A tag name only matches if the request has all of its words
        assertNull(topMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "air purifier", null, null, false),
                "Turn on the air purifier"));
        assertNull(topMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "smart speaker", null, null, false),
                "Turn on the smart speaker"));

        // The den is only an office by its tag. Then every word of the location must match. "Back office" does not.
        assertTopMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "lamp", "office", null, false),
                "Turn on the lamp in the office", "SII_AreaC_Lamp");
        assertNull(topMatch(index, new ParsedUtterance(Intent.TURN_ON, 0.9f, "lamp", "back office", null, false),
                "Turn on the lamp in the back office"));

        // The tags are read in the language of the index
        SemanticItemIndex germanIndex = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.GERMAN);
        germanIndex.rebuildIndex();
        List<ScoredItem> matches = germanIndex.search(
                new ParsedUtterance(Intent.TURN_ON, 0.9f, "Steckdose", null, null, false), "Schalte die Steckdose ein",
                Locale.GERMAN, 5, null);
        assertFalse(matches.isEmpty());
        assertEquals("SII_Kitchen_Coffee", matches.getFirst().item().getName());
    }

    @Test
    public void followsSemanticTagChanges() {
        SwitchItem gizmo = new SwitchItem("SII_Gizmo");
        gizmo.setLabel("Gizmo Power");
        gizmo.addTag("Gadget");
        registerItems(new TestItemProvider().add(gizmo));
        ManagedSemanticTagProvider tagProvider = Objects.requireNonNull(getService(ManagedSemanticTagProvider.class));
        SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                semanticsService, permissionResolver, uniformEmbedder(), null, () -> Locale.ENGLISH);
        try {
            index.activate();
            ParsedUtterance parsed = new ParsedUtterance(Intent.TURN_ON, 0.9f, "widget", null, null, false);
            assertNull(topMatch(index, parsed, "Turn on the widget"));

            tagProvider.add(new SemanticTagImpl("Equipment_Gadget", "Gadget", null, List.of("Widget")));
            waitForAssert(() -> assertTopMatch(index, parsed, "Turn on the widget", "SII_Gizmo"));
        } finally {
            index.deactivate();
            tagProvider.remove("Equipment_Gadget");
        }
    }

    private static Set<String> names(List<Item> items) {
        return items.stream().map(Item::getName).collect(Collectors.toSet());
    }

    private static TextEmbedder uniformEmbedder() {
        return new TextEmbedder() {
            @Override
            public float[] embedDocument(String title, String content) {
                return new float[] { 1.0f };
            }

            @Override
            public float[] embedQuery(String query) {
                return new float[] { 1.0f };
            }
        };
    }

    private static void assertTopMatch(SemanticItemIndex index, ParsedUtterance parsed, String utterance,
            String expectedItem) {
        assertTopMatch(index, parsed, utterance, null, expectedItem);
    }

    private static void assertTopMatch(SemanticItemIndex index, ParsedUtterance parsed, String utterance,
            @Nullable String speakerLocation, String expectedItem) {
        List<ScoredItem> matches = index.search(parsed, utterance, Locale.ENGLISH, 5, speakerLocation);
        assertFalse(matches.isEmpty(), utterance);
        assertEquals(expectedItem, matches.getFirst().item().getName(), utterance);
    }

    private static @Nullable String topMatch(SemanticItemIndex index, ParsedUtterance parsed, String utterance) {
        List<ScoredItem> matches = index.search(parsed, utterance, Locale.ENGLISH, 5, null);
        return matches.isEmpty() ? null : matches.getFirst().item().getName();
    }

    @Test
    public void deactivateWaitsForEmbeddingsInProgress() throws Exception {
        registerItems(createHomeItems());
        CountDownLatch embedding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean deactivated = new AtomicBoolean();
        AtomicInteger embeddingsAfterDeactivation = new AtomicInteger();
        TextEmbedder blockingEmbedder = new TextEmbedder() {
            @Override
            public float[] embedDocument(String title, String content) {
                if (deactivated.get()) {
                    embeddingsAfterDeactivation.incrementAndGet();
                }
                embedding.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new float[] { 1.0f };
            }

            @Override
            public float[] embedQuery(String query) {
                return new float[] { 1.0f };
            }
        };
        ExecutorService indexExecutor = Executors.newSingleThreadExecutor();
        try {
            SemanticItemIndex index = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                    semanticsService, permissionResolver, blockingEmbedder, indexExecutor, () -> Locale.ENGLISH);
            // Rebuild asynchronously, as on a registry change, and block within the first embedding
            index.allItemsChanged(List.of());
            assertTrue(embedding.await(30, TimeUnit.SECONDS));

            CompletableFuture<Void> deactivation = CompletableFuture.runAsync(index::deactivate);
            assertThrows(TimeoutException.class, () -> deactivation.get(500, TimeUnit.MILLISECONDS),
                    "deactivate() must wait until the embedding in progress has finished");

            deactivated.set(true);
            release.countDown();
            deactivation.get(30, TimeUnit.SECONDS);
            indexExecutor.shutdown();
            assertTrue(indexExecutor.awaitTermination(30, TimeUnit.SECONDS));
            assertEquals(0, embeddingsAfterDeactivation.get());
        } finally {
            release.countDown();
            indexExecutor.shutdownNow();
        }
    }
}
