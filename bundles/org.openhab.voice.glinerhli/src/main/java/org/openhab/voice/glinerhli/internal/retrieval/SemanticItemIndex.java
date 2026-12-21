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

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.registry.RegistryChangeListener;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.ItemRegistryChangeListener;
import org.openhab.core.items.ItemUtil;
import org.openhab.core.items.Metadata;
import org.openhab.core.items.MetadataRegistry;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.semantics.SemanticTag;
import org.openhab.core.semantics.SemanticTagRegistry;
import org.openhab.core.semantics.SemanticsService;
import org.openhab.core.types.UnDefType;
import org.openhab.core.voice.security.ItemPermission;
import org.openhab.core.voice.security.ItemPermissionResolver;
import org.openhab.voice.glinerhli.internal.Intent;
import org.openhab.voice.glinerhli.internal.embedding.TextEmbedder;
import org.openhab.voice.glinerhli.internal.extraction.ParsedUtterance;
import org.openhab.voice.glinerhli.internal.item.ItemCapabilities;
import org.openhab.voice.glinerhli.internal.language.LanguageRegistry;
import org.openhab.voice.glinerhli.internal.language.LanguageSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live semantic vector index over openHAB's {@link ItemRegistry} and Semantic Model.
 * <p>
 * Tracks item additions, updates, and removals via {@link ItemRegistryChangeListener}, as well as item access and
 * system locale changes, and keeps the embedding of each item's {@link ItemDocument} up to date. Searches embed the
 * {@link SearchQuery} and leave the selection to the {@link ItemRanker}.
 * <p>
 * Items are also found by their synonyms metadata, the same one openHAB's standard interpreter uses. The label and
 * synonyms of each semantic tag work too, e.g. "AC" for an air conditioner.
 *
 * @author Florian Hotze - Initial contribution
 * @author Dan Cunningham - Synonyms support
 */
@NonNullByDefault
public class SemanticItemIndex implements ItemRegistryChangeListener {

    private final Logger logger = LoggerFactory.getLogger(SemanticItemIndex.class);
    private final ItemRegistry itemRegistry;
    private final SemanticTagRegistry semanticTagRegistry;
    private final MetadataRegistry metadataRegistry;
    private final SemanticHierarchy hierarchy;
    private final ItemNames names;
    private final ItemRanker ranker;
    private final PlayOptionFinder playOptionFinder;
    private final ItemPermissionResolver itemPermissionResolver;
    private final TextEmbedder embedder;
    /**
     * Runs all index mutations; it must execute tasks sequentially, so that concurrent mutations cannot get lost or
     * applied out of order. Without an executor, mutations are applied synchronously by the calling thread.
     */
    private final @Nullable ExecutorService indexExecutor;
    private final LocaleProvider localeProvider;
    /** The locale of the indexed option labels. */
    private volatile Locale indexLocale;
    private volatile ConcurrentHashMap<String, IndexedItem> index = new ConcurrentHashMap<>();
    private volatile boolean active = true;
    /**
     * Held for reading around every embedder call, so that {@link #deactivate()} can wait for in-flight embeddings
     * before the native embedder session is closed.
     */
    private final ReentrantReadWriteLock embedderLock = new ReentrantReadWriteLock();
    private final Runnable accessChangeListener = this::onItemAccessChanged;
    private final AtomicBoolean accessReconciliationPending = new AtomicBoolean();
    private final AtomicBoolean localeRebuildPending = new AtomicBoolean();
    private final AtomicBoolean tagRebuildPending = new AtomicBoolean();
    private final RegistryChangeListener<Metadata> synonymsChangeListener = new RegistryChangeListener<>() {
        @Override
        public void added(Metadata element) {
            onMetadataChanged(element);
        }

        @Override
        public void removed(Metadata element) {
            onMetadataChanged(element);
        }

        @Override
        public void updated(Metadata oldElement, Metadata element) {
            if (!oldElement.getValue().equals(element.getValue())) {
                onMetadataChanged(element);
            }
        }
    };
    private final Set<String> pendingSynonymChanges = ConcurrentHashMap.newKeySet();
    private final RegistryChangeListener<SemanticTag> tagChangeListener = new RegistryChangeListener<>() {
        @Override
        public void added(SemanticTag element) {
            onTagsChanged();
        }

        @Override
        public void removed(SemanticTag element) {
            onTagsChanged();
        }

        @Override
        public void updated(SemanticTag oldElement, SemanticTag element) {
            onTagsChanged();
        }
    };

    public SemanticItemIndex(ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry,
            MetadataRegistry metadataRegistry, SemanticsService semanticsService,
            ItemPermissionResolver itemPermissionResolver, TextEmbedder embedder,
            @Nullable ExecutorService indexExecutor, LocaleProvider localeProvider) {
        this.itemRegistry = itemRegistry;
        this.semanticTagRegistry = semanticTagRegistry;
        this.metadataRegistry = metadataRegistry;
        this.hierarchy = new SemanticHierarchy(itemRegistry, semanticTagRegistry);
        this.names = new ItemNames(metadataRegistry, semanticTagRegistry, semanticsService);
        this.itemPermissionResolver = itemPermissionResolver;
        this.ranker = new ItemRanker(itemRegistry, hierarchy, names, this::isAccessible);
        this.playOptionFinder = new PlayOptionFinder(itemRegistry, hierarchy, itemPermissionResolver);
        this.embedder = embedder;
        this.indexExecutor = indexExecutor;
        this.localeProvider = localeProvider;
        this.indexLocale = LanguageRegistry.effectiveLocale(localeProvider.getLocale());
    }

    /**
     * Follows changes to items, item access, synonyms and semantic tags. Builds the index and returns when it is done.
     * <p>
     * The listeners are registered first and the build is queued behind the changes they notify, so that no change
     * between reading the registry and registering the listeners gets lost.
     */
    public void activate() {
        itemRegistry.addRegistryChangeListener(this);
        itemPermissionResolver.addItemAccessChangeListener(accessChangeListener);
        metadataRegistry.addRegistryChangeListener(synonymsChangeListener);
        semanticTagRegistry.addRegistryChangeListener(tagChangeListener);
        ExecutorService executor = this.indexExecutor;
        if (executor == null) {
            rebuildIndex();
            return;
        }
        try {
            executor.submit(this::rebuildIndex).get();
        } catch (InterruptedException e) {
            // Initialization was cancelled, the caller checks whether it is still current
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            throw new IllegalStateException("Failed to build the item index", e.getCause());
        }
    }

    /**
     * Rebuilds the index from all currently registered openHAB Items, with the option labels in the system locale, or
     * in English if the system locale is not supported. Must only be called from the index executor, or directly if
     * there is none.
     */
    void rebuildIndex() {
        Locale locale = LanguageRegistry.effectiveLocale(localeProvider.getLocale());
        // Build a new index and swap it in, so concurrent searches never see a partially built index
        ConcurrentHashMap<String, IndexedItem> rebuilt = new ConcurrentHashMap<>();
        for (Item item : itemRegistry.getAll()) {
            if (!active) {
                return;
            }
            indexInto(rebuilt, item.getName(), locale);
        }
        indexLocale = locale;
        index = rebuilt;
        logger.debug("Indexed {} openHAB items in SemanticItemIndex", rebuilt.size());
    }

    /**
     * Stops tracking changes and marks this index inactive so pending async listener callbacks stop mutating or
     * invoking the embedder, and waits for embeddings in progress, after which the embedder may be closed.
     */
    public void deactivate() {
        active = false;
        itemRegistry.removeRegistryChangeListener(this);
        itemPermissionResolver.removeItemAccessChangeListener(accessChangeListener);
        metadataRegistry.removeRegistryChangeListener(synonymsChangeListener);
        semanticTagRegistry.removeRegistryChangeListener(tagChangeListener);
        embedderLock.writeLock().lock();
        embedderLock.writeLock().unlock();
        index.clear();
    }

    /**
     * @return the locale the items are indexed in
     */
    public Locale locale() {
        return indexLocale;
    }

    public int size() {
        return index.size();
    }

    /**
     * Serializes an openHAB Item into the document text that is embedded, see {@link ItemDocument}.
     *
     * @param item item to serialize
     * @param itemRegistry registry for resolving parent groups
     * @param semanticTagRegistry semantic tag registry for resolving custom/default semantic tags
     * @param metadataRegistry registry for reading synonyms
     * @param semanticsService service for reading the labels and synonyms of semantic tags
     * @param locale locale of the state and command option labels and of the semantic tags
     * @return serialized semantic description
     */
    static String serializeItem(Item item, ItemRegistry itemRegistry, SemanticTagRegistry semanticTagRegistry,
            MetadataRegistry metadataRegistry, SemanticsService semanticsService, Locale locale) {
        return ItemDocument.describe(item, new SemanticHierarchy(itemRegistry, semanticTagRegistry),
                new ItemNames(metadataRegistry, semanticTagRegistry, semanticsService), locale).text();
    }

    /**
     * Searches the live index for the items the parsed utterance identifies, see {@link ItemRanker#rank}.
     *
     * @param parsed Stage 1 extraction result
     * @param rawUtterance original user utterance, used for lexical matching and when device/location slots are missing
     * @param locale active user utterance locale
     * @param topK maximum results for normal single-target queries
     * @param speakerLocation location group item of the speaker, if known
     * @return descending score-sorted matches, with the selected item first
     */
    public List<ScoredItem> search(ParsedUtterance parsed, @Nullable String rawUtterance, Locale locale, int topK,
            @Nullable String speakerLocation) {
        if (parsed.intent() == null) {
            return List.of();
        }
        checkLocale();
        SearchQuery query = SearchQuery.of(parsed, rawUtterance, LanguageRegistry.forLocale(locale), speakerLocation);
        if (query == null) {
            return List.of();
        }
        float[] queryVector;
        embedderLock.readLock().lock();
        try {
            if (!active) {
                return List.of();
            }
            queryVector = embedder.embedQuery(query.queryText());
        } finally {
            embedderLock.readLock().unlock();
        }
        return ranker.rank(query, queryVector, index.values(), topK);
    }

    /**
     * Finds the option a play request names, e.g. the "Morning Jazz" favorite in "play Morning Jazz in the kitchen",
     * see {@link PlayOptionFinder#find}.
     *
     * @param parsed Stage 1 extraction result
     * @param utterance original user utterance
     * @param locale active user utterance locale
     * @param speakerLocation location group item of the speaker, if known
     * @return the option, or {@code null} if none or several match
     */
    public @Nullable PlayOption findPlayOption(ParsedUtterance parsed, String utterance, Locale locale,
            @Nullable String speakerLocation) {
        checkLocale();
        return playOptionFinder.find(parsed, utterance, LanguageRegistry.forLocale(locale), locale, speakerLocation,
                index.values());
    }

    /**
     * Returns all items in the location that accept the intent and whose own label, synonyms or tags name the device.
     * Their equipment, name and type do not count. Other device words must name its location. Words of the floor around
     * the location name other rooms too and do not count. Measurements, status and color temperature points are left
     * out. So are items that voice control may not change.
     * <p>
     * A relative change or a new value applies to the setpoints among the matches if there are any. Of the points of
     * one equipment, it applies to the ones whose labels the device word covers best, e.g. "Volume" rather than "Slave
     * Volume" of a speaker. A new value only applies to items that take a number. A relative change leaves out items
     * with an unknown state. There is nothing to change them relative to.
     * <p>
     * As for "all" requests, the matched items are commanded rather than a group containing them. Such a group may
     * contain other items too. A group is only returned if none of its members matches, e.g. because they have no
     * label.
     *
     * @param device word naming the items, or {@code null} to select them by the intent alone
     * @param location location group item
     */
    public List<Item> findInLocation(Intent intent, @Nullable String device, Locale locale, String location) {
        checkLocale();
        LanguageSupport language = LanguageRegistry.forLocale(locale);
        List<QueryTerm> deviceTerms = device != null ? QueryTerm.extract(language, intent, device, null, null)
                : List.of();
        Set<String> requestWords = QueryTerm.words(deviceTerms);
        boolean temperature = device != null && language.namesTemperature(device);
        boolean relative = intent == Intent.INCREASE || intent == Intent.DECREASE;
        Set<String> outerLocationTokens = ranker.outerLocationTokens(location, locale);
        Map<Item, Float> coverageByItem = new LinkedHashMap<>();
        for (IndexedItem indexed : index.values()) {
            Item item = itemRegistry.get(indexed.itemName());
            if (item == null || !hierarchy.isBelow(item, location, Integer.MAX_VALUE)
                    || !ItemCapabilities.supports(intent, item)
                    || itemPermissionResolver.getPermission(item) != ItemPermission.READ_WRITE
                    || item.getTags().contains("Measurement") || item.getTags().contains("Status")
                    || ItemRanker.isColorTemperature(item, language)
                    || (!temperature && isLabeledTemperature(item, language))
                    || (relative && item.getState() instanceof UnDefType)
                    || (intent == Intent.SET_VALUE && !ItemCapabilities.acceptsNumber(item)) || (device != null
                            && !namesDevice(deviceTerms, requestWords, indexed.tokens(), outerLocationTokens))) {
                continue;
            }
            coverageByItem.put(item, ItemRanker.coverage(deviceTerms, indexed.tokens().names()));
        }
        if (relative || intent == Intent.SET_VALUE) {
            // E.g. "Heat Setpoint" rather than "Temperature Calibration"
            if (coverageByItem.keySet().stream().anyMatch(SemanticItemIndex::isSetpoint)) {
                coverageByItem.keySet().removeIf(item -> !isSetpoint(item));
            }
            Map<String, Float> bestByEquipment = new HashMap<>();
            coverageByItem.forEach(
                    (item, coverage) -> bestByEquipment.merge(hierarchy.equipmentOf(item), coverage, Math::max));
            coverageByItem.entrySet().removeIf(
                    entry -> !entry.getValue().equals(bestByEquipment.get(hierarchy.equipmentOf(entry.getKey()))));
        }
        if (relative) {
            // A color light's Color and Dimmer points both change its brightness. Change it once.
            Set<String> dimmed = coverageByItem.keySet().stream()
                    .filter(item -> CoreItemFactory.DIMMER.equals(ItemUtil.getMainItemType(item.getType())))
                    .map(hierarchy::equipmentOf).collect(Collectors.toSet());
            coverageByItem.keySet()
                    .removeIf(item -> CoreItemFactory.COLOR.equals(ItemUtil.getMainItemType(item.getType()))
                            && dimmed.contains(hierarchy.equipmentOf(item)));
        }
        Set<Item> matches = coverageByItem.keySet();
        return matches.stream()
                .filter(item -> !(item instanceof GroupItem group) || matches.stream().noneMatch(
                        member -> hierarchy.isBelow(member, group.getName(), SemanticHierarchy.MAX_GROUP_DEPTH)))
                .toList();
    }

    /**
     * Returns true if the item's own label, synonyms or tags name the device, and its location explains the other
     * device words.
     */
    private static boolean namesDevice(List<QueryTerm> deviceTerms, Set<String> requestWords,
            ItemDocument.Tokens tokens, Set<String> outerLocationTokens) {
        return ItemRanker.targetEvidence(deviceTerms, tokens.naming().heardIn(requestWords)) > 0.0f && ItemRanker
                .unexplainedTerms(deviceTerms,
                        tokens.naming().plus(tokens.location().minus(outerLocationTokens)).heardIn(requestWords))
                .isEmpty();
    }

    private static boolean isSetpoint(Item item) {
        return item.getTags().contains("Setpoint");
    }

    /**
     * The color temperature of a light is often labeled with an abbreviation only, e.g. "Hue Lamp 1 Temp". Setpoints
     * have such labels too. This check therefore does not apply when the device is a temperature.
     */
    private static boolean isLabeledTemperature(Item item, LanguageSupport language) {
        String label = item.getLabel();
        return label != null && language.namesTemperature(label);
    }

    /**
     * Items without a label are usually technical items that users do not address by voice. Inaccessible items are
     * not indexed; {@link #reconcileAccess()} keeps the index in sync with permission changes, and the
     * {@link ItemRanker} checks access again, as it may change before the index is updated.
     */
    private boolean isIndexable(Item item) {
        String label = item.getLabel();
        if (label == null || label.isBlank() || !isAccessible(item) || CoreItemFactory.IMAGE.equals(item.getType())) {
            return false;
        }
        if (item instanceof GroupItem groupItem) {
            // Skip pure semantic container groups without a base item
            return groupItem.getBaseItem() != null;
        }
        return true;
    }

    private boolean isAccessible(Item item) {
        return itemPermissionResolver.isAccessible(item);
    }

    private void indexSingleItem(String itemName) {
        indexInto(index, itemName, indexLocale);
    }

    /**
     * Indexes the item currently registered under the given name, or removes it from the index if it is not
     * registered or not indexable (anymore), e.g. because it has become inaccessible. The item is looked up when the
     * queued task runs rather than taken from the change notification, so an outdated instance is never indexed.
     */
    private void indexInto(ConcurrentHashMap<String, IndexedItem> target, String itemName, Locale locale) {
        if (!active) {
            return;
        }
        Item item = itemRegistry.get(itemName);
        if (item == null) {
            target.remove(itemName);
            return;
        }
        String label = item.getLabel();
        if (label == null || label.isBlank()) {
            logger.debug("Not indexing item '{}' as it has no label", itemName);
            target.remove(itemName);
            return;
        }
        if (!isIndexable(item)) {
            target.remove(itemName);
            return;
        }
        embedderLock.readLock().lock();
        try {
            if (!active) {
                return;
            }
            ItemDocument document = ItemDocument.describe(item, hierarchy, names, locale);
            String docText = document.text();
            // Keep the embedding if the text did not change, e.g. after a new synonym of the item's location
            IndexedItem previous = index.get(itemName);
            float[] embedding = previous != null && previous.documentText().equals(docText) ? previous.embedding()
                    : embedder.embedDocument(document.point(), docText);
            target.put(itemName, new IndexedItem(itemName, docText, embedding, document.tokens()));
        } catch (RuntimeException e) {
            // Do not keep a stale entry for an item that could not be reindexed
            target.remove(item.getName());
            logger.debug("Failed indexing item '{}': {}", item.getName(), e.getMessage());
        } finally {
            embedderLock.readLock().unlock();
        }
    }

    /**
     * Reindexes the indexed items whose documents name the given group as Location or Equipment. The items are found
     * by their group names, as the item registry removes all members from a group before notifying its removal or
     * update.
     */
    private void reindexItemsBelow(String groupName) {
        for (String itemName : List.copyOf(index.keySet())) {
            if (!active) {
                return;
            }
            Item item = itemRegistry.get(itemName);
            if (item == null) {
                index.remove(itemName);
            } else if (hierarchy.isBelow(item, groupName, SemanticHierarchy.MAX_GROUP_DEPTH)) {
                indexSingleItem(itemName);
            }
        }
    }

    /**
     * Indexes items that have become accessible and removes items that have become inaccessible, without
     * re-embedding the unchanged items.
     */
    private void reconcileAccess() {
        for (Item item : itemRegistry.getAll()) {
            if (!active) {
                return;
            }
            if (index.containsKey(item.getName()) != isIndexable(item)) {
                indexSingleItem(item.getName());
            }
        }
    }

    /**
     * Reindexes an item when its synonyms change. For a Location or Equipment group, the items in it are reindexed
     * too. The group's synonyms are part of their words.
     */
    private void onMetadataChanged(Metadata metadata) {
        if (!ItemNames.SYNONYMS_NAMESPACE.equals(metadata.getUID().getNamespace())) {
            return;
        }
        String itemName = metadata.getUID().getItemName();
        // Reloading an items file removes and re-adds the synonyms of every item in it. Reindex each item only once.
        if (pendingSynonymChanges.add(itemName)) {
            dispatchAsync(() -> {
                pendingSynonymChanges.remove(itemName);
                indexSingleItem(itemName);
                Item item = itemRegistry.get(itemName);
                if (item != null && hierarchy.isSemanticGroup(item)) {
                    reindexItemsBelow(itemName);
                }
            });
        }
    }

    private void onTagsChanged() {
        // Custom tags are often added many at once. Rebuild only once for all of them.
        if (tagRebuildPending.compareAndSet(false, true)) {
            dispatchAsync(() -> {
                tagRebuildPending.set(false);
                rebuildIndex();
            });
        }
    }

    private void onItemAccessChanged() {
        // The resolver notifies about every item registry change, so coalesce the notifications of a burst
        if (accessReconciliationPending.compareAndSet(false, true)) {
            dispatchAsync(() -> {
                accessReconciliationPending.set(false);
                reconcileAccess();
            });
        }
    }

    /**
     * Rebuilds the index when the system locale has changed, as the option labels are indexed in that locale. The
     * {@link LocaleProvider} does not notify changes, so this is checked on each search and by the interpreter.
     */
    public void checkLocale() {
        if (!LanguageRegistry.effectiveLocale(localeProvider.getLocale()).equals(indexLocale)
                && localeRebuildPending.compareAndSet(false, true)) {
            dispatchAsync(() -> {
                try {
                    rebuildIndex();
                } finally {
                    localeRebuildPending.set(false);
                }
            });
        }
    }

    private void dispatchAsync(Runnable task) {
        if (!active) {
            return;
        }
        ExecutorService executor = this.indexExecutor;
        if (executor != null) {
            try {
                executor.execute(() -> {
                    if (active) {
                        task.run();
                    }
                });
            } catch (RejectedExecutionException e) {
                // The executor is shut down on deactivation, which may race a registry notification
                logger.debug("Dropping index update as the index executor is shut down");
            }
        } else {
            task.run();
        }
    }

    @Override
    public void added(Item element) {
        dispatchAsync(() -> {
            indexSingleItem(element.getName());
            if (hierarchy.isSemanticGroup(element)) {
                reindexItemsBelow(element.getName());
            }
        });
    }

    @Override
    public void removed(Item element) {
        // Queued like all mutations, so that an indexing task queued before cannot add the item again
        dispatchAsync(() -> {
            index.remove(element.getName());
            if (hierarchy.isSemanticGroup(element)) {
                // The members stay indexed, but their documents must no longer name the removed group
                reindexItemsBelow(element.getName());
            }
        });
    }

    @Override
    public void updated(Item oldElement, Item element) {
        dispatchAsync(() -> {
            indexSingleItem(element.getName());
            // A group that is no longer semantic must be removed from its members' documents as well
            if (hierarchy.isSemanticGroup(oldElement) || hierarchy.isSemanticGroup(element)) {
                reindexItemsBelow(element.getName());
            }
        });
    }

    @Override
    public void allItemsChanged(Collection<String> oldItemNames) {
        dispatchAsync(this::rebuildIndex);
    }
}
