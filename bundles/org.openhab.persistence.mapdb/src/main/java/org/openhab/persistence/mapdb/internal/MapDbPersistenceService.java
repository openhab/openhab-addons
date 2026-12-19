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
package org.openhab.persistence.mapdb.internal;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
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
import org.mapdb.DB;
import org.mapdb.DBMaker;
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
 * This is the implementation of the MapDB {@link PersistenceService}. To learn more about MapDB please visit their
 * <a href="http://www.mapdb.org/">website</a>.
 *
 * @author Jens Viebig - Initial contribution
 * @author Martin Kühl - Port to 3.x
 */
@NonNullByDefault
@Component(service = { PersistenceService.class,
        QueryablePersistenceService.class }, configurationPid = "org.openhab.mapdb", property = Constants.SERVICE_PID
                + "=org.openhab.mapdb")
@ConfigurableService(category = "persistence", label = "MapDB Persistence Service", description_uri = "persistence:mapdb")
public class MapDbPersistenceService implements QueryablePersistenceService {

    private static final String SERVICE_ID = "mapdb";
    private static final String SERVICE_LABEL = "MapDB";
    private static final String DB_FILE_NAME = "storage.mapdb";
    private static final String CONFIG_COMMIT_INTERVAL = "commitInterval";
    private static final int DEFAULT_COMMIT_INTERVAL = 0;

    private final Logger logger = LoggerFactory.getLogger(MapDbPersistenceService.class);

    private final Path dbDir;
    private final Path backupDir;

    private final ScheduledExecutorService scheduler = ThreadPoolManager.getScheduledPool(getClass().getSimpleName());
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();
    private final ReentrantLock flushLock = new ReentrantLock();

    private final ConcurrentHashMap<String, MapDbItem> pendingWrites = new ConcurrentHashMap<>();
    private final AtomicBoolean immediateFlushScheduled = new AtomicBoolean(false);
    private final AtomicLong commitCount = new AtomicLong(0);

    private volatile boolean active;
    private volatile int commitInterval = DEFAULT_COMMIT_INTERVAL;

    private @Nullable ScheduledFuture<?> scheduledFlushTask;

    /**
     * holds the local instance of the MapDB database
     */
    private volatile @Nullable DB db;
    private volatile @Nullable Map<String, String> map;

    private final Gson mapper = new GsonBuilder().setDateFormat(DateTimeType.DATE_PATTERN_JSON_COMPAT)
            .registerTypeHierarchyAdapter(State.class, new StateTypeAdapter()).create();

    public MapDbPersistenceService() {
        this(Path.of(OpenHAB.getUserDataFolder(), "persistence", "mapdb"));
    }

    /**
     * Constructor allowing a custom database directory (intended for testing).
     */
    public MapDbPersistenceService(Path dbDir) {
        this.dbDir = dbDir;
        this.backupDir = dbDir.resolve("backup");
    }

    public void activate() {
        activate(null);
    }

    @Activate
    public void activate(@Nullable Map<String, Object> config) {
        lifecycleLock.writeLock().lock();
        try {
            logger.debug("MapDB persistence service is being activated");
            active = false;
            commitInterval = parseCommitInterval(config);

            try {
                Files.createDirectories(dbDir);
            } catch (IOException e) {
                logger.warn("Failed to create one or more directories in the path '{}'", dbDir);
                logger.warn("MapDB persistence service activation has failed.");
                return;
            }

            File dbFile = dbDir.resolve(DB_FILE_NAME).toFile();
            DB openedDb = null;
            Map<String, String> openedMap = null;
            try {
                openedDb = DBMaker.newFileDB(dbFile).closeOnJvmShutdown().make();
                openedMap = openedDb.createTreeMap("itemStore").makeOrGet();
            } catch (RuntimeException re) {
                closeQuietly(openedDb);
                openedDb = null;
                Throwable cause = re.getCause();
                if (cause instanceof ClassNotFoundException cnf) {
                    logger.warn(
                            "The MapDB in {} is incompatible with openHAB {}: {}. A new and empty MapDB will be used instead.",
                            dbFile, OpenHAB.getVersion(), cnf.getMessage());

                    try {
                        Files.createDirectories(backupDir);
                    } catch (IOException ioe) {
                        logger.warn("Failed to create one or more directories in the path '{}'", backupDir);
                        logger.warn("MapDB persistence service activation has failed.");
                        return;
                    }

                    try (DirectoryStream<Path> stream = Files.newDirectoryStream(dbDir)) {
                        long epochMilli = Instant.now().toEpochMilli();
                        for (Path path : stream) {
                            if (!Files.isDirectory(path)) {
                                Path newPath = backupDir.resolve(epochMilli + "--" + path.getFileName());
                                Files.move(path, newPath);
                                logger.info("Moved incompatible MapDB file '{}' to '{}'", path, newPath);
                            }
                        }
                    } catch (IOException ioe) {
                        logger.warn("Failed to read files from '{}': {}", dbDir, ioe.getMessage());
                        logger.warn("MapDB persistence service activation has failed.");
                        return;
                    }

                    try {
                        openedDb = DBMaker.newFileDB(dbFile).closeOnJvmShutdown().make();
                        openedMap = openedDb.createTreeMap("itemStore").makeOrGet();
                    } catch (RuntimeException retryEx) {
                        closeQuietly(openedDb);
                        logger.warn("Failed to create a new MapDB after backup: {}", retryEx.getMessage());
                        logger.warn("MapDB persistence service activation has failed.");
                        return;
                    }
                } else {
                    logger.warn("Failed to create or open the MapDB: {}", re.getMessage());
                    logger.warn("MapDB persistence service activation has failed.");
                    return;
                }
            }

            db = openedDb;
            map = openedMap;
            immediateFlushScheduled.set(false);
            active = true;
            schedulePeriodicFlush();
            logger.debug("MapDB persistence service is now activated (commitInterval={}s)", commitInterval);
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    @Modified
    public void modified(@Nullable Map<String, Object> config) {
        lifecycleLock.writeLock().lock();
        try {
            int newInterval = parseCommitInterval(config);
            if (newInterval != commitInterval) {
                logger.debug("MapDB commitInterval changed from {}s to {}s", commitInterval, newInterval);
                commitInterval = newInterval;
                if (active) {
                    schedulePeriodicFlush();
                    if (commitInterval == 0 && !pendingWrites.isEmpty()) {
                        scheduleImmediateFlush();
                    }
                }
            }
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    @Deactivate
    public void deactivate() {
        logger.debug("MapDB persistence service deactivated");
        active = false;

        lifecycleLock.writeLock().lock();
        try {
            ScheduledFuture<?> flushTask = scheduledFlushTask;
            if (flushTask != null) {
                flushTask.cancel(false);
                scheduledFlushTask = null;
            }

            flushInternal();
            pendingWrites.clear();
            immediateFlushScheduled.set(false);

            DB localDb = db;
            if (localDb != null) {
                localDb.close();
                db = null;
                map = null;
            }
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
            for (MapDbItem pending : pendingWrites.values()) {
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
            if (item.getState() instanceof UnDefType) {
                return;
            }

            // PersistenceManager passes SimpleItemConfiguration.alias which can be null
            String localAlias = alias == null ? item.getName() : alias;
            logger.debug("store called for {}", localAlias);

            State state = item.getState();
            MapDbItem mItem = new MapDbItem();
            mItem.setName(localAlias);
            mItem.setState(state);
            mItem.setLastState(item.getLastState());
            ZonedDateTime lastStateUpdate = item.getLastStateUpdate();
            mItem.setTimestamp(lastStateUpdate != null ? Date.from(lastStateUpdate.toInstant()) : new Date());
            ZonedDateTime lastStateChange = item.getLastStateChange();
            mItem.setLastStateChange(lastStateChange != null ? Date.from(lastStateChange.toInstant()) : null);

            pendingWrites.put(localAlias, mItem);
            if (commitInterval == 0) {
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
            MapDbItem pending = pendingWrites.get(itemName);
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
            Optional<MapDbItem> item = deserialize(json);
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
            MapDbItem pending = pendingWrites.get(key);
            if (pending != null) {
                MapDbItem copy = pending.copy();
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
            Optional<MapDbItem> item = deserialize(json);
            MapDbItem dbItem = item.orElse(null);
            if (dbItem != null) {
                dbItem.setName(itemName);
            }
            return dbItem;
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    /**
     * Returns the number of completed MapDB commits (intended for testing).
     */
    public long getCommitCount() {
        return commitCount.get();
    }

    private void schedulePeriodicFlush() {
        ScheduledFuture<?> existing = scheduledFlushTask;
        if (existing != null) {
            existing.cancel(false);
            scheduledFlushTask = null;
        }
        int interval = commitInterval;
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
                logger.warn("Task submission rejected for MapDB flush: {}", e.getMessage());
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
     * Commits all pending writes in a single MapDB transaction.
     * Must be called while holding either {@code lifecycleLock.writeLock()} or both
     * {@code lifecycleLock.readLock()} and {@code flushLock}.
     */
    private void flushInternal() {
        if (pendingWrites.isEmpty()) {
            return;
        }
        DB localDb = db;
        Map<String, String> localMap = map;
        if (localDb == null || localMap == null || localDb.isClosed()) {
            return;
        }

        Map<String, MapDbItem> batch = new HashMap<>(pendingWrites);
        if (batch.isEmpty()) {
            return;
        }

        Map<String, String> serializedBatch = new HashMap<>(batch.size());
        Map<String, MapDbItem> committedItems = new HashMap<>(batch.size());
        for (Map.Entry<String, MapDbItem> entry : batch.entrySet()) {
            String key = entry.getKey();
            MapDbItem item = entry.getValue();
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
                MapDbItem item = committedItems.get(key);
                if (item != null) {
                    logger.debug("Stored '{}' with state '{}' as '{}' in MapDB database", key, item.getState(), json);
                }
            }
            localDb.commit();
            commitCount.incrementAndGet();
            for (Map.Entry<String, MapDbItem> entry : committedItems.entrySet()) {
                pendingWrites.remove(entry.getKey(), entry.getValue());
            }
        } catch (RuntimeException e) {
            logger.warn("Failed to commit {} item(s) to MapDB: {}", serializedBatch.size(), e.getMessage());
            try {
                if (!localDb.isClosed()) {
                    localDb.rollback();
                }
            } catch (RuntimeException rollbackEx) {
                logger.warn("Failed to rollback MapDB transaction: {}", rollbackEx.getMessage());
            }
        }
    }

    private void closeQuietly(@Nullable DB database) {
        if (database != null && !database.isClosed()) {
            try {
                database.close();
            } catch (RuntimeException e) {
                logger.debug("Failed to close MapDB during error recovery: {}", e.getMessage());
            }
        }
    }

    private int parseCommitInterval(@Nullable Map<String, Object> config) {
        if (config == null) {
            return DEFAULT_COMMIT_INTERVAL;
        }
        Object raw = config.get(CONFIG_COMMIT_INTERVAL);
        if (raw == null) {
            return DEFAULT_COMMIT_INTERVAL;
        }
        int parsed;
        if (raw instanceof Number number) {
            parsed = number.intValue();
        } else {
            try {
                parsed = Integer.parseInt(raw.toString().trim());
            } catch (NumberFormatException e) {
                logger.warn("Invalid {} value '{}', falling back to default {}", CONFIG_COMMIT_INTERVAL, raw,
                        DEFAULT_COMMIT_INTERVAL);
                return DEFAULT_COMMIT_INTERVAL;
            }
        }
        if (parsed < 0) {
            logger.warn("Negative {} value '{}', clamping to 0", CONFIG_COMMIT_INTERVAL, parsed);
            return 0;
        }
        return parsed;
    }

    private String serialize(MapDbItem item) {
        return mapper.toJson(item);
    }

    private Optional<MapDbItem> deserialize(String json) {
        MapDbItem item;
        try {
            item = mapper.fromJson(json, MapDbItem.class);
        } catch (JsonSyntaxException e) {
            logger.warn("Unable to deserialize item from malformed JSON '{}': {}", json, e.getMessage());
            return Optional.empty();
        }
        State state = item != null ? item.getState() : null;
        if (item == null) {
            logger.warn("Unable to deserialize item: {}", json);
            return Optional.empty();
        } else if (state == null) {
            // fromJson can return null state field if invalid (see StateTypeAdapter), contradicting @NonNull annotation
            // for field.
            logger.warn("Unable to deserialize item '{}' with null state from '{}'", item.getName(), json);
            return Optional.empty();
        } else if (logger.isDebugEnabled()) {
            logger.debug("Deserialized '{}' with state '{}' from '{}'", item.getName(), item.getState(), json);
        }

        return Optional.of(item);
    }

    @Override
    public List<PersistenceStrategy> getDefaultStrategies() {
        return List.of(PersistenceStrategy.Globals.RESTORE, PersistenceStrategy.Globals.CHANGE);
    }
}
