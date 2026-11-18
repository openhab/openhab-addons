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
import static org.openhab.core.voice.VoiceManager.VOICE_SOURCE;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Metadata;
import org.openhab.core.items.MetadataKey;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.items.events.ItemCommandEvent;
import org.openhab.core.library.items.DimmerItem;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.items.SwitchItem;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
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
                semanticTagRegistry, permissionResolver, localeProvider, timeZoneProvider, i18n,
                new GlinerHliConfiguration(), null, null);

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
        assertEquals(VOICE_SOURCE, event.getSource());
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
                new InterpreterContext(conversation, List.of(), "IT_Bedroom", null));

        assertEquals("Turned on Bedroom Ceiling Light.", response);
        assertEquals("IT_Bedroom_Ceiling_Light", singleCommandEvent().getItemName());
        Conversation.Message answer = Objects.requireNonNull(conversation.getLastMessage());
        assertEquals(ConversationRole.OPENHAB, answer.role());
        assertEquals(response, answer.content());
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
