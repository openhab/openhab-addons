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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.mapdb.DB;
import org.mapdb.DBMaker;
import org.openhab.core.OpenHAB;
import org.openhab.core.common.ThreadPoolManager;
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
@Component(service = { PersistenceService.class, QueryablePersistenceService.class }, property = Constants.SERVICE_PID
        + "=org.openhab.mapdb")
public class MapDbPersistenceService implements QueryablePersistenceService {

    private static final String SERVICE_ID = "mapdb";
    private static final String SERVICE_LABEL = "MapDB";
    private static final String DB_FILE_NAME = "storage.mapdb";
    private static final long DEACTIVATE_TIMEOUT_MS = 30000; // 30 seconds

    private final Logger logger = LoggerFactory.getLogger(MapDbPersistenceService.class);

    private final Path dbDir;
    private final Path backupDir;

    private final ExecutorService threadPool = ThreadPoolManager.getPool(getClass().getSimpleName());
    private final AtomicInteger pendingTasks = new AtomicInteger(0);
    private volatile boolean active;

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

    @Activate
    public void activate() {
        logger.debug("MapDB persistence service is being activated");
        active = false;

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
        active = true;
        logger.debug("MapDB persistence service is now activated");
    }

    @Deactivate
    public void deactivate() {
        logger.debug("MapDB persistence service deactivated");
        active = false;
        long deadline = System.currentTimeMillis() + DEACTIVATE_TIMEOUT_MS;
        while (pendingTasks.get() > 0 && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.warn("Interrupted while waiting for MapDB persistence tasks to finish.");
                break;
            }
        }
        if (pendingTasks.get() > 0) {
            logger.warn("Timed out waiting for MapDB persistence tasks; {} tasks still pending.", pendingTasks.get());
        }
        DB localDb = db;
        if (localDb != null) {
            localDb.close();
            db = null;
            map = null;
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
        Map<String, String> localMap = map;
        if (localMap == null) {
            return Set.of();
        }
        return localMap.values().stream().map(this::deserialize).flatMap(Optional::stream)
                .collect(Collectors.<PersistenceItemInfo> toUnmodifiableSet());
    }

    @Override
    public void store(Item item) {
        store(item, item.getName());
    }

    @Override
    public void store(Item item, @Nullable String alias) {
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
        pendingTasks.incrementAndGet();
        try {
            threadPool.submit(() -> {
                try {
                    DB localDb = db;
                    Map<String, String> localMap = map;
                    if (localDb == null || localMap == null) {
                        return;
                    }
                    String json = serialize(mItem);
                    localMap.put(localAlias, json);
                    localDb.commit();
                    logger.debug("Stored '{}' with state '{}' as '{}' in MapDB database", localAlias, state, json);
                } finally {
                    pendingTasks.decrementAndGet();
                }

            });
        } catch (RejectedExecutionException e) {
            logger.warn("Task submission rejected for item '{}': {}", localAlias, e.getMessage());
            pendingTasks.decrementAndGet();
        }
    }

    @Override
    public Iterable<HistoricItem> query(FilterCriteria filter) {
        String itemName = filter.getItemName();
        if (itemName == null) {
            return List.of();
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
    }

    @Override
    public @Nullable PersistedItem persistedItem(String itemName, @Nullable String alias) {
        Map<String, String> localMap = map;
        if (localMap == null) {
            return null;
        }
        String json = localMap.get(alias != null ? alias : itemName);
        if (json == null) {
            return null;
        }
        Optional<MapDbItem> item = deserialize(json);
        MapDbItem dbItem = item.orElse(null);
        if (dbItem != null) {
            dbItem.setName(itemName);
        }
        return dbItem;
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
