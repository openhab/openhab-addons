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
package org.openhab.persistence.influxdb;

import static org.openhab.persistence.influxdb.internal.InfluxDBConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemFactory;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.ItemUtil;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.core.persistence.HistoricItem;
import org.openhab.core.persistence.ModifiablePersistenceService;
import org.openhab.core.persistence.PersistenceItemInfo;
import org.openhab.core.persistence.PersistenceService;
import org.openhab.core.persistence.QueryablePersistenceService;
import org.openhab.core.persistence.strategy.PersistenceStrategy;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.persistence.influxdb.internal.FilterCriteriaQueryCreator;
import org.openhab.persistence.influxdb.internal.InfluxDBConfiguration;
import org.openhab.persistence.influxdb.internal.InfluxDBHistoricItem;
import org.openhab.persistence.influxdb.internal.InfluxDBMetadataService;
import org.openhab.persistence.influxdb.internal.InfluxDBPersistentItemInfo;
import org.openhab.persistence.influxdb.internal.InfluxDBRepository;
import org.openhab.persistence.influxdb.internal.InfluxDBRepository.WriteResult;
import org.openhab.persistence.influxdb.internal.InfluxDBStateConvertUtils;
import org.openhab.persistence.influxdb.internal.InfluxPoint;
import org.openhab.persistence.influxdb.internal.influx1.InfluxDB1RepositoryImpl;
import org.openhab.persistence.influxdb.internal.influx2.InfluxDB2RepositoryImpl;
import org.openhab.persistence.influxdb.internal.influx3.InfluxDB3RepositoryImpl;
import org.osgi.framework.Constants;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This is the implementation of the InfluxDB {@link PersistenceService}. It
 * persists item values using the <a href="http://influxdb.org">InfluxDB</a> time
 * series database. The states ({@link State}) of an {@link Item} are persisted
 * by default in a time series with names equal to the name of the item.
 *
 * This addon supports 1.X, 2.X and 3.X versions, as these versions are
 * incompatible and use different drivers the specific code for each version is
 * accessed by {@link InfluxDBRepository} and {@link FilterCriteriaQueryCreator}
 * interfaces and specific implementation reside in
 * {@link org.openhab.persistence.influxdb.internal.influx1},
 * {@link org.openhab.persistence.influxdb.internal.influx2} and
 * {@link org.openhab.persistence.influxdb.internal.influx3} packages
 *
 * @author Theo Weiss - Initial contribution, rewrite of
 *         org.openhab.persistence.influxdb
 * @author Joan Pujol Espinar - Addon rewrite refactoring code and adding
 *         support for InfluxDB 2.0. Some tag code is based from not integrated
 *         branch from Dominik Vorreiter
 * @author Cedric Boon - Added support for InfluxDB 3.0
 * @author Holger Friedrich - Stay registered without a valid configuration
 * @author Thomas Leber - Write in batches
 */
@NonNullByDefault
@Component(service = { PersistenceService.class,
        QueryablePersistenceService.class }, configurationPid = "org.openhab.influxdb", //
        property = Constants.SERVICE_PID + "=org.openhab.influxdb")
@ConfigurableService(category = "persistence", label = "InfluxDB Persistence Service", description_uri = InfluxDBPersistenceService.CONFIG_URI)
public class InfluxDBPersistenceService implements ModifiablePersistenceService {
    public static final String SERVICE_NAME = "influxdb";

    private final Logger logger = LoggerFactory.getLogger(InfluxDBPersistenceService.class);

    private static final int COMMIT_INTERVAL = 3; // in s
    // Visible for testing
    static final int MAX_BATCH_SIZE = 1000; // points per write request
    protected static final String CONFIG_URI = "persistence:influxdb";

    // External dependencies
    private final ItemRegistry itemRegistry;
    private final InfluxDBMetadataService influxDBMetadataService;

    private final InfluxDBConfiguration configuration;
    // null if the configuration is invalid
    private final @Nullable InfluxDBRepository influxDBRepository;
    private volatile boolean serviceActivated;

    // storage
    private final @Nullable ScheduledFuture<?> storeJob;
    private final BlockingDeque<InfluxPoint> pointsQueue = new LinkedBlockingDeque<>();
    // the last commit in deactivate() waits for a running one
    private final ReentrantLock commitLock = new ReentrantLock();
    private volatile long nextWriteNanos = System.nanoTime();

    // conversion
    private final Set<ItemFactory> itemFactories = new HashSet<>();
    private Map<String, Class<? extends State>> desiredClasses = new HashMap<>();

    @Activate
    public InfluxDBPersistenceService(final @Reference ItemRegistry itemRegistry,
            final @Reference InfluxDBMetadataService influxDBMetadataService, Map<String, Object> config) {
        this.itemRegistry = itemRegistry;
        this.influxDBMetadataService = influxDBMetadataService;
        this.configuration = new InfluxDBConfiguration(config);
        if (configuration.isValid()) {
            InfluxDBRepository repository = createInfluxDBRepository();
            repository.connect();
            this.influxDBRepository = repository;
            this.storeJob = scheduleStoreJob();
            serviceActivated = true;
            logger.info("InfluxDB persistence service started.");
        } else {
            // InfluxDBConfiguration has already logged why. Failing the activation would make every consumer of the
            // service log an error, so the service stays registered but rejects all operations until a valid
            // configuration re-activates the component.
            this.influxDBRepository = null;
            this.storeJob = null;
        }
    }

    // Visible for testing
    protected InfluxDBRepository createInfluxDBRepository() throws IllegalArgumentException {
        return switch (configuration.getVersion()) {
            case V1 -> new InfluxDB1RepositoryImpl(configuration, influxDBMetadataService);
            case V2 -> new InfluxDB2RepositoryImpl(configuration, influxDBMetadataService);
            case V3 -> new InfluxDB3RepositoryImpl(configuration, influxDBMetadataService);
            default -> throw new IllegalArgumentException("Failed to instantiate repository.");
        };
    }

    // Visible for testing
    protected ScheduledFuture<?> scheduleStoreJob() {
        return ThreadPoolManager.getScheduledPool("org.openhab.influxdb").scheduleWithFixedDelay(this::commit,
                COMMIT_INTERVAL, COMMIT_INTERVAL, TimeUnit.SECONDS);
    }

    /**
     * Disconnect from database when service is deactivated
     */
    @Deactivate
    public void deactivate() {
        serviceActivated = false;

        ScheduledFuture<?> storeJob = this.storeJob;
        InfluxDBRepository repository = influxDBRepository;
        if (storeJob == null || repository == null) {
            return;
        }

        storeJob.cancel(false);
        commit(); // ensure we at least tried to store the data;

        if (!pointsQueue.isEmpty()) {
            logger.warn("InfluxDB failed to finally store {} points.", pointsQueue.size());
        }

        repository.disconnect();
        logger.info("InfluxDB persistence service stopped.");
    }

    @Override
    public String getId() {
        return SERVICE_NAME;
    }

    @Override
    public String getLabel(@Nullable Locale locale) {
        return "InfluxDB";
    }

    @Override
    public Set<PersistenceItemInfo> getItemInfo() throws UnsupportedOperationException {
        InfluxDBRepository repository = connectedRepository();
        if (repository != null) {
            return repository.getStoredItemsCount().entrySet().stream().map(InfluxDBPersistentItemInfo::new)
                    .collect(Collectors.toUnmodifiableSet());
        } else {
            logger.info("getItemInfo ignored, InfluxDB is not connected");
            return Set.of();
        }
    }

    @Override
    public void store(Item item) {
        store(item, null);
    }

    @Override
    public void store(Item item, @Nullable String alias) {
        store(item, ZonedDateTime.now(), item.getState(), alias);
    }

    @Override
    public void store(Item item, ZonedDateTime date, State state) {
        store(item, date, state, null);
    }

    @Override
    public void store(Item item, ZonedDateTime date, State state, @Nullable String alias) {
        if (!serviceActivated) {
            // debug only: without a valid configuration this happens for every item change
            logger.debug("InfluxDB service not ready. Storing {} rejected.", item);
            return;
        }
        convert(item, state, date.toInstant(), alias).thenAccept(point -> {
            if (point == null) {
                logger.trace("Ignoring item {}, conversion to an InfluxDB point failed.", item.getName());
                return;
            }
            if (pointsQueue.offer(point)) {
                logger.trace("Queued {} for item {}", point, item);
            } else {
                logger.warn("Failed to queue {} for item {}", point, item);
            }
        });
    }

    @Override
    public boolean remove(FilterCriteria filter) throws IllegalArgumentException {
        InfluxDBRepository repository = serviceActivated ? connectedRepository() : null;
        if (repository != null) {
            if (filter.getItemName() == null) {
                logger.warn("Item name is missing in filter {} when trying to remove data.", filter);
                return false;
            }
            return repository.remove(filter);
        } else {
            logger.debug("Remove query {} ignored, InfluxDB is not connected.", filter);
            return false;
        }
    }

    @Override
    public Iterable<HistoricItem> query(FilterCriteria filter) {
        return query(filter, null);
    }

    @Override
    public Iterable<HistoricItem> query(FilterCriteria filter, @Nullable String alias) {
        String itemName = filter.getItemName();
        if (itemName == null) {
            logger.warn("Item name is missing in filter {} when querying data.", filter);
            return List.of();
        }
        InfluxDBRepository repository = serviceActivated ? connectedRepository() : null;
        if (repository != null) {
            logger.trace("Query-Filter: {}", filter);

            List<InfluxDBRepository.InfluxRow> results = repository.query(filter, configuration.getRetentionPolicy(),
                    alias);
            return results.stream().map(r -> mapRowToHistoricItem(r, itemName)).collect(Collectors.toList());
        } else {
            logger.debug("Query for persisted data ignored, InfluxDB is not connected");
            return List.of();
        }
    }

    private HistoricItem mapRowToHistoricItem(InfluxDBRepository.InfluxRow row, String itemName) {
        State state = InfluxDBStateConvertUtils.objectToState(row.value(), itemName, itemRegistry);
        return new InfluxDBHistoricItem(row.itemName(), state, row.time());
    }

    @Override
    public List<PersistenceStrategy> getDefaultStrategies() {
        return List.of(PersistenceStrategy.Globals.RESTORE, PersistenceStrategy.Globals.CHANGE);
    }

    /**
     * check connection and try reconnect
     *
     * @return the repository if connected, null otherwise
     */
    private @Nullable InfluxDBRepository connectedRepository() {
        InfluxDBRepository repository = influxDBRepository;
        if (repository == null) {
            return null;
        }
        if (repository.isConnected()) {
            return repository;
        } else if (serviceActivated) {
            logger.debug("Connection lost, trying re-connection");
            return repository.connect() ? repository : null;
        }
        return null;
    }

    // Visible for testing
    void commit() {
        commitLock.lock();
        try {
            writeQueue();
        } finally {
            commitLock.unlock();
        }
    }

    private void writeQueue() {
        // the last commit in deactivate() does not wait for an overloaded server
        if (serviceActivated && System.nanoTime() - nextWriteNanos < 0) {
            return;
        }
        InfluxDBRepository repository = pointsQueue.isEmpty() ? null : connectedRepository();
        if (repository == null) {
            return;
        }
        List<InfluxPoint> points = new ArrayList<>();
        pointsQueue.drainTo(points);
        // Write in bounded batches, the backlog after an outage could exceed the request size limit of the server.
        int batchSize = MAX_BATCH_SIZE;
        int start = 0;
        while (start < points.size()) {
            List<InfluxPoint> batch = points.subList(start, Math.min(start + batchSize, points.size()));
            WriteResult result = repository.write(batch);
            switch (result.outcome()) {
                case SUCCESS -> logger.trace("Wrote {} elements to database", batch.size());
                case RETRY -> {
                    List<InfluxPoint> unwritten = points.subList(start, points.size());
                    logger.warn("Re-queuing {} elements, failed to write batch: {}", unwritten.size(),
                            result.message());
                    requeue(unwritten);
                    Duration retryAfter = result.retryAfter();
                    if (retryAfter == null) {
                        repository.disconnect();
                    } else {
                        // the server is reachable but overloaded, so keep the connection
                        nextWriteNanos = System.nanoTime() + retryAfter.toNanos();
                    }
                    return;
                }
                case TOO_LARGE -> {
                    if (batch.size() > 1) {
                        batchSize = batch.size() / 2;
                        continue;
                    }
                    logger.warn("Dropping an element of {}, it is too large for InfluxDB: {}",
                            batch.get(0).getMeasurementName(), result.message());
                }
                case REJECTED -> logger.warn("InfluxDB rejected a batch of {} elements, not retrying it: {}",
                        batch.size(), result.message());
            }
            start += batch.size();
            batchSize = Math.min(2 * batchSize, MAX_BATCH_SIZE);
        }
    }

    /**
     * Put unwritten points back to the head of the queue. The order matters, InfluxDB keeps the last value written for
     * a timestamp.
     */
    private void requeue(List<InfluxPoint> points) {
        for (int i = points.size() - 1; i >= 0; i--) {
            pointsQueue.addFirst(points.get(i));
        }
    }

    /**
     * Convert incoming data to an {@link InfluxPoint} for further processing. This is needed because storage is
     * asynchronous and the item data may have changed.
     * <p />
     * The method is package-private for testing.
     *
     * @param item the {@link Item} that needs conversion
     * @param storeAlias an (optional) alias for the item
     * @return a {@link CompletableFuture} that contains either <code>null</code> for item states that cannot be
     *         converted or the corresponding {@link InfluxPoint}
     */
    CompletableFuture<@Nullable InfluxPoint> convert(Item item, State state, Instant timeStamp,
            @Nullable String storeAlias) {
        String itemName = item.getName();
        String itemLabel = item.getLabel();
        String category = item.getCategory();
        String itemType = item.getType();

        if (state instanceof UnDefType) {
            return CompletableFuture.completedFuture(null);
        }

        return CompletableFuture.supplyAsync(() -> {
            String alias = storeAlias != null && !storeAlias.isBlank() ? storeAlias : itemName;
            String measurementName = influxDBMetadataService.getMeasurementNameOrDefault(alias);

            if (configuration.isReplaceUnderscore()) {
                measurementName = measurementName.replace('_', '.');
            }

            State storeState = Objects
                    .requireNonNullElse(state.as(desiredClasses.get(ItemUtil.getMainItemType(itemType))), state);
            Object value = InfluxDBStateConvertUtils.stateToObject(storeState);

            InfluxPoint.Builder pointBuilder = InfluxPoint.newBuilder(measurementName).withTime(timeStamp)
                    .withValue(value).withTag(TAG_ITEM_NAME, alias);

            if (configuration.isAddCategoryTag()) {
                String categoryName = Objects.requireNonNullElse(category, "n/a");
                pointBuilder.withTag(TAG_CATEGORY_NAME, categoryName);
            }

            if (configuration.isAddTypeTag()) {
                pointBuilder.withTag(TAG_TYPE_NAME, itemType);
            }

            if (configuration.isAddLabelTag()) {
                String labelName = Objects.requireNonNullElse(itemLabel, "n/a");
                pointBuilder.withTag(TAG_LABEL_NAME, labelName);
            }

            influxDBMetadataService.getMetaData(alias)
                    .ifPresent(metadata -> metadata.getConfiguration().forEach(pointBuilder::withTag));

            return pointBuilder.build();
        });
    }

    @Reference(cardinality = ReferenceCardinality.AT_LEAST_ONE, policy = ReferencePolicy.DYNAMIC)
    public void setItemFactory(ItemFactory itemFactory) {
        itemFactories.add(itemFactory);
        calculateItemTypeClasses();
    }

    public void unsetItemFactory(ItemFactory itemFactory) {
        itemFactories.remove(itemFactory);
        calculateItemTypeClasses();
    }

    private synchronized void calculateItemTypeClasses() {
        Map<String, Class<? extends State>> desiredClasses = new HashMap<>();
        itemFactories.forEach(factory -> {
            for (String itemType : factory.getSupportedItemTypes()) {
                Item item = factory.createItem(itemType, "influxItem");
                if (item != null) {
                    item.getAcceptedCommandTypes().stream()
                            .filter(commandType -> commandType.isAssignableFrom(State.class)).findFirst()
                            .map(commandType -> (Class<? extends State>) commandType.asSubclass(State.class))
                            .ifPresent(desiredClass -> desiredClasses.put(itemType, desiredClass));
                }
            }
        });
        this.desiredClasses = desiredClasses;
    }
}
