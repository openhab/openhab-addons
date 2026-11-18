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

import static org.openhab.core.voice.VoiceManager.VOICE_SOURCE;
import static org.openhab.voice.glinerhli.internal.GlinerHliConstants.*;

import java.io.IOException;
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
import java.util.stream.Collectors;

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
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.events.ItemEventFactory;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.types.Command;
import org.openhab.core.voice.security.ItemPermission;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.core.voice.text.HumanLanguageInterpreter;
import org.openhab.core.voice.text.InterpretationException;
import org.openhab.core.voice.text.InterpreterContext;
import org.openhab.core.voice.text.UnrecoverableInterpretationException;
import org.openhab.core.voice.text.conversation.Conversation;
import org.openhab.core.voice.text.conversation.ConversationException;
import org.openhab.core.voice.text.conversation.ConversationRole;
import org.openhab.voice.glinerhli.internal.embedding.ConfigurableOnnxEmbedder;
import org.openhab.voice.glinerhli.internal.embedding.TextEmbedder;
import org.openhab.voice.glinerhli.internal.extraction.GlinerIntentExtractor;
import org.openhab.voice.glinerhli.internal.extraction.IntentExtractor;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.item.ItemSupport;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.mapping.CommandMapper;
import org.openhab.voice.glinerhli.internal.model.ModelManager;
import org.openhab.voice.glinerhli.internal.retrieval.ScoredItem;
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
    private final ItemPermissionResolver itemPermissionResolver;
    private final LocaleProvider localeProvider;
    private final TimeZoneProvider timeZoneProvider;
    private final I18nSupport i18n;
    /** Absent when the engines are injected for testing. */
    private final @Nullable ModelManager modelManager;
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
            final @Reference ItemPermissionResolver itemPermissionResolver,
            final @Reference LocaleProvider localeProvider, final @Reference TimeZoneProvider timeZoneProvider,
            final @Reference TranslationProvider translationProvider,
            final @Reference HttpClientFactory httpClientFactory, BundleContext bundleContext,
            Map<String, Object> properties) {
        this.itemRegistry = itemRegistry;
        this.eventPublisher = eventPublisher;
        this.semanticTagRegistry = semanticTagRegistry;
        this.itemPermissionResolver = itemPermissionResolver;
        this.localeProvider = localeProvider;
        this.timeZoneProvider = timeZoneProvider;
        this.i18n = new I18nSupport(translationProvider, bundleContext.getBundle());
        this.commandMapper = new CommandMapper(this.i18n);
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
            SemanticTagRegistry semanticTagRegistry, ItemPermissionResolver itemPermissionResolver,
            LocaleProvider localeProvider, TimeZoneProvider timeZoneProvider, I18nSupport i18n,
            GlinerHliConfiguration config, @Nullable IntentExtractor intentExtractor, @Nullable TextEmbedder embedder) {
        this.itemRegistry = itemRegistry;
        this.eventPublisher = eventPublisher;
        this.semanticTagRegistry = semanticTagRegistry;
        this.itemPermissionResolver = itemPermissionResolver;
        this.localeProvider = localeProvider;
        this.timeZoneProvider = timeZoneProvider;
        this.i18n = i18n;
        this.commandMapper = new CommandMapper(this.i18n);
        this.modelManager = null;
        this.indexExecutor = null;
        this.config = config;

        if (intentExtractor != null && embedder != null) {
            SemanticItemIndex itemIndex = new SemanticItemIndex(itemRegistry, semanticTagRegistry,
                    itemPermissionResolver, embedder, null, localeProvider);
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
            logger.debug("GLiNER HLI thresholds updated in-place (confidence={}, similarity={})",
                    nextConfig.confidenceThreshold, nextConfig.similarityThreshold);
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
        return interpretWithLocation(locale, text, null);
    }

    /**
     * {@inheritDoc}
     *
     * Prefers items in the location of the dialog, if known. See {@link SemanticItemIndex#search}.
     */
    @Override
    public String interpret(Locale locale, InterpreterContext interpreterContext) throws InterpretationException {
        Conversation.Message message = interpreterContext.conversation().getLastMessage();
        if (message == null || message.role() != ConversationRole.USER) {
            throw new InterpretationException("Last conversation message is not a user message");
        }
        String response = interpretWithLocation(locale, message.content(), interpreterContext.locationItem());
        try {
            interpreterContext.conversation().addMessage(ConversationRole.OPENHAB, response);
        } catch (ConversationException e) {
            String errMsg = e.getMessage();
            throw new UnrecoverableInterpretationException(errMsg != null ? errMsg : "Unknown conversation error");
        }
        return response;
    }

    private String interpretWithLocation(Locale locale, String text, @Nullable String speakerLocation)
            throws InterpretationException {
        if (text.isBlank()) {
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.empty_input", "Empty input."));
        }
        Locale language = indexedLanguage();
        if (!language.getLanguage().equals(locale.getLanguage())) {
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.unsupported_language", "This language is not supported."));
        }
        try {
            return interpretSupported(locale, text, speakerLocation);
        } catch (RuntimeException e) {
            logger.warn("Unexpected error interpreting '{}': {}", text, e.getMessage(), e);
            throw new InterpretationException(
                    i18n.getText(locale, "glinerhli.error.internal", "An internal error occurred."), e);
        }
    }

    private String interpretSupported(Locale locale, String text, @Nullable String speakerLocation)
            throws InterpretationException {
        GlinerHliConfiguration currentConfig = this.config;
        float similarityThreshold = (float) currentConfig.similarityThreshold;
        // Only inference and retrieval need the engines; mapping and posting run without holding the lock, so that
        // reconfiguration and deactivation do not wait for framework calls
        Retrieval retrieval = retrieve(locale, text, speakerLocation, currentConfig);
        ParsedUtterance parsed = retrieval.parsed();
        List<ScoredItem> matches = retrieval.matches();
        List<Item> targetItems = parsed.isAllScope()
                ? matches.stream().filter(m -> m.score() >= similarityThreshold).map(ScoredItem::item).toList()
                : List.of(matches.getFirst().item());

        // Stage 3a: State Query
        if (parsed.intent() == Intent.QUERY_STATE) {
            ZoneId zoneId = timeZoneProvider.getTimeZone();
            return targetItems.stream().map(item -> commandMapper.formatStateResponse(item, locale, zoneId))
                    .collect(Collectors.joining(" "));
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
            String names = commands.keySet().stream().map(ItemSupport::displayName).collect(Collectors.joining(", "));
            throw new InterpretationException(i18n.getText(locale, "glinerhli.error.toggle_mixed_states",
                    "Cannot toggle {0} together because they are in different states.", names));
        }
        commands.forEach((item, command) -> eventPublisher
                .post(ItemEventFactory.createCommandEvent(item.getName(), command, VOICE_SOURCE)));
        return itemsByCommand.entrySet().stream()
                .map(entry -> commandMapper.formatCommandConfirmation(entry.getValue(), entry.getKey(), locale))
                .collect(Collectors.joining(" "));
    }

    private record Retrieval(ParsedUtterance parsed, List<ScoredItem> matches) {
    }

    /**
     * Runs Stage 1 (intent and slot extraction) and Stage 2 (item retrieval) on the active engines.
     *
     * @return the parsed utterance and at least one match above the similarity threshold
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

            // Stage 1: Intent & Slot Extraction
            float confidenceThreshold = (float) currentConfig.confidenceThreshold;
            ParsedUtterance parsed = engines.intentExtractor().parse(locale, text, confidenceThreshold);
            logger.debug("Stage 1 parsed utterance '{}': {}", text, parsed);

            if (parsed.intent() == null || parsed.intentScore() < confidenceThreshold) {
                throw new InterpretationException(i18n.getText(locale, "glinerhli.error.unknown_action",
                        "I could not understand the requested action."));
            }

            // Stage 2: Semantic Item Retrieval
            List<ScoredItem> matches = engines.itemIndex().search(parsed, text, locale, SEARCH_TOP_K, speakerLocation);
            if (logger.isDebugEnabled()) {
                logger.debug("Stage 2 candidates for '{}' (speaker location {}): {}", text, speakerLocation,
                        matches.stream().map(m -> String.format(Locale.ROOT, "%s=%.3f", m.item().getName(), m.score()))
                                .toList());
            }
            if (matches.isEmpty() || matches.getFirst().score() < (float) currentConfig.similarityThreshold) {
                throw new InterpretationException(i18n.getText(locale, "glinerhli.error.no_matching_item",
                        "I could not find a matching device or sensor."));
            }
            return new Retrieval(parsed, matches);
        } finally {
            engineLock.readLock().unlock();
        }
    }

    private void validateWritePermission(Item item, Locale locale) throws InterpretationException {
        if (itemPermissionResolver.getPermission(item) != ItemPermission.READ_WRITE) {
            throw new UnrecoverableInterpretationException(i18n.getText(locale, "glinerhli.error.read_only",
                    "{0} is read-only and cannot be controlled.", ItemSupport.displayName(item)));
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

    private void loadEngines(long expectedGen, GlinerHliConfiguration targetConfig, ModelManager.ModelPaths paths) {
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

            itemIndex = new SemanticItemIndex(itemRegistry, semanticTagRegistry, itemPermissionResolver, embedder,
                    indexExecutor, localeProvider);
            itemIndex.activate();

            EngineBundle bundle = new EngineBundle(intentExtractor, embedder, itemIndex);
            EngineBundle displaced = publishIfCurrentGeneration(expectedGen, bundle);
            if (bundle.equals(displaced)) {
                closeEngines(bundle);
                return;
            }
            closeEngines(displaced);
            logger.info("GLiNER Human Language Interpreter initialized and ready ({} items indexed)", itemIndex.size());
        } catch (Exception e) {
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
