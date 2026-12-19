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
package org.openhab.persistence.mvstore.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.h2.mvstore.MVStore;
import org.openhab.core.OpenHAB;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.items.Item;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.core.persistence.HistoricItem;
import org.openhab.core.persistence.PersistedItem;
import org.openhab.core.persistence.PersistenceItemInfo;
import org.openhab.core.persistence.PersistenceService;
import org.openhab.core.persistence.QueryablePersistenceService;
import org.openhab.core.persistence.strategy.PersistenceStrategy;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;

/**
 * Implementation of the H2 MVStore {@link PersistenceService}. Stores only the latest state per item in a single
 * crash-safe copy-on-write file with in-memory coalescing and configurable batched commits.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
@Component(service = { PersistenceService.class,
        QueryablePersistenceService.class }, configurationPid = "org.openhab.mvstore", property = Constants.SERVICE_PID
                + "=org.openhab.mvstore")
@ConfigurableService(category = "persistence", label = "MVStore Persistence Service", description_uri = "persistence:mvstore")
public class MvStorePersistenceService implements QueryablePersistenceService {

    private static final String SERVICE_ID = "mvstore";
    private static final String SERVICE_LABEL = "MVStore";
    private static final String DB_FILE_NAME = "storage.mv.db";
    private static final String ITEM_STORE_MAP = "itemStore";
    private static final int COMPACT_FILL_RATE = 50;
    private static final int COMPACT_MAX_WRITE_BYTES = 64 * 1024;
    private static final int SHUTDOWN_COMPACT_TIME_MS = 200;

    private final Logger logger = LoggerFactory.getLogger(MvStorePersistenceService.class);

    private final Path dbDir;
    private final Path backupDir;

    private final ScheduledExecutorService scheduler = ThreadPoolManager.getScheduledPool(getClass().getSimpleName());
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private final ReentrantLock flushLock = new ReentrantLock();

    private final ConcurrentHashMap<String, MvStoreItem> pendingWrites = new ConcurrentHashMap<>();
    private final AtomicBoolean immediateFlushScheduled = new AtomicBoolean(false);
    private final AtomicLong commitCount = new AtomicLong(0);

    private volatile boolean active;
    private volatile MvStoreConfiguration configuration = new MvStoreConfiguration(
            MvStoreConfiguration.DEFAULT_COMMIT_INTERVAL, MvStoreConfiguration.DEFAULT_COMPRESSION);

    private @Nullable ScheduledFuture<?> scheduledFlushTask;

    private volatile @Nullable MVStore store;
    private volatile @Nullable Map<String, String> map;

    private final Gson mapper = new GsonBuilder().setDateFormat(DateTimeType.DATE_PATTERN_JSON_COMPAT)
            .registerTypeHierarchyAdapter(State.class, new StateTypeAdapter()).create();

    public MvStorePersistenceService() {
        this(Path.of(OpenHAB.getUserDataFolder(), "persistence", "mvstore"));
    }

    MvStorePersistenceService(Path dbDir) {
        this.dbDir = dbDir;
        this.backupDir = dbDir.resolve("backup");
    }

    void activate() {
        activate(null);
    }

    @Activate
    public void activate(@Nullable Map<String, Object> config) {
        lifecycleLock.writeLock().lock();
        try {
            logger.debug("MVStore persistence service is being activated");
            active = false;
            configuration = MvStoreConfiguration.from(config, logger);

            if (!openStore(configuration.compression)) {
                return;
            }

            immediateFlushScheduled.set(false);
            active = true;
            schedulePeriodicFlush();
            logger.debug("MVStore persistence service is now activated (commitInterval={}s, compression={})",
                    configuration.commitInterval, configuration.compression);
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    @Modified
    public void modified(@Nullable Map<String, Object> config) {
        lifecycleLock.writeLock().lock();
        try {
            MvStoreConfiguration oldConfig = configuration;
            MvStoreConfiguration newConfig = MvStoreConfiguration.from(config, logger);
            configuration = newConfig;

            if (!active) {
                return;
            }

            if (oldConfig.compression != newConfig.compression) {
                logger.debug("MVStore compression changed from {} to {}, reopening store", oldConfig.compression,
                        newConfig.compression);
                cancelPeriodicFlush();
                flushInternal();
                closeStore(false);
                if (!openStore(newConfig.compression)) {
                    active = false;
                    return;
                }
            }

            if (oldConfig.commitInterval != newConfig.commitInterval) {
                logger.debug("MVStore commitInterval changed from {}s to {}s", oldConfig.commitInterval,
                        newConfig.commitInterval);
            }
            if (oldConfig.commitInterval != newConfig.commitInterval
                    || oldConfig.compression != newConfig.compression) {
                schedulePeriodicFlush();
                if (newConfig.commitInterval == 0 && !pendingWrites.isEmpty()) {
                    scheduleImmediateFlush();
                }
            }
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    @Deactivate
    public void deactivate() {
        logger.debug("MVStore persistence service deactivated");
        active = false;

        lifecycleLock.writeLock().lock();
        try {
            cancelPeriodicFlush();
            flushInternal();
            pendingWrites.clear();
            immediateFlushScheduled.set(false);
            closeStore(true);
        } finally {
            lifecycleLock.writeLock().unlock();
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
    public Set<PersistenceItemInfo> getItemInfo() {
        lifecycleLock.readLock().lock();
        try {
            Map<String, String> localMap = map;
            if (localMap == null && pendingWrites.isEmpty()) {
                return Set.of();
            }
            Map<String, PersistenceItemInfo> itemsByName = new HashMap<>();
            if (localMap != null) {
                localMap.values().stream().map(this::deserialize).flatMap(Optional::stream)
                        .forEach(item -> itemsByName.put(item.getName(), item));
            }
            for (MvStoreItem pending : pendingWrites.values()) {
                itemsByName.put(pending.getName(), pending.copy());
            }
            return Set.copyOf(itemsByName.values());
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    @Override
    public void store(Item item) {
        store(item, item.getName());
    }

    @Override
    public void store(Item item, @Nullable String alias) {
        lifecycleLock.readLock().lock();
        try {
            if (!active) {
                logger.info("Skipping store of item '{}' because persistence service is not active", item.getName());
                return;
            }
            State state = item.getState();
            if (state instanceof UnDefType) {
                return;
            }

            // PersistenceManager passes SimpleItemConfiguration.alias which can be null
            String localAlias = alias == null ? item.getName() : alias;
            logger.debug("store called for {}", localAlias);

            MvStoreItem mItem = new MvStoreItem();
            mItem.setName(localAlias);
            mItem.setState(state);
            mItem.setLastState(item.getLastState());
            ZonedDateTime lastStateUpdate = item.getLastStateUpdate();
            mItem.setTimestamp(lastStateUpdate != null ? Date.from(lastStateUpdate.toInstant()) : new Date());
            ZonedDateTime lastStateChange = item.getLastStateChange();
            mItem.setLastStateChange(lastStateChange != null ? Date.from(lastStateChange.toInstant()) : null);

            pendingWrites.put(localAlias, mItem);
            if (configuration.commitInterval == 0) {
                scheduleImmediateFlush();
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    @Override
    public Iterable<HistoricItem> query(FilterCriteria filter) {
        String itemName = filter.getItemName();
        if (itemName == null) {
            return List.of();
        }
        lifecycleLock.readLock().lock();
        try {
            MvStoreItem pending = pendingWrites.get(itemName);
            if (pending != null) {
                return List.of(pending.copy());
            }
            Map<String, String> localMap = map;
            if (localMap == null) {
                return List.of();
            }
            String json = localMap.get(itemName);
            if (json == null) {
                return List.of();
            }
            Optional<MvStoreItem> item = deserialize(json);
            return item.isPresent() ? List.of(item.get()) : List.of();
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    @Override
    public @Nullable PersistedItem persistedItem(String itemName, @Nullable String alias) {
        String key = alias != null ? alias : itemName;
        lifecycleLock.readLock().lock();
        try {
            MvStoreItem pending = pendingWrites.get(key);
            if (pending != null) {
                MvStoreItem copy = pending.copy();
                copy.setName(itemName);
                return copy;
            }
            Map<String, String> localMap = map;
            if (localMap == null) {
                return null;
            }
            String json = localMap.get(key);
            if (json == null) {
                return null;
            }
            Optional<MvStoreItem> item = deserialize(json);
            MvStoreItem dbItem = item.orElse(null);
            if (dbItem != null) {
                dbItem.setName(itemName);
            }
            return dbItem;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    @Override
    public List<PersistenceStrategy> getDefaultStrategies() {
        return List.of(PersistenceStrategy.Globals.RESTORE, PersistenceStrategy.Globals.CHANGE);
    }

    long getCommitCount() {
        return commitCount.get();
    }

    MvStoreConfiguration getConfiguration() {
        return configuration;
    }

    private boolean openStore(MvStoreConfiguration.Compression compression) {
        try {
            Files.createDirectories(dbDir);
        } catch (IOException e) {
            logger.warn("Failed to create one or more directories in the path '{}'", dbDir);
            logger.warn("MVStore persistence service activation has failed.");
            return false;
        }

        Path dbPath = dbDir.resolve(DB_FILE_NAME);
        MVStore openedStore = null;
        Map<String, String> openedMap = null;
        try {
            openedStore = buildStore(dbPath, compression);
            openedMap = openedStore.openMap(ITEM_STORE_MAP);
        } catch (RuntimeException e) {
            closeQuietly(openedStore);
            openedStore = null;

            if (Files.exists(dbPath)) {
                logger.warn("The MVStore file '{}' could not be opened: {}. Backing up and creating a new store.",
                        dbPath, e.getMessage());
                if (!backupCorruptedFile(dbPath)) {
                    logger.warn("MVStore persistence service activation has failed.");
                    return false;
                }
                try {
                    openedStore = buildStore(dbPath, compression);
                    openedMap = openedStore.openMap(ITEM_STORE_MAP);
                } catch (RuntimeException retryEx) {
                    closeQuietly(openedStore);
                    logger.warn("Failed to create a new MVStore after backup: {}", retryEx.getMessage());
                    logger.warn("MVStore persistence service activation has failed.");
                    return false;
                }
            } else {
                logger.warn("Failed to create or open MVStore '{}': {}", dbPath, e.getMessage());
                logger.warn("MVStore persistence service activation has failed.");
                return false;
            }
        }

        store = openedStore;
        map = openedMap;
        return true;
    }

    private MVStore buildStore(Path dbPath, MvStoreConfiguration.Compression compression) {
        MVStore.Builder builder = new MVStore.Builder().fileName(dbPath.toAbsolutePath().toString())
                .autoCommitDisabled();
        switch (compression) {
            case LZF -> builder.compress();
            case DEFLATE -> builder.compressHigh();
            case NONE -> {
                // no compression
            }
        }
        MVStore openedStore = builder.open();
        openedStore.setRetentionTime(0);
        return openedStore;
    }

    private boolean backupCorruptedFile(Path dbPath) {
        try {
            Files.createDirectories(backupDir);
            long epochMilli = Instant.now().toEpochMilli();
            Path backupPath = backupDir.resolve(epochMilli + "--" + dbPath.getFileName());
            Files.move(dbPath, backupPath);
            logger.info("Moved incompatible/corrupted MVStore file '{}' to '{}'", dbPath, backupPath);
            return true;
        } catch (IOException ioe) {
            logger.warn("Failed to back up MVStore file '{}': {}", dbPath, ioe.getMessage());
            return false;
        }
    }

    private void closeStore(boolean compact) {
        MVStore localStore = store;
        if (localStore != null) {
            if (compact && commitCount.get() > 0 && !localStore.isClosed()) {
                try {
                    localStore.compactFile(SHUTDOWN_COMPACT_TIME_MS);
                } catch (RuntimeException e) {
                    logger.debug("Failed to compact MVStore during shutdown: {}", e.getMessage());
                }
            }
            closeQuietly(localStore);
            store = null;
            map = null;
        }
    }

    private void closeQuietly(@Nullable MVStore localStore) {
        if (localStore != null && !localStore.isClosed()) {
            try {
                localStore.close();
            } catch (RuntimeException e) {
                logger.debug("Failed to close MVStore: {}", e.getMessage());
            }
        }
    }

    private void cancelPeriodicFlush() {
        ScheduledFuture<?> existing = scheduledFlushTask;
        if (existing != null) {
            existing.cancel(false);
            scheduledFlushTask = null;
        }
    }

    private void schedulePeriodicFlush() {
        cancelPeriodicFlush();
        int interval = configuration.commitInterval;
        if (interval > 0) {
            scheduledFlushTask = scheduler.scheduleWithFixedDelay(this::flush, interval, interval, TimeUnit.SECONDS);
        }
    }

    private void scheduleImmediateFlush() {
        if (immediateFlushScheduled.compareAndSet(false, true)) {
            try {
                scheduler.execute(() -> {
                    immediateFlushScheduled.set(false);
                    flush();
                });
            } catch (RejectedExecutionException e) {
                immediateFlushScheduled.set(false);
                logger.warn("Task submission rejected for MVStore flush: {}", e.getMessage());
            }
        }
    }

    private void flush() {
        lifecycleLock.readLock().lock();
        try {
            flushLock.lock();
            try {
                flushInternal();
            } finally {
                flushLock.unlock();
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * Commits all pending writes in a single MVStore transaction.
     * Must be called while holding either {@code lifecycleLock.writeLock()} or both
     * {@code lifecycleLock.readLock()} and {@code flushLock}.
     */
    private void flushInternal() {
        if (pendingWrites.isEmpty()) {
            return;
        }
        MVStore localStore = store;
        Map<String, String> localMap = map;
        if (localStore == null || localMap == null || localStore.isClosed()) {
            return;
        }

        Map<String, MvStoreItem> batch = new HashMap<>(pendingWrites);
        if (batch.isEmpty()) {
            return;
        }

        Map<String, String> serializedBatch = new HashMap<>(batch.size());
        Map<String, MvStoreItem> committedItems = new HashMap<>(batch.size());
        for (Map.Entry<String, MvStoreItem> entry : batch.entrySet()) {
            String key = entry.getKey();
            MvStoreItem item = entry.getValue();
            try {
                serializedBatch.put(key, serialize(item));
                committedItems.put(key, item);
            } catch (RuntimeException e) {
                logger.warn("Failed to serialize item '{}' with state '{}': {}", key, item.getState(), e.getMessage());
                pendingWrites.remove(key, item);
            }
        }

        if (serializedBatch.isEmpty()) {
            return;
        }

        try {
            for (Map.Entry<String, String> entry : serializedBatch.entrySet()) {
                String key = entry.getKey();
                String json = entry.getValue();
                localMap.put(key, json);
                MvStoreItem item = committedItems.get(key);
                if (item != null) {
                    logger.debug("Stored '{}' with state '{}' as '{}' in MVStore database", key, item.getState(), json);
                }
            }
            localStore.commit();
            commitCount.incrementAndGet();
            for (Map.Entry<String, MvStoreItem> entry : committedItems.entrySet()) {
                pendingWrites.remove(entry.getKey(), entry.getValue());
            }
            if (localStore.getFileStore() != null && localStore.getFileStore().getFillRate() < COMPACT_FILL_RATE) {
                localStore.compact(COMPACT_FILL_RATE, COMPACT_MAX_WRITE_BYTES);
            }
        } catch (RuntimeException e) {
            logger.warn("Failed to commit {} item(s) to MVStore: {}", serializedBatch.size(), e.getMessage());
            try {
                if (!localStore.isClosed()) {
                    localStore.rollback();
                }
            } catch (RuntimeException rollbackEx) {
                logger.warn("Failed to rollback MVStore transaction: {}", rollbackEx.getMessage());
            }
        }
    }

    private String serialize(MvStoreItem item) {
        return mapper.toJson(item);
    }

    private Optional<MvStoreItem> deserialize(String json) {
        MvStoreItem item;
        try {
            item = mapper.fromJson(json, MvStoreItem.class);
        } catch (JsonSyntaxException e) {
            logger.warn("Unable to deserialize item from malformed JSON '{}': {}", json, e.getMessage());
            return Optional.empty();
        }
        State state = item != null ? item.getState() : null;
        if (item == null) {
            logger.warn("Unable to deserialize item: {}", json);
            return Optional.empty();
        } else if (state == null) {
            logger.warn("Unable to deserialize item '{}' with null state from '{}'", item.getName(), json);
            return Optional.empty();
        } else if (logger.isDebugEnabled()) {
            logger.debug("Deserialized '{}' with state '{}' from '{}'", item.getName(), item.getState(), json);
        }

        return Optional.of(item);
    }
}
