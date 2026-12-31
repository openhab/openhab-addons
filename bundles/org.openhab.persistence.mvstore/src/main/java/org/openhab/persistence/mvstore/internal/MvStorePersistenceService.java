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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.h2.mvstore.DataUtils;
import org.h2.mvstore.MVStore;
import org.h2.mvstore.MVStoreException;
import org.openhab.core.OpenHAB;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.items.Item;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.core.persistence.FilterCriteria.Operator;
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
    private static final String DATE_FORMAT_ISO_MILLIS = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX";
    private static final int COMPACT_FILL_RATE = 50;
    private static final int COMPACT_MAX_WRITE_BYTES = 64 * 1024;
    private static final int SHUTDOWN_COMPACT_TIME_MS = 200;
    private static final long INITIAL_RETRY_DELAY_SECONDS = 5;
    private static final long MAX_RETRY_DELAY_SECONDS = 60;

    private enum FlushOutcome {
        OK,
        FAILED,
        STORE_CLOSED
    }

    private final Logger logger = LoggerFactory.getLogger(MvStorePersistenceService.class);

    private final Path dbDir;
    private final Path backupDir;

    private final ScheduledExecutorService scheduler = ThreadPoolManager.getScheduledPool(getClass().getSimpleName());
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private final ReentrantLock flushLock = new ReentrantLock();

    private final ConcurrentHashMap<String, MvStoreItem> pendingWrites = new ConcurrentHashMap<>();
    private final AtomicBoolean immediateFlushScheduled = new AtomicBoolean(false);
    private final AtomicBoolean retryFlushScheduled = new AtomicBoolean(false);
    private final AtomicInteger consecutiveFlushFailures = new AtomicInteger(0);
    private final AtomicLong commitCount = new AtomicLong(0);

    private volatile boolean active;
    private volatile MvStoreConfiguration configuration = new MvStoreConfiguration(
            MvStoreConfiguration.DEFAULT_COMMIT_INTERVAL, MvStoreConfiguration.DEFAULT_COMPRESSION);

    private @Nullable ScheduledFuture<?> scheduledFlushTask;
    private final AtomicReference<@Nullable ScheduledFuture<?>> retryFlushTask = new AtomicReference<>();

    private volatile @Nullable MVStore store;
    private volatile @Nullable Map<String, String> map;

    private final Gson mapper = new GsonBuilder().setDateFormat(DATE_FORMAT_ISO_MILLIS)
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
            retryFlushScheduled.set(false);
            consecutiveFlushFailures.set(0);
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
                cancelRetryFlush();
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
            cancelRetryFlush();
            FlushOutcome outcome = flushInternal();
            if (outcome == FlushOutcome.STORE_CLOSED) {
                outcome = reopenStoreAndFlush();
            }
            if (outcome != FlushOutcome.OK && !pendingWrites.isEmpty()) {
                logger.warn("Discarding {} pending item state(s) on shutdown because MVStore flush failed",
                        pendingWrites.size());
            }
            pendingWrites.clear();
            immediateFlushScheduled.set(false);
            retryFlushScheduled.set(false);
            consecutiveFlushFailures.set(0);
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
            flushLock.lock();
            try {
                MVStore localStore = store;
                Map<String, String> localMap = map;
                boolean storeOpen = localStore != null && localMap != null && !localStore.isClosed();
                if (!storeOpen && pendingWrites.isEmpty()) {
                    return Set.of();
                }
                Map<String, PersistenceItemInfo> itemsByName = new HashMap<>();
                if (storeOpen && localStore != null && localMap != null) {
                    try {
                        localMap.values().stream().map(this::deserialize).flatMap(Optional::stream)
                                .forEach(item -> itemsByName.put(item.getName(), item));
                    } catch (MVStoreException e) {
                        if (isStoreClosedException(e, localStore)) {
                            logger.debug("Skipping MVStore read in getItemInfo because store is closed: {}",
                                    e.getMessage());
                        } else {
                            throw e;
                        }
                    }
                }
                for (MvStoreItem pending : pendingWrites.values()) {
                    itemsByName.put(pending.getName(), pending.copy());
                }
                return Set.copyOf(itemsByName.values());
            } finally {
                flushLock.unlock();
            }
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
                logger.debug("Skipping store of item '{}' because persistence service is not active", item.getName());
                return;
            }
            // PersistenceManager passes SimpleItemConfiguration.alias which can be null
            String localAlias = alias == null ? item.getName() : alias;

            AtomicBoolean stored = new AtomicBoolean(false);
            pendingWrites.compute(localAlias, (key, existing) -> {
                State state = item.getState();
                if (state instanceof UnDefType) {
                    return existing;
                }
                logger.debug("store called for {}", key);

                MvStoreItem mItem = new MvStoreItem();
                mItem.setName(key);
                mItem.setState(state);
                mItem.setLastState(item.getLastState());
                ZonedDateTime lastStateUpdate = item.getLastStateUpdate();
                mItem.setTimestamp(lastStateUpdate != null ? Date.from(lastStateUpdate.toInstant()) : new Date());
                ZonedDateTime lastStateChange = item.getLastStateChange();
                mItem.setLastStateChange(lastStateChange != null ? Date.from(lastStateChange.toInstant()) : null);
                stored.set(true);
                return mItem;
            });

            if (stored.get() && configuration.commitInterval == 0) {
                scheduleImmediateFlush();
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    @Override
    public Iterable<HistoricItem> query(FilterCriteria filter) {
        String itemName = filter.getItemName();
        if (itemName == null || filter.getPageNumber() > 0 || filter.getPageSize() <= 0) {
            return List.of();
        }
        lifecycleLock.readLock().lock();
        try {
            MvStoreItem candidate;
            MvStoreItem pending = pendingWrites.get(itemName);
            if (pending != null) {
                candidate = pending.copy();
            } else {
                String json = readFromStore(itemName);
                if (json == null) {
                    return List.of();
                }
                candidate = deserialize(json).orElse(null);
            }
            if (candidate == null || !matchesFilter(candidate, filter)) {
                return List.of();
            }
            return List.of(candidate);
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    private static boolean matchesFilter(MvStoreItem item, FilterCriteria filter) {
        Instant itemInstant = item.getTimestamp().toInstant();
        ZonedDateTime beginDate = filter.getBeginDate();
        if (beginDate != null && itemInstant.isBefore(beginDate.toInstant())) {
            return false;
        }
        ZonedDateTime endDate = filter.getEndDate();
        if (endDate != null && itemInstant.isAfter(endDate.toInstant())) {
            return false;
        }
        State filterState = filter.getState();
        if (filterState != null) {
            return matchesState(item.getState(), filterState, filter.getOperator());
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static boolean matchesState(State itemState, State filterState, Operator operator) {
        return switch (operator) {
            case EQ -> itemState.equals(filterState);
            case NEQ -> !itemState.equals(filterState);
            case GT, GTE, LT, LTE -> {
                if (itemState instanceof Comparable comparable) {
                    try {
                        int cmp = comparable.compareTo(filterState);
                        yield switch (operator) {
                            case GT -> cmp > 0;
                            case GTE -> cmp >= 0;
                            case LT -> cmp < 0;
                            case LTE -> cmp <= 0;
                            default -> false;
                        };
                    } catch (ClassCastException | IllegalArgumentException e) {
                        yield false;
                    }
                }
                yield false;
            }
        };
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
            String json = readFromStore(key);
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

    private @Nullable String readFromStore(String key) {
        MVStore localStore = store;
        Map<String, String> localMap = map;
        if (localStore == null || localMap == null || localStore.isClosed()) {
            return null;
        }
        try {
            return localMap.get(key);
        } catch (MVStoreException e) {
            if (isStoreClosedException(e, localStore)) {
                logger.debug("Skipping MVStore read for '{}' because store is closed: {}", key, e.getMessage());
                return null;
            }
            throw e;
        }
    }

    private static boolean isStoreClosedException(MVStoreException e, MVStore localStore) {
        return e.getErrorCode() == DataUtils.ERROR_CLOSED || localStore.isClosed();
    }

    @Override
    public List<PersistenceStrategy> getSuggestedStrategies() {
        return List.of(PersistenceStrategy.Globals.RESTORE, PersistenceStrategy.Globals.CHANGE);
    }

    long getCommitCount() {
        return commitCount.get();
    }

    MvStoreConfiguration getConfiguration() {
        return configuration;
    }

    @Nullable
    MVStore getStoreForTest() {
        return store;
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

            if (Files.exists(dbPath) && isUnsupportedFormatException(e)) {
                logger.warn(
                        "The MVStore file '{}' uses an unsupported store format: {}. Please back up or remove the file to create a new store.",
                        dbPath, e.getMessage());
                logger.warn("MVStore persistence service activation has failed.");
                return false;
            } else if (Files.exists(dbPath) && isCorruptedStoreException(e, dbPath)) {
                logger.warn("The MVStore file '{}' appears corrupted: {}. Backing up and creating a new store.", dbPath,
                        e.getMessage());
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

    private static boolean isUnsupportedFormatException(Throwable e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof MVStoreException mvEx) {
                return mvEx.getErrorCode() == DataUtils.ERROR_UNSUPPORTED_FORMAT;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean isCorruptedStoreException(Throwable e, Path dbPath) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof MVStoreException mvEx) {
                int code = mvEx.getErrorCode();
                if (code == DataUtils.ERROR_FILE_CORRUPT || code == DataUtils.ERROR_CHUNK_NOT_FOUND
                        || code == DataUtils.ERROR_BLOCK_NOT_FOUND || code == DataUtils.ERROR_TRANSACTION_CORRUPT) {
                    return true;
                }
                if (code == DataUtils.ERROR_READING_FAILED) {
                    try {
                        // A readable file shorter than MVStore's 8 KiB dual header is truncated/corrupt.
                        return Files.size(dbPath) < 8192;
                    } catch (IOException ignored) {
                        return false;
                    }
                }
                return false;
            }
            current = current.getCause();
        }
        return false;
    }

    private MVStore buildStore(Path dbPath, MvStoreConfiguration.Compression compression) {
        MVStore.Builder builder = new MVStore.Builder().fileName(dbPath.toAbsolutePath().toString())
                .autoCommitDisabled().autoCommitBufferSize(0);
        switch (compression) {
            case LZF -> builder.compress();
            case DEFLATE -> builder.compressHigh();
            case NONE -> {
                // no compression
            }
        }
        return builder.open();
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
                    localStore.sync();
                    localStore.close(SHUTDOWN_COMPACT_TIME_MS);
                } catch (RuntimeException e) {
                    logger.debug("Failed to compact MVStore during shutdown: {}", e.getMessage());
                    closeQuietly(localStore);
                }
            } else {
                closeQuietly(localStore);
            }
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

    private void cancelRetryFlush() {
        ScheduledFuture<?> existing = retryFlushTask.getAndSet(null);
        if (existing != null) {
            existing.cancel(false);
        }
    }

    private void scheduleRetryFlush() {
        lifecycleLock.readLock().lock();
        try {
            if (!active || pendingWrites.isEmpty()) {
                return;
            }
            if (retryFlushScheduled.compareAndSet(false, true)) {
                int failures = consecutiveFlushFailures.incrementAndGet();
                long shift = Math.min(failures - 1, 4);
                long delaySeconds = Math.min(MAX_RETRY_DELAY_SECONDS, INITIAL_RETRY_DELAY_SECONDS << shift);
                try {
                    ScheduledFuture<?> task = scheduler.schedule(() -> {
                        retryFlushScheduled.set(false);
                        flush();
                    }, delaySeconds, TimeUnit.SECONDS);
                    ScheduledFuture<?> previous = retryFlushTask.getAndSet(task);
                    if (previous != null) {
                        previous.cancel(false);
                    }
                    logger.debug("Scheduled MVStore flush retry in {}s (failure #{})", delaySeconds, failures);
                } catch (RejectedExecutionException e) {
                    retryFlushScheduled.set(false);
                    logger.warn("Task submission rejected for MVStore retry flush: {}", e.getMessage());
                }
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    private void flush() {
        FlushOutcome outcome;
        lifecycleLock.readLock().lock();
        try {
            flushLock.lock();
            try {
                outcome = flushInternal();
            } finally {
                flushLock.unlock();
            }
        } finally {
            lifecycleLock.readLock().unlock();
        }

        if (outcome == FlushOutcome.STORE_CLOSED && active) {
            outcome = recoverClosedStoreAndFlush();
        }

        if (outcome == FlushOutcome.OK) {
            consecutiveFlushFailures.set(0);
        } else if (active && !pendingWrites.isEmpty()) {
            scheduleRetryFlush();
        }
    }

    private FlushOutcome recoverClosedStoreAndFlush() {
        lifecycleLock.writeLock().lock();
        try {
            if (!active) {
                return FlushOutcome.OK;
            }
            return reopenStoreAndFlush();
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    /**
     * Reopens a closed MVStore and flushes pending writes.
     * Must be called while holding {@code lifecycleLock.writeLock()}.
     */
    private FlushOutcome reopenStoreAndFlush() {
        MVStore localStore = store;
        if (localStore == null || localStore.isClosed()) {
            logger.warn("MVStore was closed unexpectedly; attempting to reopen store");
            closeStore(false);
            if (!openStore(configuration.compression)) {
                return FlushOutcome.FAILED;
            }
        }
        return flushInternal();
    }

    /**
     * Commits all pending writes in a single MVStore transaction.
     * Must be called while holding either {@code lifecycleLock.writeLock()} or both
     * {@code lifecycleLock.readLock()} and {@code flushLock}.
     */
    private FlushOutcome flushInternal() {
        if (pendingWrites.isEmpty()) {
            return FlushOutcome.OK;
        }
        MVStore localStore = store;
        Map<String, String> localMap = map;
        if (localStore == null || localMap == null || localStore.isClosed()) {
            return FlushOutcome.STORE_CLOSED;
        }

        Map<String, MvStoreItem> batch = new HashMap<>(pendingWrites);
        if (batch.isEmpty()) {
            return FlushOutcome.OK;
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
            return FlushOutcome.OK;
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
        } catch (RuntimeException e) {
            logger.warn("Failed to commit {} item(s) to MVStore: {}", serializedBatch.size(), e.getMessage());
            try {
                if (!localStore.isClosed()) {
                    localStore.rollback();
                }
            } catch (RuntimeException rollbackEx) {
                logger.warn("Failed to rollback MVStore transaction: {}", rollbackEx.getMessage());
            }
            return localStore.isClosed() ? FlushOutcome.STORE_CLOSED : FlushOutcome.FAILED;
        }

        try {
            if (!localStore.isClosed()) {
                localStore.compact(COMPACT_FILL_RATE, COMPACT_MAX_WRITE_BYTES);
            }
        } catch (RuntimeException compactEx) {
            logger.debug("Failed to compact MVStore after commit: {}", compactEx.getMessage());
        }
        return FlushOutcome.OK;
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
        if (item == null) {
            logger.warn("Unable to deserialize item: {}", json);
            return Optional.empty();
        }
        if (!item.isValid()) {
            logger.warn("Unable to deserialize incomplete item record from '{}'", json);
            return Optional.empty();
        }
        if (logger.isDebugEnabled()) {
            logger.debug("Deserialized '{}' with state '{}' from '{}'", item.getName(), item.getState(), json);
        }
        return Optional.of(item);
    }
}
