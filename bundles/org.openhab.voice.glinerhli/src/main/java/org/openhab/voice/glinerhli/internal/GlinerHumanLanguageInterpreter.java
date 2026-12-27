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

import static org.openhab.voice.glinerhli.internal.GlinerHliConstants.*;

import java.io.IOException;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.events.EventPublisher;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.SemanticsService;
import org.openhab.core.transform.util.ItemDisplayStateUtil;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.voice.security.ItemPermission;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.core.voice.text.HumanLanguageInterpreter;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.InterpreterContext;
import org.openhab.core.voice.text.UnrecoverableInterpretationException;
import org.openhab.core.voice.text.conversation.Conversation;
import org.openhab.core.voice.text.conversation.ConversationException;
import org.openhab.core.voice.text.conversation.ConversationRole;
import org.openhab.core.voice.text.interpreter.llm.LLMToolCall;
import org.openhab.voice.glinerhli.internal.embedding.ConfigurableOnnxEmbedder;
import org.openhab.voice.glinerhli.internal.embedding.TextEmbedder;
import org.openhab.voice.glinerhli.internal.extraction.GlinerIntentExtractor;
import org.openhab.voice.glinerhli.internal.extraction.IntentExtractor;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.item.ItemCapabilities;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.mapping.CommandMapper;
import org.openhab.voice.glinerhli.internal.mapping.SpokenNames;
import org.openhab.voice.glinerhli.internal.model.ModelManager;
import org.openhab.voice.glinerhli.internal.retrieval.PlayOption;
import org.openhab.voice.glinerhli.internal.retrieval.ScoredItem;
import org.openhab.voice.glinerhli.internal.retrieval.SemanticHierarchy;
import org.openhab.voice.glinerhli.internal.retrieval.SemanticItemIndex;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * openHAB {@link HumanLanguageInterpreter} powered by GLiNER 2 and configurable text embeddings run with ONNX Runtime.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
@Component(service = HumanLanguageInterpreter.class, configurationPid = SERVICE_PID, property = Constants.SERVICE_PID
        + "=" + SERVICE_PID)
@ConfigurableService(category = SERVICE_CATEGORY, label = SERVICE_LABEL, description_uri = CONFIG_URI)
public class GlinerHumanLanguageInterpreter implements HumanLanguageInterpreter {

    private static final int SEARCH_TOP_K = 5;
    private static final Set<Intent> ROOM_MEDIA_INTENTS = Set.of(Intent.PAUSE, Intent.NEXT, Intent.PREVIOUS);

    private enum LifecycleState {
        INITIALIZING,
        READY,
        FAILED
    }

    private record EngineBundle(IntentExtractor intentExtractor, TextEmbedder embedder, SemanticItemIndex itemIndex) {
    }

    private final Logger logger = LoggerFactory.getLogger(GlinerHumanLanguageInterpreter.class);
    private static final List<Duration> RETRY_DELAYS = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5),
            Duration.ofMinutes(15), Duration.ofMinutes(60));

    private final ScheduledExecutorService scheduler = ThreadPoolManager.getScheduledPool("glinerhli");
    /**
     * Runs all index updates one after another, so that they apply in the order of the registry changes. Absent
     * when the engines are injected for testing, where the index updates synchronously.
     */
    private final @Nullable ScheduledExecutorService indexExecutor;
    private final ItemRegistry itemRegistry;
    private final EventPublisher eventPublisher;
    private final SemanticTagRegistry semanticTagRegistry;
    private final MetadataRegistry metadataRegistry;
    private final SemanticsService semanticsService;
    private final ItemPermissionResolver itemPermissionResolver;
    private final LocaleProvider localeProvider;
    private final TimeZoneProvider timeZoneProvider;
    private final I18nSupport i18n;
    /** Absent when the engines are injected for testing. */
    private final @Nullable ModelManager modelManager;
    private final SpokenNames spokenNames;
    private final SemanticHierarchy semanticHierarchy;
    private final CommandMapper commandMapper;

    private final ReentrantReadWriteLock engineLock = new ReentrantReadWriteLock();
    /**
     * Incremented by each initialization and by deactivation. Cancelling the initialization future does not stop
     * work that is already running (downloads, ONNX session creation, indexing), so that work captures the
     * generation it was started for and only publishes engines, fails, or reschedules while it is still current.
     */
    private final AtomicLong generation = new AtomicLong(0);

    private volatile GlinerHliConfiguration config;
    private volatile LifecycleState lifecycleState = LifecycleState.INITIALIZING;
    private volatile @Nullable String failureReason;
    private @Nullable EngineBundle activeEngines;
    private final Object initLock = new Object();
    private @Nullable Future<?> initFuture; // guarded by initLock

    @Activate
    public GlinerHumanLanguageInterpreter(final @Reference ItemRegistry itemRegistry,
            final @Reference EventPublisher eventPublisher, final @Reference SemanticTagRegistry semanticTagRegistry,
            final @Reference MetadataRegistry metadataRegistry, final @Reference SemanticsService semanticsService,
            final @Reference ItemPermissionResolver itemPermissionResolver,
            final @Reference LocaleProvider localeProvider, final @Reference TimeZoneProvider timeZoneProvider,
            final @Reference TranslationProvider translationProvider,
            final @Reference HttpClientFactory httpClientFactory, BundleContext bundleContext,
            Map<String, Object> properties) {
        this.itemRegistry = itemRegistry;
        this.eventPublisher = eventPublisher;
        this.semanticTagRegistry = semanticTagRegistry;
        this.metadataRegistry = metadataRegistry;
        this.semanticsService = semanticsService;
        this.itemPermissionResolver = itemPermissionResolver;
        this.localeProvider = localeProvider;
        this.timeZoneProvider = timeZoneProvider;
        this.i18n = new I18nSupport(translationProvider, bundleContext.getBundle());
        this.spokenNames = new SpokenNames(itemRegistry, semanticTagRegistry);
        this.semanticHierarchy = new SemanticHierarchy(itemRegistry, semanticTagRegistry);
        this.commandMapper = new CommandMapper(this.i18n, this.spokenNames);
        this.modelManager = new ModelManager(httpClientFactory.getCommonHttpClient());
        this.indexExecutor = ThreadPoolManager.getPoolBasedSequentialScheduledExecutorService("voice-glinerhli-index",
                "voice-glinerhli-index");

        GlinerHliConfiguration parsed = parseConfiguration(properties);
        this.config = parsed;
        startAsyncInitialization(parsed);
    }

    /**
     * Package-private constructor for deterministic end-to-end testing with injected engines.
     * When {@code intentExtractor} and {@code embedder} are both non-null, the index is built synchronously and the
     * interpreter transitions immediately to {@code READY}; otherwise it stays in {@code INITIALIZING}.
     */
    GlinerHumanLanguageInterpreter(ItemRegistry itemRegistry, EventPublisher eventPublisher,
            SemanticTagRegistry semanticTagRegistry, MetadataRegistry metadataRegistry,
            SemanticsService semanticsService, ItemPermissionResolver itemPermissionResolver,
            LocaleProvider localeProvider, TimeZoneProvider timeZoneProvider, I18nSupport i18n,
            GlinerHliConfiguration config, @Nullable IntentExtractor intentExtractor, @Nullable TextEmbedder embedder) {
        this.itemRegistry = itemRegistry;
        this.eventPublisher = eventPublisher;
        this.semanticTagRegistry = semanticTagRegistry;
        this.metadataRegistry = metadataRegistry;
        this.semanticsService = semanticsService;
        this.itemPermissionResolver = itemPermissionResolver;
        this.localeProvider = localeProvider;
        this.timeZoneProvider = timeZoneProvider;
        this.i18n = i18n;
        this.spokenNames = new SpokenNames(itemRegistry, semanticTagRegistry);
        this.semanticHierarchy = new SemanticHierarchy(itemRegistry, semanticTagRegistry);
        this.commandMapper = new CommandMapper(this.i18n, this.spokenNames);
        this.modelManager = null;
        this.indexExecutor = null;
        this.config = config;

        if (intentExtractor != null && embedder != null) {
            SemanticItemIndex itemIndex = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry,
                    semanticsService, itemPermissionResolver, embedder, null, localeProvider);
            itemIndex.activate();
            this.activeEngines = new EngineBundle(intentExtractor, embedder, itemIndex);
            this.lifecycleState = LifecycleState.READY;
        }
    }

    @Modified
    protected void modified(Map<String, Object> properties) {
        GlinerHliConfiguration nextConfig = parseConfiguration(properties);
        GlinerHliConfiguration previousConfig = this.config;
        this.config = nextConfig;
        if (previousConfig.requiresModelReload(nextConfig)) {
            logger.info("GLiNER HLI model configuration changed, reloading models asynchronously");
            startAsyncInitialization(nextConfig);
        } else {
            logger.debug(
                    "GLiNER HLI settings updated in-place (confidence={}, similarity={}, enableLockCommands={}, shortResponse='{}')",
                    nextConfig.confidenceThreshold, nextConfig.similarityThreshold, nextConfig.enableLockCommands,
                    nextConfig.shortResponse);
        }
    }

    @Deactivate
    protected void deactivate() {
        generation.incrementAndGet();
        cancelInitFuture();
        EngineBundle toClose = swapActiveEngines(null, LifecycleState.FAILED, "Service deactivated");
        closeEngines(toClose);
        ScheduledExecutorService executor = this.indexExecutor;
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Override
    public String getId() {
        return SERVICE_ID;
    }

    @Override
    public String getLabel(@Nullable Locale locale) {
        return SERVICE_LABEL;
    }

    @Override
    public @Nullable String getGrammar(Locale locale, String format) {
        return null;
    }

    /**
     * Returns the language the items are indexed in: that of the system locale if it is supported, otherwise English.
     */
    @Override
    public Set<Locale> getSupportedLocales() {
        return Set.of(indexedLanguage());
    }

    /**
     * Returns the language of the indexed items, or before the index is available, the language it will be built in.
     */
    private Locale indexedLanguage() {
        Locale locale;
        engineLock.readLock().lock();
        try {
            EngineBundle engines = this.activeEngines;
            if (engines != null) {
                engines.itemIndex().checkLocale();
                locale = engines.itemIndex().locale();
            } else {
                locale = LanguageRegistry.effectiveLocale(localeProvider.getLocale());
            }
        } finally {
            engineLock.readLock().unlock();
        }
        return Locale.of(locale.getLanguage());
    }

    @Override
    public Set<String> getSupportedGrammarFormats() {
        return Set.of();
    }

    @Override
    public String interpret(Locale locale, String text) throws InterpretationException {
        return interpretWithLocation(locale, text, null, null);
    }

    /**
     * {@inheritDoc}
     *
     * Prefers items in the location of the dialog, if known. See {@link SemanticItemIndex#search}. Short commands
     * such as "lights off", opening or closing such as "close the blinds", and pausing or skipping media without
     * naming a device apply to all matching items in that location. See {@link SemanticItemIndex#findInLocation}.
     * <p>
     * State reads and commands are added to the conversation as if made through the LLM tools of openHAB core, so that
     * an LLM continuing the conversation knows which items were involved. State queries and commands are refused if the
     * context does not provide the respective tool.
     */
    @Override
    public String interpret(Locale locale, InterpreterContext interpreterContext) throws InterpretationException {
        Conversation conversation = interpreterContext.conversation();
        Conversation.Message message = conversation.getLastMessage();
        if (message == null || message.role() != ConversationRole.USER) {
            throw new InterpretationException("Last conversation message is not a user message");
        }
        String response = interpretWithLocation(locale, message.content(), interpreterContext.locationItem(),
                interpreterContext);
        addMessage(conversation, ConversationRole.OPENHAB, response);
        return response;
    }

    private static void addMessage(Conversation conversation, ConversationRole role, String content)
            throws UnrecoverableInterpretationException {
        try {
            conversation.addMessage(role, content);
        } catch (ConversationException e) {
            String errMsg = e.getMessage();
            throw new UnrecoverableInterpretationException(errMsg != null ? errMsg : "Unknown conversation error");
        }
    }

    private String interpretWithLocation(Locale locale, String text, @Nullable String speakerLocation,
            @Nullable InterpreterContext context) throws InterpretationException {
        if (text.isBlank()) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.empty_input", "Empty input."));
        }
        Locale language = indexedLanguage();
        if (!language.getLanguage().equals(locale.getLanguage())) {
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.unsupported_language", "This language is not supported."));
        }
        try {
            return interpretSupported(locale, text, speakerLocation, context);
        } catch (RuntimeException e) {
            logger.warn("Unexpected error interpreting '{}': {}", text, e.getMessage(), e);
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.internal", "An internal error occurred."), e);
        }
    }

    private String interpretSupported(Locale locale, String text, @Nullable String speakerLocation,
            @Nullable InterpreterContext context) throws InterpretationException {
        Conversation conversation = context != null ? context.conversation() : null;
        // Only inference and retrieval need the engines; mapping and posting run without holding the lock, so that
        // reconfiguration and deactivation do not wait for framework calls
        GlinerHliConfiguration currentConfig = this.config;
        String request = LanguageRegistry.forLocale(locale).withoutRepetitionAdverbs(text);
        Retrieval retrieval = retrieve(locale, request, speakerLocation, currentConfig);
        ParsedUtterance parsed = retrieval.parsed();
        List<Item> targetItems = retrieval.targetItems();
        ZoneId zoneId = timeZoneProvider.getTimeZone();

        // Stage 3a: State Query
        if (parsed.intent() == Intent.QUERY_STATE) {
            if (!isToolAvailable(context, ITEM_STATE_TOOL_ID)) {
                throw new UnrecoverableInterpretationException(i18n.getText(locale,
                        "glinerhli.error.state_queries_not_allowed", "Reading states is not allowed in this context."));
            }
            String response = targetItems.stream().map(item -> commandMapper.formatStateResponse(item, locale, zoneId))
                    .collect(Collectors.joining(" "));
            if (conversation != null) {
                addStateToolCall(conversation, targetItems, locale, zoneId);
            }
            return response;
        }

        Intent requested = parsed.intent();
        if (!currentConfig.enableLockCommands) {
            if (targetItems.stream().anyMatch(item -> reachesLock(item, locale, true))) {
                throw new InterpretationException(
                        i18n.getText(locale, "glinerhli.error.lock_disabled", "Controlling locks is disabled."));
            }
        } else if ((requested == null || !requested.isLockAction())
                && targetItems.stream().anyMatch(item -> reachesLock(item, locale, false))) {
            // Only requests to lock or unlock are matched strictly enough to operate a lock
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.lock_action_required",
                    "A lock can only be locked or unlocked."));
        }

        // Stage 3b: Control Command Resolution & Dispatch
        // Resolve all commands before posting any, so a failure does not leave an "all" request half-executed
        Map<Item, Command> commands = new LinkedHashMap<>();
        for (Item item : targetItems) {
            validateWritePermission(item, locale);
            commands.put(item, commandMapper.mapCommand(parsed, item, locale));
        }
        if (commands.isEmpty()) {
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.no_command_executed", "No command could be executed."));
        }
        Map<Command, List<Item>> itemsByCommand = new LinkedHashMap<>();
        commands.forEach((item, command) -> itemsByCommand.computeIfAbsent(command, c -> new ArrayList<>()).add(item));
        // Toggling items in different states would switch some on and others off, which is rarely what is meant
        if (parsed.intent() == Intent.TOGGLE && itemsByCommand.size() > 1) {
            String names = commands.keySet().stream().map(spokenNames::nameOf).collect(Collectors.joining(", "));
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.toggle_mixed_states",
                    "Cannot toggle {0} together because they are in different states.", names));
        }
        if (!isToolAvailable(context, ITEM_COMMAND_TOOL_ID)) {
            throw new UnrecoverableInterpretationException(i18n.getText(locale, "glinerhli.error.commands_not_allowed",
                    "Sending commands is not allowed in this context."));
        }
        for (Map.Entry<Item, Command> entry : commands.entrySet()) {
            sendCommand(entry.getKey(), entry.getValue(), conversation);
        }
        Intent intent = parsed.intent();
        if (intent != null && intent.isLockAction()) {
            // Never the short response, as you may not see or hear a lock
            return commandMapper.formatLockConfirmation(commands.keySet(), intent, locale);
        }
        String shortResponse = currentConfig.shortResponse.trim();
        if (!shortResponse.isEmpty() && itemsByCommand.keySet().stream().allMatch(CommandMapper::isNoticeable)) {
            return shortResponse;
        }
        return itemsByCommand.entrySet().stream()
                .map(entry -> commandMapper.formatCommandConfirmation(entry.getValue(), entry.getKey(), locale, zoneId))
                .collect(Collectors.joining(" "));
    }

    /**
     * Returns whether a command to the item may operate a lock. Groups forward commands to their members.
     *
     * @param orPartOfLock whether any item tagged as a lock and any point of a lock's equipment counts, as it may
     *            operate the lock without being a switch or tagged as one. Used while lock commands are disabled, where
     *            declining too much is the safe side.
     */
    private boolean reachesLock(Item item, Locale locale, boolean orPartOfLock) {
        Predicate<Item> isLock = candidate -> isLock(candidate, locale) || (orPartOfLock && isPartOfLock(candidate));
        return isLock.test(item)
                || (item instanceof GroupItem group && group.getAllMembers().stream().anyMatch(isLock));
    }

    /**
     * Returns whether the item is tagged as a lock or has an option to lock or unlock. Its commands may operate a lock
     * even if it is unclear which of them locks and which unlocks.
     */
    private static boolean isLock(Item item, Locale locale) {
        return ItemCapabilities.supports(Intent.LOCK, item) || CommandMapper.hasLockOption(item, locale);
    }

    private boolean isPartOfLock(Item item) {
        if (item.getTags().contains("Lock")) {
            return true;
        }
        Item equipment = semanticHierarchy.parentEquipment(item);
        return equipment != null && equipment.getTags().contains("Lock");
    }

    /**
     * Returns whether the context provides the tool. Without a context, there are no restrictions.
     */
    private static boolean isToolAvailable(@Nullable InterpreterContext context, String toolId) {
        return context == null || context.tools().stream().anyMatch(tool -> toolId.equals(tool.getUID()));
    }

    /**
     * Adds a call and result of the item state tool for all items, with the result formatted as by the actual tool.
     */
    private static void addStateToolCall(Conversation conversation, List<Item> items, Locale locale, ZoneId zoneId)
            throws InterpretationException {
        // Format all states before adding any message, so a failure does not leave a call without a result
        Map<String, String> states = new LinkedHashMap<>();
        for (Item item : items) {
            State state = item.getState();
            String rawState = state.toString();
            String displayState = ItemDisplayStateUtil.getDisplayState(item, state, locale, zoneId);
            states.put(item.getName(), displayState == null || displayState.equals(rawState) ? rawState
                    : displayState + " (" + rawState + ")");
        }
        // The tool only names the items if there are several, one per line with the line breaks of states escaped
        String result = states.size() == 1 ? states.values().iterator().next()
                : states.entrySet().stream()
                        .map(entry -> entry.getKey() + ": " + entry.getValue().replaceAll("\\R", "\\\\n") + "\n")
                        .collect(Collectors.joining());
        addMessage(conversation, ConversationRole.TOOL_CALL,
                new LLMToolCall(ITEM_STATE_TOOL_ID, Map.of("itemNames", String.join(",", states.keySet()))).toJson());
        addMessage(conversation, ConversationRole.TOOL_RETURN, result);
    }

    /**
     * Sends the command, and adds a call and result of the item command tool to the conversation, if there is one.
     */
    private void sendCommand(Item item, Command command, @Nullable Conversation conversation)
            throws InterpretationException {
        String itemName = item.getName();
        if (conversation != null) {
            addMessage(conversation, ConversationRole.TOOL_CALL,
                    new LLMToolCall(ITEM_COMMAND_TOOL_ID, Map.of("itemName", itemName, "command", command.toString()))
                            .toJson());
        }
        eventPublisher.post(ItemEventFactory.createCommandEvent(itemName, command, EVENT_SOURCE));
        if (conversation != null) {
            addMessage(conversation, ConversationRole.TOOL_RETURN,
                    "Successfully sent command '" + command + "' to item '" + itemName + "'.");
        }
    }

    private record Retrieval(ParsedUtterance parsed, List<Item> targetItems) {
    }

    /**
     * Runs Stage 1 (intent and slot extraction) and Stage 2 (item retrieval) on the active engines. A short command
     * in a known location skips both. So does opening or closing something in that location, unless nothing there
     * matches. If Stage 2 finds no match, pausing or skipping media applies to the players in that location.
     *
     * @return the parsed utterance and at least one item to apply it to
     */
    private Retrieval retrieve(Locale locale, String text, @Nullable String speakerLocation,
            GlinerHliConfiguration currentConfig) throws InterpretationException {
        engineLock.readLock().lock();
        try {
            LifecycleState state = this.lifecycleState;
            EngineBundle engines = this.activeEngines;
            if (state == LifecycleState.INITIALIZING || engines == null) {
                if (state == LifecycleState.FAILED) {
                    String reason = this.failureReason;
                    if (reason != null) {
                        throw new InterpretationException(i18n.getText(locale, "glinerhli.error.init_failed_reason",
                                "GLiNER interpreter failed to initialize: {0}", reason));
                    }
                    throw new InterpretationException(i18n.getText(locale, "glinerhli.error.init_failed",
                            "GLiNER interpreter failed to initialize."));
                }
                throw new InterpretationException(i18n.getText(locale, "glinerhli.error.initializing",
                        "Models are still initializing, please try again shortly."));
            }

            if (speakerLocation != null) {
                ShortCommand shortCommand = LanguageRegistry.forLocale(locale).shortCommand(text);
                if (shortCommand != null) {
                    return retrieveInLocation(locale, text, shortCommand, speakerLocation, engines);
                }
                Retrieval openClose = retrieveOpenCloseInLocation(locale, text, speakerLocation, engines);
                if (openClose != null) {
                    return openClose;
                }
            }

            // Stage 1: Intent & Slot Extraction
            float confidenceThreshold = (float) currentConfig.confidenceThreshold;
            ParsedUtterance parsed = engines.intentExtractor().parse(locale, text, confidenceThreshold);
            logger.debug("Stage 1 parsed utterance '{}': {}", text, parsed);

            if (parsed.intent() == null || parsed.intentScore() < confidenceThreshold) {
                throw new InterpretationException(i18n.getText(locale, "glinerhli.error.unknown_action",
                        "I could not understand the requested action."));
            }

            // Stage 2: Semantic Item Retrieval
            float similarityThreshold = (float) currentConfig.similarityThreshold;
            List<ScoredItem> matches = engines.itemIndex().search(parsed, text, locale, SEARCH_TOP_K, speakerLocation);
            if ((parsed.intent() == Intent.TURN_ON || parsed.intent() == Intent.TURN_OFF)
                    && areLocks(selectTargets(parsed, matches, similarityThreshold), locale)
                    && parsed.intent() == LanguageRegistry.forLocale(locale).resolveFallbackIntent(null, parsed.value(),
                            text)) {
                // Switching a lock is a request to lock or unlock, so the stricter selection applies as well. As for
                // those, a keyword must confirm the classified intent. Otherwise the request is declined later on.
                parsed = new ParsedUtterance(parsed.intent() == Intent.TURN_ON ? Intent.LOCK : Intent.UNLOCK,
                        parsed.intentScore(), parsed.device(), parsed.location(), parsed.value(), parsed.isAllScope());
                matches = engines.itemIndex().search(parsed, text, locale, SEARCH_TOP_K, speakerLocation);
            }
            if (logger.isDebugEnabled()) {
                logger.debug("Stage 2 candidates for '{}' (speaker location {}): {}", text, speakerLocation,
                        matches.stream().map(m -> String.format(Locale.ROOT, "%s=%.3f", m.item().getName(), m.score()))
                                .toList());
            }
            if (matches.isEmpty() || matches.getFirst().score() < similarityThreshold) {
                // A play request may name an option of the player's equipment instead, e.g. a favorite station
                PlayOption playOption = parsed.intent() == Intent.PLAY
                        ? engines.itemIndex().findPlayOption(parsed, text, locale, speakerLocation)
                        : null;
                if (playOption != null) {
                    logger.debug("Play option for '{}': {} of {}", text, playOption.label(),
                            playOption.item().getName());
                    return new Retrieval(new ParsedUtterance(Intent.SET_VALUE, parsed.intentScore(), parsed.device(),
                            parsed.location(), playOption.label(), false), List.of(playOption.item()));
                }
                Retrieval inRoom = speakerLocation != null
                        ? retrieveMediaInLocation(locale, text, parsed, speakerLocation, engines)
                        : null;
                if (inRoom != null) {
                    return inRoom;
                }
                throw new InterpretationException(i18n.getText(locale, "glinerhli.error.no_matching_item",
                        "I could not find a matching device or sensor."));
            }
            return new Retrieval(parsed, selectTargets(parsed, matches, similarityThreshold));
        } finally {
            engineLock.readLock().unlock();
        }
    }

    private static boolean areLocks(List<Item> items, Locale locale) {
        return !items.isEmpty() && items.stream().allMatch(item -> isLock(item, locale));
    }

    /**
     * Returns the items to apply the utterance to, or none if the best match is below the threshold.
     */
    private static List<Item> selectTargets(ParsedUtterance parsed, List<ScoredItem> matches,
            float similarityThreshold) {
        if (matches.isEmpty() || matches.getFirst().score() < similarityThreshold) {
            return List.of();
        }
        if (!parsed.isAllScope()) {
            return List.of(matches.getFirst().item());
        }
        Intent intent = parsed.intent();
        // The locks of an "all" request match by their words. Leaving one out would leave a door unlocked.
        boolean lockAction = intent != null && intent.isLockAction();
        return matches.stream().filter(m -> lockAction || m.score() >= similarityThreshold).map(ScoredItem::item)
                .toList();
    }

    /**
     * Finds all items in the location that a short command applies to. A toggle turns them off if any is on, otherwise
     * on. A relative change leaves out the items that are switched off, see {@link #withoutSwitchedOff}.
     *
     * @throws InterpretationException if no item matches. A short command names no location or device precisely
     *             enough to search elsewhere.
     */
    private Retrieval retrieveInLocation(Locale locale, String text, ShortCommand shortCommand, String location,
            EngineBundle engines) throws InterpretationException {
        Intent intent = shortCommand.intent();
        // A toggle is sent as on or off
        Intent lookupIntent = intent == Intent.TOGGLE ? Intent.TURN_ON : intent;
        List<Item> items = engines.itemIndex().findInLocation(lookupIntent, shortCommand.device(), locale, location);
        if (intent == Intent.INCREASE || intent == Intent.DECREASE) {
            items = withoutSwitchedOff(items, intent == Intent.INCREASE);
        }
        if (logger.isDebugEnabled()) {
            logger.debug("Short command '{}' in {}: {}", text, location, items.stream().map(Item::getName).toList());
        }
        if (items.isEmpty()) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.no_matching_item",
                    "I could not find a matching device or sensor."));
        }
        if (intent == Intent.TOGGLE) {
            intent = isAnyOn(items) ? Intent.TURN_OFF : Intent.TURN_ON;
        }
        return new Retrieval(new ParsedUtterance(intent, 1.0f, shortCommand.device(), null, shortCommand.value(), true),
                items);
    }

    /**
     * Finds the players in the speaker's location for pause, next or previous when the utterance names no device or
     * location, e.g. "Skip this one". Play is left out, as the utterance may name something to play.
     *
     * @return the players to command, or {@code null} if the utterance does not qualify or there is no player
     */
    private @Nullable Retrieval retrieveMediaInLocation(Locale locale, String text, ParsedUtterance parsed,
            String location, EngineBundle engines) {
        Intent intent = parsed.intent();
        if (intent == null || !ROOM_MEDIA_INTENTS.contains(intent) || parsed.device() != null
                || parsed.location() != null) {
            return null;
        }
        List<Item> items = engines.itemIndex().findInLocation(intent, null, locale, location);
        if (logger.isDebugEnabled()) {
            logger.debug("Media command '{}' in {}: {}", text, location, items.stream().map(Item::getName).toList());
        }
        return items.isEmpty() ? null
                : new Retrieval(new ParsedUtterance(intent, parsed.intentScore(), null, null, null, true), items);
    }

    /**
     * Finds the items in the location to open or close, e.g. for "close the blinds".
     *
     * @return the items to command, or {@code null} if the utterance is not an open or close command or no item
     *         matches
     */
    private @Nullable Retrieval retrieveOpenCloseInLocation(Locale locale, String text, String location,
            EngineBundle engines) {
        ShortCommand command = LanguageRegistry.forLocale(locale).openCloseCommand(text);
        if (command == null) {
            return null;
        }
        List<Item> items = engines.itemIndex().findInLocation(command.intent(), command.device(), locale, location);
        if (logger.isDebugEnabled()) {
            logger.debug("Open/close command '{}' in {}: {}", text, location,
                    items.stream().map(Item::getName).toList());
        }
        return items.isEmpty() ? null
                : new Retrieval(new ParsedUtterance(command.intent(), 1.0f, command.device(), null, null, true), items);
    }

    /**
     * Leaves out the items that are switched off, e.g. the lights that are off for "brighter". If none is on, an
     * increase applies to all of them. Items that cannot be switched, such as setpoints, are kept.
     */
    private static List<Item> withoutSwitchedOff(List<Item> items, boolean increase) {
        List<Item> switchable = items.stream().filter(item -> item.getAcceptedCommandTypes().contains(OnOffType.class))
                .toList();
        if (increase && !isAnyOn(switchable)) {
            return items;
        }
        return items.stream().filter(item -> !switchable.contains(item) || isAnyOn(List.of(item))).toList();
    }

    /**
     * Returns {@code true} if any of the items, or for a group any of its members, is on.
     */
    private static boolean isAnyOn(List<Item> items) {
        return items.stream()
                .flatMap(item -> item instanceof GroupItem group
                        ? Stream.concat(Stream.of(item), group.getAllMembers().stream())
                        : Stream.of(item))
                .anyMatch(item -> item.getStateAs(OnOffType.class) == OnOffType.ON);
    }

    private void validateWritePermission(Item item, Locale locale) throws InterpretationException {
        if (itemPermissionResolver.getPermission(item) != ItemPermission.READ_WRITE) {
            throw new UnrecoverableInterpretationException(i18n.getText(locale, "glinerhli.error.read_only",
                    "{0} is read-only and cannot be controlled.", spokenNames.nameOf(item)));
        }
    }

    private void startAsyncInitialization(GlinerHliConfiguration targetConfig) {
        long currentGen = generation.incrementAndGet();
        cancelInitFuture();
        EngineBundle oldEngines = swapActiveEngines(null, LifecycleState.INITIALIZING, null);
        closeEngines(oldEngines);

        scheduleInitialization(currentGen, targetConfig, 0, Duration.ZERO);
    }

    private void scheduleInitialization(long expectedGen, GlinerHliConfiguration targetConfig, int attempt,
            Duration delay) {
        synchronized (initLock) {
            // A deactivation or configuration change after the generation check cancels this future under the lock
            if (generation.get() != expectedGen) {
                return;
            }
            initFuture = scheduler.schedule(() -> initializeEngines(expectedGen, targetConfig, attempt),
                    delay.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    private void initializeEngines(long expectedGen, GlinerHliConfiguration targetConfig, int attempt) {
        ModelManager manager = this.modelManager;
        if (manager == null) {
            failIfCurrentGeneration(expectedGen, "No model manager available");
            return;
        }
        ModelManager.ModelPaths paths;
        try {
            paths = manager.ensureModelsAvailable(targetConfig);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.debug("GLiNER HLI initialization interrupted");
            return;
        } catch (IOException e) {
            // Downloads fail while the network is unavailable (e.g. during boot) and files may be provided manually
            retryLater(expectedGen, targetConfig, attempt, e);
            return;
        } catch (URISyntaxException | RuntimeException e) {
            // Not retried, as it fails the same way again until the configuration changes, e.g. for an invalid path
            String message = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
            if (failIfCurrentGeneration(expectedGen, message)) {
                logger.warn("Failed to prepare the GLiNER HLI models: {}", message, e);
            }
            return;
        }
        if (generation.get() != expectedGen || Thread.currentThread().isInterrupted()) {
            return;
        }
        loadEngines(expectedGen, targetConfig, paths);
    }

    private void retryLater(long expectedGen, GlinerHliConfiguration targetConfig, int attempt, IOException e) {
        Duration delay = RETRY_DELAYS.get(Math.min(attempt, RETRY_DELAYS.size() - 1));
        String message = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
        if (!failIfCurrentGeneration(expectedGen, message)) {
            return;
        }
        if (attempt == 0) {
            logger.warn("GLiNER HLI models are unavailable, retrying in {} minutes: {}", delay.toMinutes(), message);
        } else {
            logger.debug("GLiNER HLI models are still unavailable, retrying in {} minutes: {}", delay.toMinutes(),
                    message);
        }
        scheduleInitialization(expectedGen, targetConfig, attempt + 1, delay);
    }

    // Package-private for testing
    void loadEngines(long expectedGen, GlinerHliConfiguration targetConfig, ModelManager.ModelPaths paths) {
        GlinerIntentExtractor intentExtractor = null;
        ConfigurableOnnxEmbedder embedder = null;
        SemanticItemIndex itemIndex = null;
        try {
            intentExtractor = new GlinerIntentExtractor(paths.glinerDir(), targetConfig.glinerVariant,
                    targetConfig.glinerMode);
            if (generation.get() != expectedGen || Thread.currentThread().isInterrupted()) {
                closeQuietly(intentExtractor);
                return;
            }

            embedder = new ConfigurableOnnxEmbedder(paths.embeddingDir(), paths.embeddingModelFile(),
                    targetConfig.embeddingPooling, targetConfig.embeddingDimension, targetConfig.embeddingDocPrefix,
                    targetConfig.embeddingQueryPrefix);
            if (generation.get() != expectedGen || Thread.currentThread().isInterrupted()) {
                closeQuietly(embedder);
                closeQuietly(intentExtractor);
                return;
            }

            itemIndex = new SemanticItemIndex(itemRegistry, semanticTagRegistry, metadataRegistry, semanticsService,
                    itemPermissionResolver, embedder, indexExecutor, localeProvider);
            itemIndex.activate();

            EngineBundle bundle = new EngineBundle(intentExtractor, embedder, itemIndex);
            EngineBundle displaced = publishIfCurrentGeneration(expectedGen, bundle);
            if (bundle.equals(displaced)) {
                closeEngines(bundle);
                return;
            }
            closeEngines(displaced);
            logger.info("GLiNER Human Language Interpreter initialized and ready ({} items indexed)", itemIndex.size());
        } catch (Exception | Error e) {
            // Native libraries that cannot be loaded cause errors, not exceptions
            cleanupPartial(intentExtractor, embedder, itemIndex);
            String message = Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
            if (failIfCurrentGeneration(expectedGen, message)) {
                logger.warn("Failed to initialize GLiNER Human Language Interpreter: {}", message, e);
            }
        }
    }

    /**
     * Marks the interpreter as failed unless a newer initialization or deactivation superseded {@code expectedGen}.
     *
     * @return whether the failure applied
     */
    private boolean failIfCurrentGeneration(long expectedGen, String reason) {
        engineLock.writeLock().lock();
        try {
            if (generation.get() != expectedGen) {
                return false;
            }
            this.activeEngines = null;
            this.lifecycleState = LifecycleState.FAILED;
            this.failureReason = reason;
            return true;
        } finally {
            engineLock.writeLock().unlock();
        }
    }

    private @Nullable EngineBundle publishIfCurrentGeneration(long expectedGen, EngineBundle bundle) {
        engineLock.writeLock().lock();
        try {
            if (generation.get() != expectedGen) {
                return bundle;
            }
            EngineBundle previous = this.activeEngines;
            this.activeEngines = bundle;
            this.failureReason = null;
            this.lifecycleState = LifecycleState.READY;
            return previous;
        } finally {
            engineLock.writeLock().unlock();
        }
    }

    private @Nullable EngineBundle swapActiveEngines(@Nullable EngineBundle next, LifecycleState nextState,
            @Nullable String reason) {
        engineLock.writeLock().lock();
        try {
            EngineBundle previous = this.activeEngines;
            this.activeEngines = next;
            this.lifecycleState = nextState;
            this.failureReason = reason;
            return previous;
        } finally {
            engineLock.writeLock().unlock();
        }
    }

    private void cancelInitFuture() {
        synchronized (initLock) {
            Future<?> future = this.initFuture;
            if (future != null) {
                future.cancel(true);
                this.initFuture = null;
            }
        }
    }

    private void closeEngines(@Nullable EngineBundle bundle) {
        if (bundle == null) {
            return;
        }
        bundle.itemIndex().deactivate();
        if (bundle.embedder() instanceof AutoCloseable closeableEmbedder) {
            closeQuietly(closeableEmbedder);
        }
        closeQuietly(bundle.intentExtractor());
    }

    private void cleanupPartial(@Nullable GlinerIntentExtractor intentExtractor,
            @Nullable ConfigurableOnnxEmbedder embedder, @Nullable SemanticItemIndex itemIndex) {
        if (itemIndex != null) {
            itemIndex.deactivate();
        }
        if (embedder != null) {
            closeQuietly(embedder);
        }
        if (intentExtractor != null) {
            closeQuietly(intentExtractor);
        }
    }

    private void closeQuietly(AutoCloseable resource) {
        try {
            resource.close();
        } catch (Exception e) {
            logger.debug("Error closing resource: {}", e.getMessage());
        }
    }

    private static GlinerHliConfiguration parseConfiguration(Map<String, Object> properties) {
        return new Configuration(properties).as(GlinerHliConfiguration.class);
    }
}
