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
package org.openhab.voice.glinerhli.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.openhab.voice.glinerhli.internal.GlinerHliConstants.EVENT_SOURCE;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Metadata;
import org.openhab.core.items.MetadataKey;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.items.events.ItemCommandEvent;
import org.openhab.core.library.items.ColorItem;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.PlayerItem;
import org.openhab.core.library.items.RollershutterItem;
import org.openhab.core.library.items.StringItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.ArithmeticGroupFunction;
import org.openhab.core.library.types.HSBType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.semantics.ManagedSemanticTagProvider;
import org.openhab.core.semantics.SemanticTagImpl;
import org.openhab.core.types.Command;
import org.openhab.core.types.CommandDescriptionBuilder;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.StateDescriptionFragmentBuilder;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.InterpreterContext;
import org.openhab.core.voice.text.UnrecoverableInterpretationException;
import org.openhab.core.voice.text.conversation.Conversation;
import org.openhab.core.voice.text.conversation.ConversationException;
import org.openhab.core.voice.text.conversation.ConversationRole;
import org.openhab.core.voice.text.interpreter.llm.LLMTool;
import org.openhab.core.voice.text.interpreter.llm.LLMToolCall;
import org.openhab.core.voice.text.interpreter.llm.LLMToolException;
import org.openhab.core.voice.text.interpreter.llm.LLMToolRegistry;
import org.openhab.voice.glinerhli.internal.embedding.TextEmbedder;
import org.openhab.voice.glinerhli.internal.extraction.IntentExtractor;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;

/**
 * Integration tests for the {@link GlinerHumanLanguageInterpreter} pipeline with deterministic Stage 1 and embedding
 * stubs, running against openHAB's real item registry, semantic tags, translations, and voice item permissions.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class GlinerHumanLanguageInterpreterOSGiTest extends AbstractGlinerHliOSGiTest {

    private static final String KITCHEN_CEILING_LIGHT = "IT_Kitchen_Ceiling_Light";
    private static final String FRONT_DOOR_LOCK = "IT_FrontDoor_Lock";

    private @NonNullByDefault({}) MetadataRegistry metadataRegistry;

    @BeforeEach
    public void setUp() {
        metadataRegistry = getService(MetadataRegistry.class);
        assertNotNull(metadataRegistry);

        GroupItem kitchen = new GroupItem("IT_Kitchen");
        kitchen.setLabel("Kitchen");
        kitchen.addTag("Kitchen");

        GroupItem livingRoom = new GroupItem("IT_LivingRoom");
        livingRoom.setLabel("Living Room");
        livingRoom.addTag("LivingRoom");

        SwitchItem ceilingLight = new SwitchItem(KITCHEN_CEILING_LIGHT);
        ceilingLight.setLabel("Kitchen Ceiling Light");
        ceilingLight.addTag("Switch");
        ceilingLight.addTag("Light");
        ceilingLight.addGroupName("IT_Kitchen");

        SwitchItem counterLight = new SwitchItem("IT_Kitchen_Counter_Light");
        counterLight.setLabel("Kitchen Counter Light");
        counterLight.addTag("Switch");
        counterLight.addTag("Light");
        counterLight.addGroupName("IT_Kitchen");

        DimmerItem livingRoomLight = new DimmerItem("IT_LivingRoom_Light");
        livingRoomLight.setLabel("Wohnzimmer Licht");
        livingRoomLight.addTag("Control");
        livingRoomLight.addTag("Light");
        livingRoomLight.addGroupName("IT_LivingRoom");

        NumberItem livingRoomTemp = new NumberItem("Number:Temperature", "IT_LivingRoom_Temp", unitProvider);
        livingRoomTemp.setLabel("Living Room Temperature");
        livingRoomTemp.addTag("Measurement");
        livingRoomTemp.addTag("Temperature");
        livingRoomTemp.addGroupName("IT_LivingRoom");
        livingRoomTemp.setState(QuantityType.valueOf("21.5 °C"));

        registerItems(new TestItemProvider().add(kitchen).add(livingRoom).add(ceilingLight).add(counterLight)
                .add(livingRoomLight).add(livingRoomTemp)
                .withCommandDescription("IT_LivingRoom_Light",
                        CommandDescriptionBuilder.create().withCommandOption(new CommandOption("30", "Gemütlich"))
                                .withCommandOption(new CommandOption("100", "Hell")).build())
                .withStateDescription("IT_LivingRoom_Temp",
                        StateDescriptionFragmentBuilder.create().withPattern("%.1f %unit%").build()));
    }

    @AfterEach
    public void tearDown() {
        metadataRegistry.remove(new MetadataKey(ItemPermissionResolver.VOICE_SYSTEM_NAMESPACE, KITCHEN_CEILING_LIGHT));
        metadataRegistry.remove(new MetadataKey(ItemPermissionResolver.VOICE_SYSTEM_NAMESPACE, "IT_Den_Status_Light"));
    }

    private static TextEmbedder createSemanticStubEmbedder() {
        // Orthogonal axes: [0] kitchen lights, [1] kitchen counter light, [2] living room dimmer, [3] temperature
        return new TextEmbedder() {
            @Override
            public float[] embedDocument(String title, String content) {
                if (content.contains("Kitchen Ceiling Light")) {
                    return new float[] { 0.99f, 0.14f, 0.0f, 0.0f };
                }
                if (content.contains("Kitchen Counter Light")) {
                    return new float[] { 0.98f, 0.19f, 0.0f, 0.0f };
                }
                if (content.contains("Wohnzimmer Licht")) {
                    return new float[] { 0.0f, 0.0f, 1.0f, 0.0f };
                }
                if (content.contains("Living Room Temperature")) {
                    return new float[] { 0.0f, 0.0f, 0.0f, 1.0f };
                }
                return new float[] { 0.0f, 0.0f, 0.0f, 0.0f };
            }

            @Override
            public float[] embedQuery(String query) {
                String lowerQuery = query.toLowerCase(Locale.ROOT);
                if (lowerQuery.contains("heizung") || lowerQuery.contains("temperatur")) {
                    return new float[] { 0.0f, 0.0f, 0.0f, 1.0f };
                }
                if (lowerQuery.contains("wohnzimmer")) {
                    return new float[] { 0.0f, 0.0f, 1.0f, 0.0f };
                }
                return new float[] { 1.0f, 0.0f, 0.0f, 0.0f };
            }
        };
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

    private GlinerHumanLanguageInterpreter createReadyInterpreter(IntentExtractor extractor) {
        return createInterpreter(extractor, createSemanticStubEmbedder(), new GlinerHliConfiguration());
    }

    private ItemCommandEvent singleCommandEvent() {
        List<ItemCommandEvent> events = eventPublisher.getCommandEvents();
        assertEquals(1, events.size(), events.toString());
        return events.getFirst();
    }

    @Test
    public void throwsRecoverableInitializingExceptionBeforeModelsAreReady() {
        GlinerHumanLanguageInterpreter interpreter = new GlinerHumanLanguageInterpreter(itemRegistry, eventPublisher,
                semanticTagRegistry, metadataRegistry, semanticsService, permissionResolver, localeProvider,
                timeZoneProvider, i18n, new GlinerHliConfiguration(), null, null);

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Turn on the light"));
        assertFalse(e instanceof UnrecoverableInterpretationException);
        assertEquals("Models are still initializing, please try again shortly.", e.getMessage());
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void executesEnglishTurnOnAndPublishesCommandEvent() throws InterpretationException {
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.92f, "ceiling light", "kitchen", null, false)));

        assertEquals("Turned on Kitchen Ceiling Light.",
                interpreter.interpret(Locale.ENGLISH, "Turn on the ceiling light in the kitchen"));
        ItemCommandEvent event = singleCommandEvent();
        assertEquals(KITCHEN_CEILING_LIGHT, event.getItemName());
        assertEquals(OnOffType.ON, event.getItemCommand());
        assertEquals(EVENT_SOURCE, event.getSource());
    }

    @Test
    public void namesTheEquipmentInResponses() throws InterpretationException {
        GroupItem lamp = new GroupItem("IT_Hallway_Lamp");
        lamp.setLabel("Hallway Lamp");
        lamp.addTag("Lightbulb");

        SwitchItem lampSwitch = new SwitchItem("IT_Hallway_Lamp_Switch");
        lampSwitch.setLabel("On/Off");
        lampSwitch.addTag("Switch");
        lampSwitch.addTag("Light");
        lampSwitch.addGroupName(lamp.getName());
        lampSwitch.setState(OnOffType.ON);

        registerItems(new TestItemProvider().add(lamp).add(lampSwitch));

        GlinerHumanLanguageInterpreter turnOn = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.92f, "hallway lamp", null, null, false)),
                uniformEmbedder(), new GlinerHliConfiguration());
        assertEquals("Turned on Hallway Lamp.", turnOn.interpret(Locale.ENGLISH, "Turn on the hallway lamp"));
        assertEquals(lampSwitch.getName(), singleCommandEvent().getItemName());

        GlinerHumanLanguageInterpreter query = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.QUERY_STATE, 0.92f, "hallway lamp", null, null, false)),
                uniformEmbedder(), new GlinerHliConfiguration());
        assertEquals("Hallway Lamp is on", query.interpret(Locale.ENGLISH, "Is the hallway lamp on?"));
    }

    private void registerFrontDoorLock() {
        SwitchItem lock = new SwitchItem(FRONT_DOOR_LOCK);
        lock.setLabel("Front Door Lock");
        lock.addTag("Lock");
        registerItems(new TestItemProvider().add(lock));
    }

    private GlinerHumanLanguageInterpreter createLockInterpreter(Intent intent) {
        GlinerHliConfiguration config = new GlinerHliConfiguration();
        config.enableLockCommands = true;
        config.shortResponse = "OK.";
        return createInterpreter(stubExtractor(new ParsedUtterance(intent, 0.92f, "front door", null, null, false)),
                uniformEmbedder(), config);
    }

    @Test
    public void unlocksTheNamedLockOnly() throws InterpretationException {
        registerFrontDoorLock();
        GlinerHumanLanguageInterpreter interpreter = createLockInterpreter(Intent.UNLOCK);
        assertEquals("Unlocked Front Door Lock.", interpreter.interpret(Locale.ENGLISH, "Unlock the front door"));
        assertCommands(Map.of(FRONT_DOOR_LOCK, OnOffType.OFF));

        // It is the only lock, but not the one asked for
        assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Unlock the front door of the car"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void switchingALockLocksOrUnlocks() throws InterpretationException {
        registerFrontDoorLock();
        assertEquals("Locked Front Door Lock.",
                createLockInterpreter(Intent.TURN_ON).interpret(Locale.ENGLISH, "Turn on the front door lock"));
        assertCommands(Map.of(FRONT_DOOR_LOCK, OnOffType.ON));
        GlinerHumanLanguageInterpreter interpreter = createLockInterpreter(Intent.TURN_OFF);
        assertEquals("Unlocked Front Door Lock.",
                interpreter.interpret(Locale.ENGLISH, "Turn off the front door lock"));
        assertCommands(Map.of(FRONT_DOOR_LOCK, OnOffType.OFF));

        assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Turn off the front door lock of the car"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void switchesNoLockWithoutAKeyword() {
        registerFrontDoorLock();
        GlinerHumanLanguageInterpreter interpreter = createLockInterpreter(Intent.TURN_OFF);
        // Names no action, so only the classifier says to switch the lock off
        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Front door lock"));
        assertEquals("A lock can only be locked or unlocked.", e.getMessage());
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void declinesItemsTaggedAsLockByDefault() {
        NumberItem lock = new NumberItem(FRONT_DOOR_LOCK);
        lock.setLabel("Front Door Lock");
        lock.addTag("Lock");
        registerItems(new TestItemProvider().add(lock));

        // It is not a switch and has no option to lock or unlock, but may operate the lock
        assertLockDisabled(new ParsedUtterance(Intent.SET_VALUE, 0.92f, "front door lock", null, "0", false),
                "Set the front door lock to 0");
    }

    @Test
    public void operatesNoLockByDefault() throws InterpretationException {
        GroupItem devices = new GroupItem("IT_Porch_Devices", new SwitchItem("base"));
        devices.setLabel("Porch Devices");
        SwitchItem lock = new SwitchItem(FRONT_DOOR_LOCK);
        lock.setLabel("Front Door Lock");
        lock.addTag("Lock");
        lock.addGroupName(devices.getName());
        registerItems(new TestItemProvider().add(devices).add(lock));

        assertLockDisabled(new ParsedUtterance(Intent.LOCK, 0.92f, "front door", null, null, false),
                "Lock the front door");
        assertLockDisabled(new ParsedUtterance(Intent.UNLOCK, 0.92f, "front door", null, null, false),
                "Unlock the front door");
        assertLockDisabled(new ParsedUtterance(Intent.TURN_OFF, 0.92f, "front door lock", null, null, false),
                "Turn off the front door lock");
        assertLockDisabled(new ParsedUtterance(Intent.TOGGLE, 0.92f, "front door lock", null, null, false),
                "Toggle the front door lock");
        // Forwards its commands to the lock
        assertLockDisabled(new ParsedUtterance(Intent.TURN_OFF, 0.92f, "porch devices", null, null, false),
                "Turn off the porch devices");

        String state = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.QUERY_STATE, 0.92f, "front door lock", null, null, false)),
                uniformEmbedder(), new GlinerHliConfiguration())
                .interpret(Locale.ENGLISH, "What is the front door lock state?");
        assertTrue(state.contains("Front Door Lock"), state);
    }

    private void assertLockDisabled(ParsedUtterance parsed, String utterance) {
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(stubExtractor(parsed), uniformEmbedder(),
                new GlinerHliConfiguration());
        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, utterance), utterance);
        assertEquals("Controlling locks is disabled.", e.getMessage(), utterance);
        assertTrue(eventPublisher.getCommandEvents().isEmpty(), utterance);
    }

    @Test
    public void declinesPointsOfALockByDefault() throws InterpretationException {
        GroupItem frontDoorLock = new GroupItem("IT_FrontDoor_LockEquipment");
        frontDoorLock.setLabel("Front Door Lock");
        frontDoorLock.addTag("Lock");
        SwitchItem nightMode = new SwitchItem("IT_FrontDoor_NightMode");
        nightMode.setLabel("Night Mode");
        nightMode.addTag("Switch");
        nightMode.addGroupName(frontDoorLock.getName());
        registerItems(new TestItemProvider().add(frontDoorLock).add(nightMode));
        ParsedUtterance turnOn = new ParsedUtterance(Intent.TURN_ON, 0.92f, "night mode", null, null, false);

        // It is not tagged as a lock, but may operate it
        assertLockDisabled(turnOn, "Turn on the night mode");

        GlinerHliConfiguration config = new GlinerHliConfiguration();
        config.enableLockCommands = true;
        createInterpreter(stubExtractor(turnOn), uniformEmbedder(), config).interpret(Locale.ENGLISH,
                "Turn on the night mode");
        assertCommands(Map.of(nightMode.getName(), OnOffType.ON));
    }

    @Test
    public void declinesPointsOfEquipmentInsideALockByDefault() {
        GroupItem frontDoorLock = new GroupItem("IT_FrontDoor_LockEquipment");
        frontDoorLock.setLabel("Front Door Lock");
        frontDoorLock.addTag("Lock");
        GroupItem keypad = new GroupItem("IT_FrontDoor_Keypad");
        keypad.setLabel("Keypad");
        keypad.addTag("Keypad");
        keypad.addGroupName(frontDoorLock.getName());
        SwitchItem nightMode = new SwitchItem("IT_FrontDoor_NightMode");
        nightMode.setLabel("Night Mode");
        nightMode.addTag("Switch");
        nightMode.addGroupName(keypad.getName());
        registerItems(new TestItemProvider().add(frontDoorLock).add(keypad).add(nightMode));

        assertLockDisabled(new ParsedUtterance(Intent.TURN_ON, 0.92f, "night mode", null, null, false),
                "Turn on the night mode");
    }

    @Test
    public void treatsCustomSubTagsOfLockAsLock() {
        ManagedSemanticTagProvider tagProvider = Objects.requireNonNull(getService(ManagedSemanticTagProvider.class));
        tagProvider.add(new SemanticTagImpl("Equipment_Lock_SmartLock", "Smart Lock", null, List.of()));
        try {
            waitForAssert(() -> assertNotNull(semanticTagRegistry.getTagClassById("SmartLock")));
            SwitchItem lock = new SwitchItem(FRONT_DOOR_LOCK);
            lock.setLabel("Front Door Lock");
            lock.addTag("SmartLock");
            GroupItem cellarDoorLock = new GroupItem("IT_CellarDoor_LockEquipment");
            cellarDoorLock.setLabel("Cellar Door Lock");
            cellarDoorLock.addTag("SmartLock");
            SwitchItem nightMode = new SwitchItem("IT_CellarDoor_NightMode");
            nightMode.setLabel("Night Mode");
            nightMode.addTag("Switch");
            nightMode.addGroupName(cellarDoorLock.getName());
            registerItems(new TestItemProvider().add(lock).add(cellarDoorLock).add(nightMode));

            assertLockDisabled(new ParsedUtterance(Intent.TURN_OFF, 0.92f, "front door lock", null, null, false),
                    "Turn off the front door lock");
            assertLockDisabled(new ParsedUtterance(Intent.TURN_ON, 0.92f, "night mode", null, null, false),
                    "Turn on the night mode");
            // With lock commands enabled, it is matched as strictly as any other lock
            assertLockActionRequired(new ParsedUtterance(Intent.TOGGLE, 0.92f, "front door lock", null, null, false),
                    "Toggle the front door lock");
        } finally {
            tagProvider.remove("Equipment_Lock_SmartLock");
        }
    }

    @Test
    public void reachesLocksOnlyByLockingOrUnlocking() {
        GroupItem devices = new GroupItem("IT_Porch_Devices", new SwitchItem("base"));
        devices.setLabel("Porch Devices");
        SwitchItem lock = new SwitchItem(FRONT_DOOR_LOCK);
        lock.setLabel("Front Door Lock");
        lock.addTag("Lock");
        lock.addGroupName(devices.getName());
        SwitchItem light = new SwitchItem("IT_Porch_Light");
        light.setLabel("Porch Light");
        light.addGroupName(devices.getName());
        registerItems(new TestItemProvider().add(devices).add(lock).add(light));

        assertLockActionRequired(new ParsedUtterance(Intent.TOGGLE, 0.92f, "front door lock", null, null, false),
                "Toggle the front door lock");
        // Forwards its commands to the lock and the light
        assertLockActionRequired(new ParsedUtterance(Intent.TURN_OFF, 0.92f, "porch devices", null, null, false),
                "Turn off the porch devices");
    }

    @Test
    public void reachesLocksThatAreGroupsInsideACommandedGroup() {
        GroupItem devices = new GroupItem("IT_Cellar_Devices", new SwitchItem("base"));
        devices.setLabel("Cellar Devices");
        GroupItem lock = new GroupItem("IT_Cellar_Door_Lock", new SwitchItem("base"));
        lock.setLabel("Cellar Door Lock");
        lock.addTag("Lock");
        lock.addGroupName(devices.getName());
        // Not a lock on its own
        SwitchItem bolt = new SwitchItem("IT_Cellar_Door_Bolt");
        bolt.addGroupName(lock.getName());
        registerItems(new TestItemProvider().add(devices).add(lock).add(bolt));

        assertLockActionRequired(new ParsedUtterance(Intent.TURN_OFF, 0.92f, "cellar devices", null, null, false),
                "Turn off the cellar devices");
    }

    private void assertLockActionRequired(ParsedUtterance parsed, String utterance) {
        GlinerHliConfiguration config = new GlinerHliConfiguration();
        config.enableLockCommands = true;
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(stubExtractor(parsed), uniformEmbedder(),
                config);
        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, utterance), utterance);
        assertEquals("A lock can only be locked or unlocked.", e.getMessage(), utterance);
        assertTrue(eventPublisher.getCommandEvents().isEmpty(), utterance);
    }

    @Test
    public void doesNotLockOtherSwitches() {
        GlinerHliConfiguration config = new GlinerHliConfiguration();
        config.enableLockCommands = true;
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.LOCK, 0.92f, "ceiling light", "kitchen", null, false)),
                createSemanticStubEmbedder(), config);

        assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Lock the ceiling light in the kitchen"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void executesGermanSetTemperatureAndCommandOption() throws InterpretationException {
        systemLocale.set(Locale.GERMAN);
        GlinerHumanLanguageInterpreter tempInterpreter = createReadyInterpreter(stubExtractor(
                new ParsedUtterance(Intent.SET_VALUE, 0.90f, "Temperatur", "Wohnzimmer", "21,5 Grad", false)));
        String tempResponse = tempInterpreter.interpret(Locale.GERMAN,
                "Stell die Temperatur im Wohnzimmer auf 21,5 Grad");
        assertTrue(tempResponse.contains("Living Room Temperature"), tempResponse);
        ItemCommandEvent tempEvent = singleCommandEvent();
        assertEquals("IT_LivingRoom_Temp", tempEvent.getItemName());
        assertEquals(QuantityType.valueOf("21.5 °C"), tempEvent.getItemCommand());

        eventPublisher.clear();
        GlinerHumanLanguageInterpreter optionInterpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.SET_VALUE, 0.88f, "Licht", "Wohnzimmer", "Gemütlich", false)));
        String optionResponse = optionInterpreter.interpret(Locale.GERMAN,
                "Schalte das Licht im Wohnzimmer auf Gemütlich");
        assertTrue(optionResponse.contains("Wohnzimmer Licht"), optionResponse);
        ItemCommandEvent optionEvent = singleCommandEvent();
        assertEquals("IT_LivingRoom_Light", optionEvent.getItemName());
        assertEquals(new PercentType(30), optionEvent.getItemCommand());
    }

    @Test
    public void executesAllScopeAcrossMultipleMatchingItems() throws InterpretationException {
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_OFF, 0.95f, "lights", "kitchen", null, true)));

        String response = interpreter.interpret(Locale.ENGLISH, "Turn off all lights in the kitchen");
        assertTrue(response.contains("Kitchen Ceiling Light"), response);
        assertTrue(response.contains("Kitchen Counter Light"), response);
        List<ItemCommandEvent> events = eventPublisher.getCommandEvents();
        assertEquals(2, events.size());
        assertTrue(events.stream().allMatch(e -> OnOffType.OFF.equals(e.getItemCommand())));
        assertTrue(events.stream().map(ItemCommandEvent::getItemName).toList()
                .containsAll(List.of(KITCHEN_CEILING_LIGHT, "IT_Kitchen_Counter_Light")));
    }

    @Test
    public void rejectsAllScopeToggleOfItemsInDifferentStates() {
        ((SwitchItem) Objects.requireNonNull(itemRegistry.get(KITCHEN_CEILING_LIGHT))).setState(OnOffType.ON);
        ((SwitchItem) Objects.requireNonNull(itemRegistry.get("IT_Kitchen_Counter_Light"))).setState(OnOffType.OFF);
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TOGGLE, 0.95f, "lights", "kitchen", null, true)));

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Toggle all lights in the kitchen"));
        assertFalse(e instanceof UnrecoverableInterpretationException);
        assertTrue(Objects.requireNonNull(e.getMessage()).contains("different states"), e.getMessage());
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void increasesByTheSpokenAmount() throws InterpretationException {
        systemLocale.set(Locale.GERMAN);
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(stubExtractor(
                new ParsedUtterance(Intent.INCREASE, 0.90f, "Temperatur", "Wohnzimmer", "2 Grad", false)));

        interpreter.interpret(Locale.GERMAN, "Mach die Temperatur im Wohnzimmer 2 Grad wärmer");
        ItemCommandEvent event = singleCommandEvent();
        assertEquals("IT_LivingRoom_Temp", event.getItemName());
        assertEquals(QuantityType.valueOf("23.5 °C"), event.getItemCommand());
    }

    @Test
    public void answersStateQueryWithoutPostingCommands() throws InterpretationException {
        GlinerHumanLanguageInterpreter english = createReadyInterpreter(stubExtractor(
                new ParsedUtterance(Intent.QUERY_STATE, 0.93f, "temperature", "living room", null, false)));
        assertEquals("Living Room Temperature is 21.5 °C",
                english.interpret(Locale.ENGLISH, "What is the living room temperature?"));

        systemLocale.set(Locale.GERMAN);
        GlinerHumanLanguageInterpreter german = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.QUERY_STATE, 0.93f, "Temperatur", "Wohnzimmer", null, false)));
        assertEquals("Living Room Temperature is 21,5 °C",
                german.interpret(Locale.GERMAN, "Wie ist die Temperatur im Wohnzimmer?"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void answersSimpleCommandsWithTheShortResponse() throws InterpretationException {
        GlinerHliConfiguration config = new GlinerHliConfiguration();
        config.shortResponse = "OK.";

        GlinerHumanLanguageInterpreter switching = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.95f, "ceiling light", "kitchen", null, false)),
                createSemanticStubEmbedder(), config);
        assertEquals("OK.", switching.interpret(Locale.ENGLISH, "Turn on the ceiling light in the kitchen"));
        assertEquals(OnOffType.ON, singleCommandEvent().getItemCommand());

        eventPublisher.clear();
        GlinerHumanLanguageInterpreter temperature = createInterpreter(
                stubExtractor(
                        new ParsedUtterance(Intent.SET_VALUE, 0.90f, "temperature", "living room", "22 °C", false)),
                createSemanticStubEmbedder(), config);
        assertEquals("Set Living Room Temperature to 22.0 °C.",
                temperature.interpret(Locale.ENGLISH, "Set the living room temperature to 22 °C"));
        assertEquals(QuantityType.valueOf("22 °C"), singleCommandEvent().getItemCommand());

        GlinerHumanLanguageInterpreter query = createInterpreter(
                stubExtractor(
                        new ParsedUtterance(Intent.QUERY_STATE, 0.93f, "temperature", "living room", null, false)),
                createSemanticStubEmbedder(), config);
        assertEquals("Living Room Temperature is 21.5 °C",
                query.interpret(Locale.ENGLISH, "What is the living room temperature?"));
    }

    @Test
    public void namesTheValuesUnlessAllCommandsAreNoticeable() throws InterpretationException {
        GroupItem patio = new GroupItem("IT_Patio");
        patio.setLabel("Patio");
        patio.addTag("Room");

        DimmerItem light = new DimmerItem("IT_Patio_Light");
        light.setLabel("Patio Light");
        light.addTag("Control");
        light.addTag("Light");
        light.addGroupName("IT_Patio");

        StringItem mode = new StringItem("IT_Patio_Light_Mode");
        mode.setLabel("Patio Light Mode");
        mode.addTag("Control");
        mode.addTag("Light");
        mode.addGroupName("IT_Patio");

        registerItems(new TestItemProvider().add(patio).add(light).add(mode)
                .withCommandDescription("IT_Patio_Light",
                        CommandDescriptionBuilder.create().withCommandOption(new CommandOption("30", "Cozy")).build())
                .withCommandDescription("IT_Patio_Light_Mode", CommandDescriptionBuilder.create()
                        .withCommandOption(new CommandOption("COZY", "Cozy")).build()));
        GlinerHliConfiguration config = new GlinerHliConfiguration();
        config.shortResponse = " Done. ";

        // You do not see a mode change right away. The answer says both values, by their option labels.
        GlinerHumanLanguageInterpreter setAll = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.SET_VALUE, 0.95f, "lights", "patio", "cozy", true)),
                uniformEmbedder(), config);
        String response = setAll.interpret(Locale.ENGLISH, "Set all patio lights to cozy");
        assertCommands(Map.of("IT_Patio_Light", new PercentType(30), "IT_Patio_Light_Mode", new StringType("COZY")));
        assertTrue(response.contains("Set Patio Light to Cozy."), response);
        assertTrue(response.contains("Set Patio Light Mode to Cozy."), response);

        GlinerHumanLanguageInterpreter turnUp = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.INCREASE, 0.95f, "light", "patio", null, false)),
                uniformEmbedder(), config);
        assertEquals("Done.", turnUp.interpret(Locale.ENGLISH, "Turn up the patio light"));
        assertCommands(Map.of("IT_Patio_Light", IncreaseDecreaseType.INCREASE));
    }

    @Test
    public void prefersItemsInTheDialogLocation() throws InterpretationException, ConversationException {
        GroupItem bedroom = new GroupItem("IT_Bedroom");
        bedroom.setLabel("Bedroom");
        bedroom.addTag("Bedroom");

        SwitchItem bedroomLight = new SwitchItem("IT_Bedroom_Ceiling_Light");
        bedroomLight.setLabel("Bedroom Ceiling Light");
        bedroomLight.addTag("Switch");
        bedroomLight.addTag("Light");
        bedroomLight.addGroupName("IT_Bedroom");

        registerItems(new TestItemProvider().add(bedroom).add(bedroomLight));
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.92f, "ceiling light", null, null, false)),
                uniformEmbedder(), new GlinerHliConfiguration());

        assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Turn on the ceiling light"));

        Conversation conversation = new Conversation("test");
        conversation.addMessage(ConversationRole.USER, "Turn on the ceiling light");
        String response = interpreter.interpret(Locale.ENGLISH,
                new InterpreterContext(conversation, itemTools(), "IT_Bedroom", null));

        assertEquals("Turned on Bedroom Ceiling Light.", response);
        assertEquals("IT_Bedroom_Ceiling_Light", singleCommandEvent().getItemName());
        Conversation.Message answer = Objects.requireNonNull(conversation.getLastMessage());
        assertEquals(ConversationRole.OPENHAB, answer.role());
        assertEquals(response, answer.content());
    }

    @Test
    public void placesItemsThroughGroupsAddedOrRemovedLater() {
        GroupItem bedroom = new GroupItem("IT_Bedroom");
        bedroom.setLabel("Bedroom");
        bedroom.addTag("Bedroom");
        // Neither a Location nor an Equipment
        GroupItem bedroomLights = new GroupItem("IT_Bedroom_Lights");
        bedroomLights.addGroupName("IT_Bedroom");

        SwitchItem readingLight = new SwitchItem("IT_Reading_Light");
        readingLight.setLabel("Reading Light");
        readingLight.addTag("Switch");
        readingLight.addTag("Light");
        readingLight.addGroupName("IT_Bedroom_Lights");

        TestItemProvider provider = new TestItemProvider().add(bedroom).add(readingLight);
        registerItems(provider);
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.92f, "reading light", "bedroom", null, false)),
                uniformEmbedder(), new GlinerHliConfiguration());
        Supplier<String> interpret = () -> {
            try {
                return interpreter.interpret(Locale.ENGLISH, "Turn on the reading light in the bedroom");
            } catch (InterpretationException e) {
                return "declined";
            }
        };

        // The light is in no location yet
        assertEquals("declined", interpret.get());

        provider.add(bedroomLights);
        waitForAssert(() -> assertEquals("Turned on Reading Light.", interpret.get()));

        provider.remove(bedroomLights.getName());
        waitForAssert(() -> assertEquals("declined", interpret.get()));
    }

    @Test
    public void appliesAllRequestsToItemsOutsideOfAMatchedGroup() throws InterpretationException {
        TestItemProvider provider = new TestItemProvider();
        for (String room : List.of("Attic", "Studio")) {
            GroupItem location = new GroupItem("IT_" + room);
            location.setLabel(room);
            location.addTag("Room");
            SwitchItem light = new SwitchItem("IT_" + room + "_Light");
            light.setLabel(room + " Light");
            light.addTag("Switch");
            light.addTag("Light");
            light.addGroupName(location.getName());
            provider.add(location).add(light);
        }
        // Holds only one of the lights
        GroupItem atticLights = new GroupItem("IT_Attic_Lights", new SwitchItem("IT_Attic_Lights_base"),
                new ArithmeticGroupFunction.Or(OnOffType.ON, OnOffType.OFF));
        atticLights.setLabel("Attic Lights");
        provider.add(atticLights);
        registerItems(provider);
        atticLights.addMember(Objects.requireNonNull(itemRegistry.get("IT_Attic_Light")));

        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_OFF, 0.92f, "lights", null, null, true)),
                uniformEmbedder(), new GlinerHliConfiguration());
        interpreter.interpret(Locale.ENGLISH, "Turn off all lights");
        // The group switches its light, and the lights outside of it are not left out
        assertCommands(Map.of("IT_Attic_Lights", OnOffType.OFF, "IT_Studio_Light", OnOffType.OFF, KITCHEN_CEILING_LIGHT,
                OnOffType.OFF, "IT_Kitchen_Counter_Light", OnOffType.OFF, "IT_LivingRoom_Light", OnOffType.OFF));
    }

    @Test
    public void addsStateToolCallToTheConversation()
            throws InterpretationException, ConversationException, LLMToolException {
        // The state pattern rounds this value, so the tool returns both the display state and the raw state
        ((NumberItem) Objects.requireNonNull(itemRegistry.get("IT_LivingRoom_Temp")))
                .setState(QuantityType.valueOf("21.48 °C"));
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(stubExtractor(
                new ParsedUtterance(Intent.QUERY_STATE, 0.93f, "temperature", "living room", null, false)));
        Conversation conversation = new Conversation("test");
        conversation.addMessage(ConversationRole.USER, "What is the living room temperature?");
        String response = interpreter.interpret(Locale.ENGLISH,
                new InterpreterContext(conversation, itemTools(), null, null));

        assertRoles(conversation, ConversationRole.USER, ConversationRole.TOOL_CALL, ConversationRole.TOOL_RETURN,
                ConversationRole.OPENHAB);
        LLMToolCall call = LLMToolCall.fromJson(conversation.getMessages().get(1).content());
        assertEquals(new LLMToolCall("item-get-state", Map.of("itemNames", "IT_LivingRoom_Temp")), call);
        String result = conversation.getMessages().get(2).content();
        assertTrue(result.endsWith(" (21.48 °C)"), result);
        assertMatchesActualTool(call, result);
        assertEquals(response, conversation.getMessages().get(3).content());
    }

    @Test
    public void addsOneStateToolCallForSeveralItemsToTheConversation()
            throws InterpretationException, ConversationException, LLMToolException {
        ((SwitchItem) Objects.requireNonNull(itemRegistry.get(KITCHEN_CEILING_LIGHT))).setState(OnOffType.ON);
        ((SwitchItem) Objects.requireNonNull(itemRegistry.get("IT_Kitchen_Counter_Light"))).setState(OnOffType.OFF);
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.QUERY_STATE, 0.95f, "lights", "kitchen", null, true)));
        Conversation conversation = new Conversation("test");
        conversation.addMessage(ConversationRole.USER, "What is the state of all lights in the kitchen?");
        interpreter.interpret(Locale.ENGLISH, new InterpreterContext(conversation, itemTools(), null, null));

        assertRoles(conversation, ConversationRole.USER, ConversationRole.TOOL_CALL, ConversationRole.TOOL_RETURN,
                ConversationRole.OPENHAB);
        LLMToolCall call = LLMToolCall.fromJson(conversation.getMessages().get(1).content());
        String result = conversation.getMessages().get(2).content();
        assertEquals(Set.of(KITCHEN_CEILING_LIGHT + ": ON", "IT_Kitchen_Counter_Light: OFF"),
                result.lines().collect(Collectors.toSet()));
        assertMatchesActualTool(call, result);
    }

    private void assertMatchesActualTool(LLMToolCall call, String result) throws LLMToolException {
        LLMToolRegistry toolRegistry = Objects.requireNonNull(getService(LLMToolRegistry.class));
        LLMTool tool = Objects.requireNonNull(toolRegistry.get(call.tool));
        assertEquals(tool.call(call.params, Locale.ENGLISH), result);
    }

    @Test
    public void addsCommandToolCallForEachItemToTheConversation()
            throws InterpretationException, ConversationException {
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_OFF, 0.95f, "lights", "kitchen", null, true)));
        Conversation conversation = new Conversation("test");
        conversation.addMessage(ConversationRole.USER, "Turn off all lights in the kitchen");
        interpreter.interpret(Locale.ENGLISH, new InterpreterContext(conversation, itemTools(), null, null));

        assertRoles(conversation, ConversationRole.USER, ConversationRole.TOOL_CALL, ConversationRole.TOOL_RETURN,
                ConversationRole.TOOL_CALL, ConversationRole.TOOL_RETURN, ConversationRole.OPENHAB);
        List<ItemCommandEvent> events = eventPublisher.getCommandEvents();
        assertEquals(2, events.size());
        for (int i = 0; i < events.size(); i++) {
            String itemName = events.get(i).getItemName();
            LLMToolCall call = LLMToolCall.fromJson(conversation.getMessages().get(1 + 2 * i).content());
            assertEquals(new LLMToolCall("item-send-command", Map.of("itemName", itemName, "command", "OFF")), call);
            assertEquals("Successfully sent command 'OFF' to item '" + itemName + "'.",
                    conversation.getMessages().get(2 + 2 * i).content());
        }
    }

    @Test
    public void addsNoToolCallsForDeclinedRequests() throws ConversationException {
        ((SwitchItem) Objects.requireNonNull(itemRegistry.get(KITCHEN_CEILING_LIGHT))).setState(OnOffType.ON);
        ((SwitchItem) Objects.requireNonNull(itemRegistry.get("IT_Kitchen_Counter_Light"))).setState(OnOffType.OFF);
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TOGGLE, 0.95f, "lights", "kitchen", null, true)));
        Conversation conversation = new Conversation("test");
        conversation.addMessage(ConversationRole.USER, "Toggle all lights in the kitchen");

        assertThrows(InterpretationException.class, () -> interpreter.interpret(Locale.ENGLISH,
                new InterpreterContext(conversation, itemTools(), null, null)));
        assertRoles(conversation, ConversationRole.USER);
    }

    @Test
    public void refusesCommandsWithoutTheCommandTool() throws ConversationException {
        assertRefusedWithoutTool("item-send-command",
                new ParsedUtterance(Intent.TURN_ON, 0.92f, "ceiling light", "kitchen", null, false),
                "Turn on the ceiling light in the kitchen", "Sending commands is not allowed in this context.");
    }

    @Test
    public void refusesStateQueriesWithoutTheStateTool() throws ConversationException {
        assertRefusedWithoutTool("item-get-state",
                new ParsedUtterance(Intent.QUERY_STATE, 0.93f, "temperature", "living room", null, false),
                "What is the living room temperature?", "Reading states is not allowed in this context.");
    }

    private void assertRefusedWithoutTool(String toolId, ParsedUtterance parsed, String utterance, String message)
            throws ConversationException {
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(stubExtractor(parsed));
        List<LLMTool> otherTools = itemTools().stream().filter(tool -> !toolId.equals(tool.getUID())).toList();
        assertEquals(1, otherTools.size());
        Conversation conversation = new Conversation("test");
        conversation.addMessage(ConversationRole.USER, utterance);

        UnrecoverableInterpretationException e = assertThrows(UnrecoverableInterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH,
                        new InterpreterContext(conversation, otherTools, null, null)));
        assertEquals(message, e.getMessage());
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
        assertRoles(conversation, ConversationRole.USER);
    }

    private static void assertRoles(Conversation conversation, ConversationRole... roles) {
        assertEquals(List.of(roles), conversation.getMessages().stream().map(Conversation.Message::role).toList());
    }

    @Test
    public void playsTheOptionAPlayRequestNames() throws InterpretationException {
        GroupItem speaker = new GroupItem("IT_Kitchen_Speaker");
        speaker.setLabel("Kitchen Speaker");
        speaker.addTag("Speaker");
        speaker.addGroupName("IT_Kitchen");

        PlayerItem player = new PlayerItem("IT_Kitchen_Speaker_Playback");
        player.setLabel("Playback");
        player.addTag("MediaControl");
        player.addGroupName(speaker.getName());

        StringItem favorite = new StringItem("IT_Kitchen_Speaker_Favorite");
        favorite.setLabel("Favorite");
        favorite.addTag("MediaControl");
        favorite.addGroupName(speaker.getName());

        registerItems(new TestItemProvider().add(speaker).add(player).add(favorite).withCommandDescription(
                favorite.getName(),
                CommandDescriptionBuilder.create().withCommandOption(new CommandOption("fav1", "Top Hits")).build()));
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.PLAY, 0.92f, null, "kitchen", null, false)), uniformEmbedder(),
                new GlinerHliConfiguration());

        assertEquals("Set Kitchen Speaker Favorite to Top Hits.",
                interpreter.interpret(Locale.ENGLISH, "Play Top Hits in the kitchen"));
        ItemCommandEvent event = singleCommandEvent();
        assertEquals(favorite.getName(), event.getItemName());
        assertEquals(new StringType("fav1"), event.getItemCommand());

        eventPublisher.clear();
        GlinerHumanLanguageInterpreter allSpeakers = createInterpreter(
                stubExtractor(new ParsedUtterance(Intent.PLAY, 0.92f, null, null, null, true)), uniformEmbedder(),
                new GlinerHliConfiguration());
        assertThrows(InterpretationException.class,
                () -> allSpeakers.interpret(Locale.ENGLISH, "Play Top Hits on all speakers"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void appliesShortCommandsToAllMatchingItemsInTheDialogLocation()
            throws InterpretationException, ConversationException {
        GroupItem den = new GroupItem("IT_Den");
        den.setLabel("Den");
        den.addTag("Room");

        GroupItem hall = new GroupItem("IT_Hall");
        hall.setLabel("Hall");
        hall.addTag("Corridor");

        SwitchItem ceilingLight = new SwitchItem("IT_Den_Ceiling_Light");
        ceilingLight.setLabel("Ceiling Light");
        ceilingLight.addTag("Switch");
        ceilingLight.addTag("Light");
        ceilingLight.addGroupName("IT_Den");
        ceilingLight.setState(OnOffType.OFF);

        DimmerItem floorLamp = new DimmerItem("IT_Den_Floor_Lamp");
        floorLamp.setLabel("Floor Lamp");
        floorLamp.addTag("Control");
        floorLamp.addTag("Light");
        floorLamp.addGroupName("IT_Den");
        floorLamp.setState(PercentType.ZERO);

        DimmerItem lampTemperature = new DimmerItem("IT_Den_Floor_Lamp_Temp");
        lampTemperature.setLabel("Floor Lamp Temp");
        lampTemperature.addTag("Light");
        lampTemperature.addGroupName("IT_Den");
        lampTemperature.setState(new PercentType(61));

        // A group whose members have no label stands in for them
        GroupItem shelfLights = new GroupItem("IT_Den_Shelf_Lights", new SwitchItem("IT_Den_Shelf_Lights_base"));
        shelfLights.setLabel("Shelf Lights");
        shelfLights.addTag("Light");
        shelfLights.addGroupName("IT_Den");

        SwitchItem shelfLight = new SwitchItem("IT_Den_Shelf_Light_1");
        shelfLight.addGroupName("IT_Den_Shelf_Lights");
        shelfLight.setState(OnOffType.OFF);

        SwitchItem statusLight = new SwitchItem("IT_Den_Status_Light");
        statusLight.setLabel("Status Light");
        statusLight.addTag("Light");
        statusLight.addGroupName("IT_Den");

        SwitchItem otherLight = new SwitchItem("IT_Other_Light");
        otherLight.setLabel("Porch Light");
        otherLight.addTag("Light");

        registerItems(new TestItemProvider().add(den).add(hall).add(ceilingLight).add(floorLamp).add(lampTemperature)
                .add(shelfLights).add(shelfLight).add(statusLight).add(otherLight));
        metadataRegistry
                .add(new Metadata(new MetadataKey(ItemPermissionResolver.VOICE_SYSTEM_NAMESPACE, "IT_Den_Status_Light"),
                        "", Map.of(ItemPermissionResolver.PERMISSION_PROPERTY, "READ_ONLY")));
        waitForAssert(() -> assertEquals(org.openhab.core.voice.security.ItemPermission.READ_ONLY,
                permissionResolver.getPermission(statusLight)));
        // Short commands skip Stage 1, which understands nothing here
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(null, 0.0f, null, null, null, false)), uniformEmbedder(),
                new GlinerHliConfiguration());

        assertThrows(InterpretationException.class, () -> interpreter.interpret(Locale.ENGLISH, "Lights"));

        // Neither the color temperature nor the read-only status light is switched
        Map<String, OnOffType> allOn = Map.of("IT_Den_Ceiling_Light", OnOffType.ON, "IT_Den_Floor_Lamp", OnOffType.ON,
                "IT_Den_Shelf_Lights", OnOffType.ON);
        interpretIn(interpreter, "Lights", "IT_Den");
        assertCommands(allOn);

        // One light on, here a member of the group, is enough to switch them all off
        shelfLight.setState(OnOffType.ON);
        interpretIn(interpreter, "Lights", "IT_Den");
        assertCommands(Map.of("IT_Den_Ceiling_Light", OnOffType.OFF, "IT_Den_Floor_Lamp", OnOffType.OFF,
                "IT_Den_Shelf_Lights", OnOffType.OFF));

        interpretIn(interpreter, "Lights on, please.", "IT_Den");
        assertCommands(allOn);

        // Nothing in the hall matches and the whole home is not searched. The next interpreter may try.
        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpretIn(interpreter, "Lights off", "IT_Hall"));
        assertFalse(e instanceof UnrecoverableInterpretationException);
        // "Light 2 off" names a single light
        assertThrows(InterpretationException.class, () -> interpretIn(interpreter, "Light 2 off", "IT_Den"));
        // A question changes nothing
        assertThrows(InterpretationException.class, () -> interpretIn(interpreter, "Lights on?", "IT_Den"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void switchesLampsWithTheLights() throws InterpretationException, ConversationException {
        GroupItem attic = new GroupItem("IT_Attic");
        attic.setLabel("Attic");
        attic.addTag("Room");

        SwitchItem floorLamp = new SwitchItem("IT_Attic_Floor_Lamp");
        floorLamp.setLabel("Floor Lamp");
        floorLamp.addGroupName("IT_Attic");
        floorLamp.setState(OnOffType.ON);

        registerItems(new TestItemProvider().add(attic).add(floorLamp));
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(null, 0.0f, null, null, null, false)), uniformEmbedder(),
                new GlinerHliConfiguration());

        interpretIn(interpreter, "Lights off", "IT_Attic");
        assertCommands(Map.of("IT_Attic_Floor_Lamp", OnOffType.OFF));
    }

    @Test
    public void changesTheBrightnessOfTheLightsThatAreOn() throws InterpretationException, ConversationException {
        GroupItem study = new GroupItem("IT_Study");
        study.setLabel("Study");
        study.addTag("Room");

        DimmerItem ceilingLight = new DimmerItem("IT_Study_Ceiling_Light");
        ceilingLight.setLabel("Ceiling Light");
        ceilingLight.addTag("Light");
        ceilingLight.addGroupName("IT_Study");
        ceilingLight.setState(new PercentType(40));

        DimmerItem floorLamp = new DimmerItem("IT_Study_Floor_Lamp");
        floorLamp.setLabel("Floor Lamp");
        floorLamp.addTag("Control");
        floorLamp.addTag("Light");
        floorLamp.addGroupName("IT_Study");
        floorLamp.setState(PercentType.ZERO);

        DimmerItem lampTemperature = new DimmerItem("IT_Study_Floor_Lamp_Temp");
        lampTemperature.setLabel("Floor Lamp Temp");
        lampTemperature.addTag("Light");
        lampTemperature.addGroupName("IT_Study");
        lampTemperature.setState(new PercentType(61));

        SwitchItem readingLight = new SwitchItem("IT_Study_Reading_Light");
        readingLight.setLabel("Reading Light");
        readingLight.addTag("Light");
        readingLight.addGroupName("IT_Study");
        readingLight.setState(OnOffType.ON);

        registerItems(new TestItemProvider().add(study).add(ceilingLight).add(floorLamp).add(lampTemperature)
                .add(readingLight));
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(null, 0.0f, null, null, null, false)), uniformEmbedder(),
                new GlinerHliConfiguration());

        // The floor lamp is off. The lamp temperature and the switch are left out.
        assertEquals("Turned up Ceiling Light.", interpretIn(interpreter, "Brighter", "IT_Study"));
        assertCommands(Map.of("IT_Study_Ceiling_Light", IncreaseDecreaseType.INCREASE));
        interpretIn(interpreter, "Dim the lights", "IT_Study");
        assertCommands(Map.of("IT_Study_Ceiling_Light", IncreaseDecreaseType.DECREASE));

        // With all of them off, they are all turned up
        ceilingLight.setState(PercentType.ZERO);
        interpretIn(interpreter, "Make it brighter", "IT_Study");
        assertCommands(Map.of("IT_Study_Ceiling_Light", IncreaseDecreaseType.INCREASE, "IT_Study_Floor_Lamp",
                IncreaseDecreaseType.INCREASE));

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpretIn(interpreter, "Darker", "IT_Study"));
        assertFalse(e instanceof UnrecoverableInterpretationException);
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void changesTheBrightnessOfAColorLightOnce() throws InterpretationException, ConversationException {
        GroupItem nook = new GroupItem("IT_Nook");
        nook.setLabel("Nook");
        nook.addTag("Room");

        GroupItem bulb = new GroupItem("IT_Nook_Bulb");
        bulb.setLabel("Bulb");
        bulb.addTag("Lightbulb");
        bulb.addGroupName("IT_Nook");

        // Both points change the brightness of the bulb
        ColorItem color = new ColorItem("IT_Nook_Bulb_Color");
        color.setLabel("Color");
        color.addTag("Control");
        color.addTag("Light");
        color.addGroupName("IT_Nook_Bulb");
        color.setState(new HSBType("30,50,40"));

        DimmerItem brightness = new DimmerItem("IT_Nook_Bulb_Brightness");
        brightness.setLabel("Brightness");
        brightness.addTag("Control");
        brightness.addTag("Light");
        brightness.addGroupName("IT_Nook_Bulb");
        brightness.setState(new PercentType(40));

        registerItems(new TestItemProvider().add(nook).add(bulb).add(color).add(brightness));
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(null, 0.0f, null, null, null, false)), uniformEmbedder(),
                new GlinerHliConfiguration());

        interpretIn(interpreter, "Brighter", "IT_Nook");
        assertCommands(Map.of("IT_Nook_Bulb_Brightness", IncreaseDecreaseType.INCREASE));
    }

    @Test
    public void setsTheLightsAndTheVolumeInTheRoom() throws InterpretationException, ConversationException {
        GroupItem lounge = new GroupItem("IT_Lounge");
        lounge.setLabel("Lounge");
        lounge.addTag("Room");

        DimmerItem ceilingLight = new DimmerItem("IT_Lounge_Ceiling_Light");
        ceilingLight.setLabel("Ceiling Light");
        ceilingLight.addTag("Light");
        ceilingLight.addGroupName("IT_Lounge");
        ceilingLight.setState(PercentType.ZERO);

        ColorItem lamp = new ColorItem("IT_Lounge_Lamp");
        lamp.setLabel("Lamp");
        lamp.addTag("Light");
        lamp.addGroupName("IT_Lounge");

        DimmerItem lampTemperature = new DimmerItem("IT_Lounge_Lamp_Temp");
        lampTemperature.setLabel("Lamp Temp");
        lampTemperature.addTag("Light");
        lampTemperature.addGroupName("IT_Lounge");

        SwitchItem readingLight = new SwitchItem("IT_Lounge_Reading_Light");
        readingLight.setLabel("Reading Light");
        readingLight.addTag("Light");
        readingLight.addGroupName("IT_Lounge");

        GroupItem receiver = new GroupItem("IT_Lounge_Receiver");
        receiver.setLabel("Receiver");
        receiver.addTag("Receiver");
        receiver.addGroupName("IT_Lounge");

        DimmerItem volume = new DimmerItem("IT_Lounge_Receiver_Volume");
        volume.setLabel("Volume");
        volume.addTag("SoundVolume");
        volume.addGroupName("IT_Lounge_Receiver");

        DimmerItem slaveVolume = new DimmerItem("IT_Lounge_Receiver_Slave_Volume");
        slaveVolume.setLabel("Slave Volume");
        slaveVolume.addTag("SoundVolume");
        slaveVolume.addGroupName("IT_Lounge_Receiver");

        registerItems(new TestItemProvider().add(lounge).add(ceilingLight).add(lamp).add(lampTemperature)
                .add(readingLight).add(receiver).add(volume).add(slaveVolume));
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(null, 0.0f, null, null, null, false)), uniformEmbedder(),
                new GlinerHliConfiguration());

        // Lights that are off are set too. The lamp temperature and the switch are left out.
        interpretIn(interpreter, "Lights 30%", "IT_Lounge");
        assertCommands(Map.of("IT_Lounge_Ceiling_Light", new PercentType(30), "IT_Lounge_Lamp", new PercentType(30)));
        assertEquals("Set Receiver Volume to 50%.", interpretIn(interpreter, "Volume fifty percent", "IT_Lounge"));
        assertCommands(Map.of("IT_Lounge_Receiver_Volume", new PercentType(50)));

        InterpretationException e = assertThrows(InterpretationException.class,
                () -> interpretIn(interpreter, "Lights 120%", "IT_Lounge"));
        assertFalse(e instanceof UnrecoverableInterpretationException);
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void turnsTheVolumeUpAndDownInTheRoom() throws InterpretationException, ConversationException {
        GroupItem den = new GroupItem("IT_Den");
        den.setLabel("Den");
        den.addTag("Room");

        GroupItem speaker = new GroupItem("IT_Den_Speaker");
        speaker.setLabel("Speaker");
        speaker.addTag("Speaker");
        speaker.addGroupName("IT_Den");

        DimmerItem volume = new DimmerItem("IT_Den_Speaker_Volume");
        volume.setLabel("Volume");
        volume.addTag("SoundVolume");
        volume.addGroupName("IT_Den_Speaker");
        volume.setState(new PercentType(40));

        DimmerItem otherVolume = new DimmerItem("IT_Hall_Speaker_Volume");
        otherVolume.setLabel("Hall Speaker Volume");
        otherVolume.addTag("SoundVolume");
        otherVolume.setState(new PercentType(40));

        registerItems(new TestItemProvider().add(den).add(speaker).add(volume).add(otherVolume));
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(
                stubExtractor(new ParsedUtterance(null, 0.0f, null, null, null, false)), uniformEmbedder(),
                new GlinerHliConfiguration());

        interpretIn(interpreter, "So volume up.", "IT_Den");
        assertCommands(Map.of("IT_Den_Speaker_Volume", IncreaseDecreaseType.INCREASE));
        interpretIn(interpreter, "Turn it down", "IT_Den");
        assertCommands(Map.of("IT_Den_Speaker_Volume", IncreaseDecreaseType.DECREASE));
    }

    @Test
    public void opensAndClosesWhatTheUtteranceNamesInTheRoom() throws InterpretationException, ConversationException {
        GroupItem office = new GroupItem("IT_Office");
        office.setLabel("Office");
        office.addTag("Office");

        GroupItem garage = new GroupItem("IT_Garage");
        garage.setLabel("Garage");
        garage.addTag("Garage");

        RollershutterItem officeShades = new RollershutterItem("IT_Office_Shades");
        officeShades.setLabel("Office Shades");
        officeShades.addGroupName("IT_Office");

        RollershutterItem doorShade = new RollershutterItem("IT_Office_Door_Shade");
        doorShade.setLabel("Door Shade");
        doorShade.addGroupName("IT_Office");

        SwitchItem officeLamp = new SwitchItem("IT_Office_Lamp");
        officeLamp.setLabel("Lamp");
        officeLamp.addTag("Light");
        officeLamp.addGroupName("IT_Office");

        RollershutterItem kitchenBlinds = new RollershutterItem("IT_Kitchen_Blinds");
        kitchenBlinds.setLabel("Kitchen Blinds");
        kitchenBlinds.addGroupName("IT_Kitchen");

        RollershutterItem garageDoor = new RollershutterItem("IT_Garage_Door");
        garageDoor.setLabel("Garage Door");
        garageDoor.addTag("OpenLevel");
        garageDoor.addGroupName("IT_Garage");

        registerItems(new TestItemProvider().add(office).add(garage).add(officeShades).add(doorShade).add(officeLamp)
                .add(kitchenBlinds).add(garageDoor));
        // Stage 1 takes the words after "Close the" as the device. It understands nothing else.
        IntentExtractor extractor = new IntentExtractor() {
            @Override
            public ParsedUtterance parse(Locale locale, String text, float confidenceThreshold) {
                return text.startsWith("Close the ")
                        ? new ParsedUtterance(Intent.CLOSE, 0.9f, text.substring("Close the ".length()), null, null,
                                false)
                        : new ParsedUtterance(null, 0.0f, null, null, null, false);
            }

            @Override
            public void close() {
            }
        };
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(extractor, uniformEmbedder(),
                new GlinerHliConfiguration());

        interpretIn(interpreter, "Close the shades", "IT_Office");
        assertCommands(Map.of("IT_Office_Shades", UpDownType.DOWN, "IT_Office_Door_Shade", UpDownType.DOWN));
        interpretIn(interpreter, "Open the office shades, please", "IT_Office");
        assertCommands(Map.of("IT_Office_Shades", UpDownType.UP, "IT_Office_Door_Shade", UpDownType.UP));
        interpretIn(interpreter, "Raise the door shade", "IT_Office");
        assertCommands(Map.of("IT_Office_Door_Shade", UpDownType.UP));

        // Nothing in the office has these names. Stage 1 finds them elsewhere.
        interpretIn(interpreter, "Close the kitchen blinds", "IT_Office");
        assertCommands(Map.of("IT_Kitchen_Blinds", UpDownType.DOWN));
        interpretIn(interpreter, "Close the garage door", "IT_Office");
        assertCommands(Map.of("IT_Garage_Door", UpDownType.DOWN));

        assertThrows(InterpretationException.class, () -> interpretIn(interpreter, "Lower the volume", "IT_Office"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void skipsTracksOnThePlayerInTheRoom() throws InterpretationException, ConversationException {
        GroupItem studio = new GroupItem("IT_Studio");
        studio.setLabel("Studio");
        studio.addTag("Room");

        PlayerItem player = new PlayerItem("IT_Studio_Player");
        player.setLabel("Studio Player");
        player.addTag("Control");
        player.addGroupName("IT_Studio");

        registerItems(new TestItemProvider().add(studio).add(player));
        // Stage 1 finds the intent but no device
        IntentExtractor extractor = new IntentExtractor() {
            @Override
            public ParsedUtterance parse(Locale locale, String text, float confidenceThreshold) {
                return switch (text) {
                    case "Skip this one" -> new ParsedUtterance(Intent.NEXT, 0.9f, null, null, null, false);
                    case "Go back one" -> new ParsedUtterance(Intent.PREVIOUS, 0.9f, null, null, null, false);
                    case "Play something nice" -> new ParsedUtterance(Intent.PLAY, 0.9f, null, null, null, false);
                    default -> new ParsedUtterance(null, 0.0f, null, null, null, false);
                };
            }

            @Override
            public void close() {
            }
        };
        GlinerHumanLanguageInterpreter interpreter = createInterpreter(extractor, uniformEmbedder(),
                new GlinerHliConfiguration());

        interpretIn(interpreter, "So next.", "IT_Studio");
        assertCommands(Map.of("IT_Studio_Player", NextPreviousType.NEXT));
        interpretIn(interpreter, "Skip this one", "IT_Studio");
        assertCommands(Map.of("IT_Studio_Player", NextPreviousType.NEXT));
        interpretIn(interpreter, "Go back one", "IT_Studio");
        assertCommands(Map.of("IT_Studio_Player", NextPreviousType.PREVIOUS));

        // "Play" with more words may name something to play
        assertThrows(InterpretationException.class, () -> interpretIn(interpreter, "Play something nice", "IT_Studio"));
        // Without a location nothing is skipped
        assertThrows(InterpretationException.class, () -> interpreter.interpret(Locale.ENGLISH, "Skip this one"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    private String interpretIn(GlinerHumanLanguageInterpreter interpreter, String utterance, String location)
            throws InterpretationException, ConversationException {
        Conversation conversation = new Conversation("test");
        conversation.addMessage(ConversationRole.USER, utterance);
        return interpreter.interpret(Locale.ENGLISH, new InterpreterContext(conversation, itemTools(), location, null));
    }

    private void assertCommands(Map<String, ? extends Command> expected) {
        Map<String, Object> commands = eventPublisher.getCommandEvents().stream()
                .collect(Collectors.toMap(ItemCommandEvent::getItemName, ItemCommandEvent::getItemCommand));
        assertEquals(expected, commands);
        eventPublisher.clear();
    }

    @Test
    public void supportsOnlyTheLanguageOfTheIndexedItems() throws InterpretationException {
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.92f, "ceiling light", "kitchen", null, false)));
        assertEquals(Set.of(Locale.ENGLISH), interpreter.getSupportedLocales());
        InterpretationException german = assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.GERMAN, "Schalte das Deckenlicht in der Küche ein"));
        assertEquals("This language is not supported.", german.getMessage());

        // The items are indexed again in the new system locale
        systemLocale.set(Locale.GERMAN);
        assertEquals(Set.of(Locale.GERMAN), interpreter.getSupportedLocales());
        interpreter.interpret(Locale.GERMAN, "Schalte das Deckenlicht in der Küche ein");
        assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Turn on the ceiling light in the kitchen"));

        // English is used for an unsupported system locale
        systemLocale.set(Locale.FRENCH);
        assertEquals(Set.of(Locale.ENGLISH), interpreter.getSupportedLocales());
        assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.FRENCH, "Allume la lumière de la cuisine"));
        interpreter.interpret(Locale.ENGLISH, "Turn on the ceiling light in the kitchen");
        assertEquals(2, eventPublisher.getCommandEvents().size());
    }

    @Test
    public void rejectsLowConfidenceAndUnknownTargetsRecoverablyForHliChaining() {
        GlinerHumanLanguageInterpreter lowConfidence = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.20f, "light", "kitchen", null, false)));
        InterpretationException confidenceException = assertThrows(InterpretationException.class,
                () -> lowConfidence.interpret(Locale.ENGLISH, "Maybe do something"));
        assertFalse(confidenceException instanceof UnrecoverableInterpretationException);

        systemLocale.set(Locale.GERMAN);
        GlinerHumanLanguageInterpreter unknownTarget = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.95f, "Gerät", "Dachboden", null, false)));
        InterpretationException targetException = assertThrows(InterpretationException.class,
                () -> unknownTarget.interpret(Locale.GERMAN, "Schalte das unbekannte Gerät auf dem Dachboden ein"));
        assertFalse(targetException instanceof UnrecoverableInterpretationException);
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void rejectsReadOnlyItemUnrecoverably() {
        metadataRegistry
                .add(new Metadata(new MetadataKey(ItemPermissionResolver.VOICE_SYSTEM_NAMESPACE, KITCHEN_CEILING_LIGHT),
                        "", Map.of(ItemPermissionResolver.PERMISSION_PROPERTY, "READ_ONLY")));
        waitForAssert(() -> assertEquals(org.openhab.core.voice.security.ItemPermission.READ_ONLY,
                permissionResolver.getPermission(Objects.requireNonNull(itemRegistry.get(KITCHEN_CEILING_LIGHT)))));

        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(
                stubExtractor(new ParsedUtterance(Intent.TURN_ON, 0.95f, "ceiling light", "kitchen", null, false)));
        assertThrows(UnrecoverableInterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Turn on the kitchen ceiling light"));
        assertTrue(eventPublisher.getCommandEvents().isEmpty());
    }

    @Test
    public void updatesThresholdsInPlaceAndCleansUpOnDeactivate() throws InterpretationException {
        AtomicBoolean closed = new AtomicBoolean();
        IntentExtractor extractor = new IntentExtractor() {
            @Override
            public ParsedUtterance parse(Locale locale, String text, float confidenceThreshold) {
                return new ParsedUtterance(Intent.TURN_ON, 0.60f, "ceiling light", "kitchen", null, false);
            }

            @Override
            public void close() {
                closed.set(true);
            }
        };
        GlinerHumanLanguageInterpreter interpreter = createReadyInterpreter(extractor);

        // Succeeds with the default confidenceThreshold of 0.45
        assertEquals("Turned on Kitchen Ceiling Light.",
                interpreter.interpret(Locale.ENGLISH, "Turn on the kitchen ceiling light"));

        // Raising the threshold must not reload models and applies immediately
        interpreter.modified(Map.of("confidenceThreshold", 0.80));
        assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Turn on the kitchen ceiling light"));
        assertFalse(closed.get());

        interpreter.deactivate();
        assertTrue(closed.get());
        assertThrows(InterpretationException.class,
                () -> interpreter.interpret(Locale.ENGLISH, "Turn on the kitchen ceiling light"));
    }
}
