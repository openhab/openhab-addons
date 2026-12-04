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
package org.openhab.persistence.victoriametrics;

import static org.openhab.persistence.victoriametrics.internal.VictoriaMetricsConstants.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.ConfigurableService;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.items.GroupItem;
import org.openhab.core.items.Item;
import org.openhab.core.items.ItemRegistry;
import org.openhab.core.items.Metadata;
import org.openhab.core.library.items.NumberItem;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.persistence.FilterCriteria;
import org.openhab.core.persistence.HistoricItem;
import org.openhab.core.persistence.ModifiablePersistenceService;
import org.openhab.core.persistence.PersistenceItemInfo;
import org.openhab.core.persistence.PersistenceService;
import org.openhab.core.persistence.QueryablePersistenceService;
import org.openhab.core.persistence.strategy.PersistenceStrategy;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsConfiguration;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsHistoricItem;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsMetadataService;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsMetricNameResolver;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsPersistentItemInfo;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsPoint;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsPointQueue;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsPointQueue.OverflowStrategy;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsRepository;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsStateConvertUtils;
import org.openhab.persistence.victoriametrics.internal.VictoriaMetricsStringStateLimiter;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This is the implementation of the VictoriaMetrics {@link PersistenceService}. It persists item values using the
 * <a href="https://victoriametrics.com">VictoriaMetrics</a> time series database. The states ({@link State}) of an
 * {@link Item} are persisted by default in a time series with names equal to the name of the item and the label
 * {@code item} set to the item name.
 *
 * @author Franz - Initial contribution
 * @author Joan Pujol Espinar - Original InfluxDB implementation
 * @author Michael Weger - Use Jetty, fix query with alias, store numeric states, components and string states, flush
 *         pending states on deactivation within a deadline, bound the queue, protect internal labels, convert filter
 *         and stored units, defer string states of items whose stored states cannot be read, store states with a
 *         timestamp
 */
@NonNullByDefault
// the services are registered on activation, see registerService
@Component(service = {}, configurationPid = "org.openhab.victoriametrics", //
        property = Constants.SERVICE_PID + "=org.openhab.victoriametrics")
@ConfigurableService(category = "persistence", label = "VictoriaMetrics Persistence Service", description_uri = VictoriaMetricsPersistenceService.CONFIG_URI)
public class VictoriaMetricsPersistenceService implements QueryablePersistenceService {
    public static final String SERVICE_NAME = "victoriametrics";

    private final Logger logger = LoggerFactory.getLogger(VictoriaMetricsPersistenceService.class);

    private static final int COMMIT_INTERVAL = 3; // in s
    // one deadline for writing the pending states on deactivation, long enough for one complete request
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(30);
    // aborted requests fail at once, this only bounds the wait for the commit to return after the abort
    private static final Duration ABORT_TIMEOUT = Duration.ofSeconds(5);
    // default -maxLabelValueLen of VictoriaMetrics
    private static final int MAX_STRING_STATE_BYTES = 4096;
    // limits the size of a single import request, e.g. when writing the backlog after an outage
    private static final int MAX_BATCH_SIZE = 10_000;
    // labels the read path relies on, which item metadata must not overwrite
    private static final Set<String> RESERVED_LABELS = Set.of(LABEL_METRIC_NAME, TAG_ITEM_NAME, TAG_COMPONENT_NAME,
            TAG_STATE_NAME, TAG_UNIT_NAME);
    protected static final String CONFIG_URI = "persistence:victoriametrics";

    // External dependencies
    private final ItemRegistry itemRegistry;
    private final VictoriaMetricsMetadataService metadataService;
    private final HttpClient httpClient;

    private final VictoriaMetricsConfiguration configuration;
    private final VictoriaMetricsMetricNameResolver metricNameResolver;
    private final VictoriaMetricsRepository repository;
    private final VictoriaMetricsStringStateLimiter stringStateLimiter;
    private volatile boolean serviceActivated;

    // storage
    private final ScheduledExecutorService scheduler = ThreadPoolManager
            .getScheduledPool("org.openhab.victoriametrics");
    private final ScheduledFuture<?> storeJob;
    private final VictoriaMetricsPointQueue pointsQueue;
    // points dropped from the full queue since the last successful write, guarded by commitLock
    private long droppedPoints;
    // stores whose conversion has not yet queued the point, guarded by this set together with serviceActivated
    private final Set<CompletableFuture<@Nullable Void>> pendingStores = new HashSet<>();
    // serializes the scheduled commits and the final commit on deactivation, which may re-queue points
    private final ReentrantLock commitLock = new ReentrantLock();
    private final Set<String> loggedUnsupportedItems = ConcurrentHashMap.newKeySet();
    private final ServiceRegistration<?> serviceRegistration;

    @Activate
    public VictoriaMetricsPersistenceService(final @Reference ItemRegistry itemRegistry,
            final @Reference VictoriaMetricsMetadataService metadataService,
            final @Reference HttpClientFactory httpClientFactory, BundleContext bundleContext,
            Map<String, Object> config) {
        this.itemRegistry = itemRegistry;
        this.metadataService = metadataService;
        this.httpClient = httpClientFactory.getCommonHttpClient();
        this.configuration = new VictoriaMetricsConfiguration(config);
        this.metricNameResolver = new VictoriaMetricsMetricNameResolver(configuration, metadataService);
        if (configuration.isValid()) {
            this.pointsQueue = new VictoriaMetricsPointQueue(configuration.getMaxQueueSize(),
                    Objects.requireNonNull(configuration.getQueueOverflow()));
            this.repository = createVictoriaMetricsRepository();
            this.stringStateLimiter = new VictoriaMetricsStringStateLimiter(configuration.getMaxStringStates(),
                    repository::getStringStates);
            this.repository.connect();
            this.storeJob = scheduler.scheduleWithFixedDelay(this::commit, COMMIT_INTERVAL, COMMIT_INTERVAL,
                    TimeUnit.SECONDS);
            serviceActivated = true;
        } else {
            throw new IllegalArgumentException("Configuration invalid.");
        }

        serviceRegistration = registerService(bundleContext, config);
        logger.info("VictoriaMetrics persistence service started.");
    }

    /**
     * openHAB treats a persistence service as modifiable if it is an instance of {@link ModifiablePersistenceService},
     * e.g. it then also passes time series of bindings to it. To offer this only if enabled, the component registers
     * this service or, with storing states with a timestamp enabled, a modifiable service delegating to it.
     */
    private ServiceRegistration<?> registerService(BundleContext bundleContext, Map<String, Object> config) {
        // the properties of the component, as Declarative Services would register them, e.g. for the configuration UI
        Hashtable<String, Object> properties = new Hashtable<>(config);
        if (configuration.isStoreWithTimestamp()) {
            return bundleContext.registerService(
                    new String[] { PersistenceService.class.getName(), QueryablePersistenceService.class.getName(),
                            ModifiablePersistenceService.class.getName() },
                    new VictoriaMetricsModifiablePersistenceService(this), properties);
        }
        return bundleContext.registerService(
                new String[] { PersistenceService.class.getName(), QueryablePersistenceService.class.getName() }, this,
                properties);
    }

    // Visible for testing
    protected VictoriaMetricsRepository createVictoriaMetricsRepository() {
        return new VictoriaMetricsRepository(configuration, metricNameResolver, httpClient);
    }

    // Visible for testing
    protected Duration getStopTimeout() {
        return STOP_TIMEOUT;
    }

    /**
     * Write the pending states and close the repository when the service is deactivated
     * <p>
     * New states are rejected at once. The pending conversions, a running commit and the final commit share one
     * deadline: when it is reached, the running requests are aborted, so that no write or re-queue happens after the
     * deactivation, and the states that are still queued are reported as lost.
     */
    @Deactivate
    public void deactivate() {
        try {
            serviceRegistration.unregister();
        } catch (IllegalStateException e) {
            // already unregistered by the framework, the pending states are written anyway
        }
        Duration stopTimeout = getStopTimeout();
        long deadline = System.nanoTime() + stopTimeout.toNanos();
        List<CompletableFuture<@Nullable Void>> stores;
        synchronized (pendingStores) {
            serviceActivated = false;
            stores = List.copyOf(pendingStores);
        }
        storeJob.cancel(false);
        ScheduledFuture<?> closeJob = scheduler.schedule(repository::close, stopTimeout.toNanos(),
                TimeUnit.NANOSECONDS);

        try {
            // conversions run asynchronously, so their points may not be queued yet
            CompletableFuture.allOf(stores.toArray(new CompletableFuture<?>[0])).get(deadline - System.nanoTime(),
                    TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            logger.warn("VictoriaMetrics did not finish converting states within {} s.", stopTimeout.toSeconds());
        } catch (ExecutionException e) {
            // not possible, the pending stores are only completed normally
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        try {
            // a running scheduled commit may still write or re-queue points, at the deadline its requests are aborted
            if (commitLock.tryLock(deadline - System.nanoTime() + ABORT_TIMEOUT.toNanos(), TimeUnit.NANOSECONDS)) {
                try {
                    commit(); // ensure we at least tried to store the data
                    if (droppedPoints > 0) {
                        logger.warn("VictoriaMetrics dropped {} states because the queue was full.", droppedPoints);
                    }
                } finally {
                    commitLock.unlock();
                }
            } else {
                logger.warn("VictoriaMetrics did not finish writing within {} s, the final commit is skipped.",
                        stopTimeout.toSeconds());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            closeJob.cancel(false);
            repository.close();
        }

        if (!pointsQueue.isEmpty()) {
            logger.warn("VictoriaMetrics failed to store {} states within {} s, they are lost.", pointsQueue.size(),
                    stopTimeout.toSeconds());
        }
        logger.info("VictoriaMetrics persistence service stopped.");
    }

    @Override
    public String getId() {
        return SERVICE_NAME;
    }

    @Override
    public String getLabel(@Nullable Locale locale) {
        return "VictoriaMetrics";
    }

    @Override
    public Set<PersistenceItemInfo> getItemInfo() {
        if (checkConnection()) {
            return repository.getStoredItemNames().stream().map(VictoriaMetricsPersistentItemInfo::new)
                    .collect(Collectors.toUnmodifiableSet());
        } else {
            logger.info("getItemInfo ignored, VictoriaMetrics is not connected");
            return Set.of();
        }
    }

    @Override
    public void store(Item item) {
        store(item, null);
    }

    @Override
    public void store(Item item, @Nullable String alias) {
        store(item, item.getState(), Instant.now(), alias);
    }

    void store(Item item, State state, Instant timeStamp, @Nullable String alias) {
        CompletableFuture<@Nullable Void> pendingStore = new CompletableFuture<>();
        synchronized (pendingStores) {
            if (!serviceActivated) {
                logger.warn("VictoriaMetrics service not ready. Storing {} rejected.", item);
                return;
            }
            pendingStores.add(pendingStore);
        }
        convert(item, state, timeStamp, alias).thenAccept(point -> {
            if (point == null) {
                logger.trace("Ignoring item {}, conversion to a VictoriaMetrics point failed.", item.getName());
                return;
            }
            pointsQueue.add(point);
            logger.trace("Queued {} for item {}", point, item);
        }).whenComplete((result, e) -> {
            if (e != null) {
                logger.warn("Failed to convert the state of item {}", item.getName(), e);
            }
            synchronized (pendingStores) {
                pendingStores.remove(pendingStore);
            }
            pendingStore.complete(null);
        });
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
        if (serviceActivated && checkConnection()) {
            logger.trace("Query-Filter: {}", filter);

            // looked up once per query, not once per sample
            Item item = itemRegistry.get(itemName);
            if (item == null) {
                logger.info("Could not find item '{}' in registry", itemName);
            }
            Unit<?> itemUnit = getItemUnit(item);
            FilterCriteria itemUnitFilter = toItemUnit(filter, itemUnit);
            if (itemUnitFilter == null) {
                return List.of();
            }
            List<VictoriaMetricsRepository.VictoriaMetricsRow> results = repository.query(itemUnitFilter, alias,
                    itemUnit);
            return results.stream().map(r -> mapRowToHistoricItem(r, item)).collect(Collectors.toList());
        } else {
            logger.debug("Query for persisted data ignored, VictoriaMetrics is not connected");
            return List.of();
        }
    }

    /**
     * Get the unit of a number item, or of the base item of a group item
     *
     * @param item the queried item, or <code>null</code> if it is not in the registry
     * @return the unit, or <code>null</code> if the item has no unit
     */
    private @Nullable Unit<?> getItemUnit(@Nullable Item item) {
        if (item instanceof GroupItem groupItem) {
            item = groupItem.getBaseItem();
        }
        return item instanceof NumberItem numberItem ? numberItem.getUnit() : null;
    }

    /**
     * Convert a quantity filter state to the item unit
     * <p>
     * Number items with a unit convert their state to the item unit, so the samples contain values in this unit. The
     * repository converts samples stored in another unit to the item unit, and
     * {@link VictoriaMetricsStateConvertUtils#objectToState(Object, Item)} reads them in the same unit.
     *
     * @param filter the query filter
     * @param unit the unit of the queried item, or <code>null</code> if it has no unit
     * @return the filter to compare with the samples, or <code>null</code> if the filter state cannot be converted to
     *         the item unit
     */
    private @Nullable FilterCriteria toItemUnit(FilterCriteria filter, @Nullable Unit<?> unit) {
        if (!(filter.getState() instanceof QuantityType<?> quantity) || unit == null) {
            return filter;
        }
        QuantityType<?> converted = quantity.toInvertibleUnit(unit);
        if (converted == null) {
            logger.warn("Failed to execute query '{}': {} cannot be converted to the item unit {}", filter, quantity,
                    unit);
            return null;
        }
        return new FilterCriteria(filter).setState(converted);
    }

    private HistoricItem mapRowToHistoricItem(VictoriaMetricsRepository.VictoriaMetricsRow row, @Nullable Item item) {
        State state = item != null ? VictoriaMetricsStateConvertUtils.objectToState(row.value(), item)
                : new StringType(String.valueOf(row.value()));
        return new VictoriaMetricsHistoricItem(row.itemName(), state, row.time());
    }

    @Override
    public List<PersistenceStrategy> getDefaultStrategies() {
        return List.of(PersistenceStrategy.Globals.RESTORE, PersistenceStrategy.Globals.CHANGE);
    }

    /**
     * check connection and try reconnect
     *
     * @return true if connected
     */
    private boolean checkConnection() {
        if (repository.isConnected()) {
            return true;
        } else if (serviceActivated) {
            logger.debug("Connection lost, trying re-connection");
            return repository.connect();
        }
        return false;
    }

    private void commit() {
        commitLock.lock();
        try {
            countDroppedPoints();
            if (pointsQueue.isEmpty() || !checkConnection()) {
                return;
            }
            // points queued while writing are left for the next commit
            int remaining = pointsQueue.size();
            // string states of items whose stored states could not be read are retried with the next commit, so a
            // slow read is not repeated for every batch and does not delay the states of other items
            List<VictoriaMetricsPoint> deferredPoints = new ArrayList<>();
            try {
                while (remaining > 0) {
                    List<VictoriaMetricsPoint> queuedPoints = pointsQueue.poll(Math.min(remaining, MAX_BATCH_SIZE));
                    if (queuedPoints.isEmpty()) {
                        break;
                    }
                    remaining -= queuedPoints.size();
                    VictoriaMetricsStringStateLimiter.Result filtered = stringStateLimiter.filter(queuedPoints);
                    deferredPoints.addAll(filtered.deferred());
                    List<VictoriaMetricsPoint> points = filtered.accepted();
                    if (!repository.write(points)) {
                        logger.warn("Re-queuing {} elements, failed to write batch.", points.size());
                        pointsQueue.requeue(points);
                        repository.disconnect();
                        return;
                    }
                    logger.trace("Wrote {} elements to database", points.size());
                }
            } finally {
                pointsQueue.requeue(deferredPoints);
            }
            countDroppedPoints();
            if (droppedPoints > 0) {
                logger.warn("VictoriaMetrics dropped {} states because the queue was full.", droppedPoints);
                droppedPoints = 0;
            }
        } finally {
            commitLock.unlock();
        }
    }

    private void countDroppedPoints() {
        long dropped = pointsQueue.takeDroppedCount();
        if (dropped > 0) {
            if (droppedPoints == 0) {
                logger.warn(
                        "The VictoriaMetrics queue is full ({} states), the {} states are dropped until they can be written.",
                        pointsQueue.getCapacity(),
                        pointsQueue.getOverflowStrategy() == OverflowStrategy.DROP_OLDEST ? "oldest" : "newest");
            }
            droppedPoints += dropped;
        }
    }

    /**
     * Convert incoming data to a {@link VictoriaMetricsPoint} for further processing. This is needed because storage
     * is asynchronous and the item data may have changed.
     * <p />
     * The method is package-private for testing.
     *
     * @param item the {@link Item} that needs conversion
     * @param storeAlias an (optional) alias for the item
     * @return a {@link CompletableFuture} that contains either <code>null</code> for item states that cannot be
     *         converted or the corresponding {@link VictoriaMetricsPoint}
     */
    CompletableFuture<@Nullable VictoriaMetricsPoint> convert(Item item, State state, Instant timeStamp,
            @Nullable String storeAlias) {
        String itemName = item.getName();
        String itemLabel = item.getLabel();
        String category = item.getCategory();
        String itemType = item.getType();

        if (state instanceof UnDefType) {
            return CompletableFuture.completedFuture(null);
        }

        return CompletableFuture.supplyAsync(() -> {
            String alias = VictoriaMetricsMetricNameResolver.getStoredName(itemName, storeAlias);

            VictoriaMetricsPoint.Builder pointBuilder = VictoriaMetricsPoint
                    .newBuilder(metricNameResolver.getMetricName(alias)).withTime(timeStamp)
                    .withTag(TAG_ITEM_NAME, alias);

            Number value = VictoriaMetricsStateConvertUtils.stateToObject(state);
            Map<String, BigDecimal> components = VictoriaMetricsStateConvertUtils.stateToComponents(state);
            if (value != null) {
                pointBuilder.withValue(value);
            } else if (components != null) {
                pointBuilder.withComponents(components);
            } else if (state instanceof StringType && isStringStatesEnabled(itemName)) {
                String stringState = state.toFullString();
                // VictoriaMetrics ignores series with longer label values
                if (stringState.getBytes(StandardCharsets.UTF_8).length > MAX_STRING_STATE_BYTES) {
                    logger.debug("String state of item '{}' is not stored, it is longer than {} bytes", itemName,
                            MAX_STRING_STATE_BYTES);
                    return null;
                }
                pointBuilder.withStringState(stringState);
            } else {
                if (loggedUnsupportedItems.add(itemName)) {
                    if (state instanceof StringType) {
                        logger.info(
                                "Item '{}' is not stored, string states must be enabled with the item metadata '{}'",
                                itemName, METADATA_STRING_STATES);
                    } else {
                        logger.info("Item '{}' is not stored, VictoriaMetrics only supports numeric states, not {}",
                                itemName, state.getClass().getSimpleName());
                    }
                }
                return null;
            }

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

            if (configuration.isAddUnitTag() && state instanceof QuantityType<?> quantity) {
                String unit = quantity.getUnit().toString();
                if (!unit.isBlank()) {
                    pointBuilder.withTag(TAG_UNIT_NAME, unit);
                }
            }

            metadataService.getMetaData(alias)
                    .ifPresent(metadata -> metadata.getConfiguration().forEach((key, tagValue) -> {
                        if (METADATA_STRING_STATES.equals(key)) {
                            return;
                        }
                        String label = VictoriaMetricsMetricNameResolver.sanitizeLabelName(key);
                        if (RESERVED_LABELS.contains(label)) {
                            logger.debug("Ignoring the metadata label '{}' of item '{}', the label is reserved", label,
                                    itemName);
                        } else {
                            pointBuilder.withTag(label, tagValue);
                        }
                    }));

            return pointBuilder.build();
        });
    }

    private boolean isStringStatesEnabled(String itemName) {
        // the value is a Boolean when configured in the UI, but a String in .items files
        Optional<Metadata> metadata = metadataService.getMetaData(itemName);
        return metadata.isPresent()
                && Boolean.parseBoolean(String.valueOf(metadata.get().getConfiguration().get(METADATA_STRING_STATES)));
    }
}
