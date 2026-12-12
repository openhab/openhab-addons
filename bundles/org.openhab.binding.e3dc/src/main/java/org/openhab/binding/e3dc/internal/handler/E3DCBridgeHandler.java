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
package org.openhab.binding.e3dc.internal.handler;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.e3dc.internal.E3DCBindingConstants;
import org.openhab.binding.e3dc.internal.E3DCChannelSpec;
import org.openhab.binding.e3dc.internal.E3DCContainerRequests;
import org.openhab.binding.e3dc.internal.E3DCDataListener;
import org.openhab.binding.e3dc.internal.config.E3DCBridgeConfiguration;
import org.openhab.binding.e3dc.internal.discovery.E3DCDiscoveryService;
import org.openhab.binding.e3dc.internal.rscp.RscpClient;
import org.openhab.binding.e3dc.internal.rscp.RscpError;
import org.openhab.binding.e3dc.internal.rscp.RscpException;
import org.openhab.binding.e3dc.internal.rscp.RscpTag;
import org.openhab.binding.e3dc.internal.rscp.RscpValue;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Represents the connection to one E3/DC device, owning the RSCP connection and the poll cycle.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class E3DCBridgeHandler extends BaseBridgeHandler {

    private static final int UNSUPPORTED_TAG_THRESHOLD = 3;

    private static final int RECONNECT_DELAY_SECONDS = 30;

    private static final long REFRESH_MIN_INTERVAL_MILLIS = 1000;

    private static final Set<Integer> POLL_TAGS = pollTags();

    private static final Set<Integer> POLL_CONTAINERS = pollContainers();

    /** History containers, which the device answers only when the request states the period it covers. */
    private static final Set<Integer> WINDOWED_CONTAINERS = Set.of(RscpTag.DB_HISTORY_DATA_DAY,
            RscpTag.DB_HISTORY_DATA_WEEK, RscpTag.DB_HISTORY_DATA_MONTH, RscpTag.DB_HISTORY_DATA_YEAR);

    /** The channel groups a thing needs a container request for, with the config key of the addressed device. */
    private static final Map<ThingTypeUID, List<GroupRequest>> GROUP_REQUESTS = Map.of(//
            E3DCBindingConstants.THING_TYPE_WALLBOX,
            List.of(new GroupRequest(E3DCBindingConstants.GROUP_WALLBOX, E3DCBindingConstants.CONFIG_DEVICE_INDEX)), //
            E3DCBindingConstants.THING_TYPE_POWER_METER,
            List.of(new GroupRequest(E3DCBindingConstants.GROUP_METER, E3DCBindingConstants.CONFIG_DEVICE_INDEX)), //
            E3DCBindingConstants.THING_TYPE_BATTERY,
            List.of(new GroupRequest(E3DCBindingConstants.GROUP_PACK, E3DCBindingConstants.CONFIG_DEVICE_INDEX)), //
            E3DCBindingConstants.THING_TYPE_BATTERY_MODULE,
            List.of(new GroupRequest(E3DCBindingConstants.GROUP_MODULE, E3DCBindingConstants.CONFIG_BATTERY_INDEX)), //
            E3DCBindingConstants.THING_TYPE_POWER_PLANT,
            List.of(new GroupRequest(E3DCBindingConstants.GROUP_INVERTER, null),
                    new GroupRequest(E3DCBindingConstants.GROUP_EMERGENCY, null)));

    private record GroupRequest(String groupId, @Nullable String indexConfigurationKey) {
    }

    private static Set<Integer> pollTags() {
        Set<Integer> tags = new LinkedHashSet<>();
        for (E3DCChannelSpec spec : allSpecs()) {
            int requestTag = RscpTag.pollTagFor(spec.tag());
            if (spec.container() == 0 && E3DCContainerRequests.forContainerTag(requestTag) == null
                    && !E3DCContainerRequests.isParameter(requestTag)) {
                tags.add(spec.tag());
            }
        }
        return tags;
    }

    private static Set<Integer> pollContainers() {
        Set<Integer> containers = new LinkedHashSet<>();
        for (E3DCChannelSpec spec : allSpecs()) {
            if (spec.container() != 0 && E3DCContainerRequests.forResponseTag(spec.container()) == null) {
                containers.add(spec.container());
            }
        }
        return containers;
    }

    private static List<E3DCChannelSpec> allSpecs() {
        List<E3DCChannelSpec> specs = new ArrayList<>();
        specs.addAll(E3DCChannelSpec.powerPlant().all());
        specs.addAll(E3DCChannelSpec.wallbox().all());
        specs.addAll(E3DCChannelSpec.powerMeter().all());
        specs.addAll(E3DCChannelSpec.battery().all());
        specs.addAll(E3DCChannelSpec.batteryModule().all());
        return specs;
    }

    private final Map<Integer, Integer> tagFailures = new HashMap<>();

    /** Time of the last poll that carried the history containers, {@code 0} when none has been made yet. */
    private long lastHistoryPollMillis;

    /** The day the history was last requested for; a new day makes the history due at once. */
    private @Nullable LocalDate lastHistoryDay;

    /** Share of the poll interval the device may be occupied by this client, a working assumption. */
    private static final double LOOP_RATIO_TARGET = 0.2;

    private static final int LOOP_RATIO_WINDOW = 20;

    private long lastBusyNanos;

    private int windowPolls;
    private double windowRatioSum;
    private double windowRatioMax;
    private int windowAboveTarget;

    private final Logger logger = LoggerFactory.getLogger(E3DCBridgeHandler.class);
    private final List<E3DCDataListener> listeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> onlineListeners = new CopyOnWriteArrayList<>();
    private final Set<Integer> droppedTags = new HashSet<>();

    /** The containers whose answer was logged since the connection came up, so debug shows each tree once. */
    private final Set<Integer> loggedAnswers = new HashSet<>();

    /** The tags whose error answer was logged and that still answer with an error. */
    private final Set<Integer> loggedErrors = new HashSet<>();

    private volatile @Nullable E3DCBridgeConfiguration config;

    /**
     * The configuration together with the initialization it belongs to: a connection attempt reads both in one
     * step, so it cannot connect with a superseded configuration under a new generation.
     */
    record ConnectionSettings(E3DCBridgeConfiguration config, int generation) {
    }

    /** The settings of the current initialization, replaced as a whole when the handler is initialized again. */
    private volatile @Nullable ConnectionSettings settings;

    // read by the command path and the dispose while the poll replaces it, so it has to be visible to all of them
    private volatile @Nullable RscpClient client;

    /** The attempt under way, so a dispose can close it; until it finishes the client is not in {@link #client}. */
    private volatile @Nullable RscpClient pendingClient;

    /** Counts the connection attempts; closing raises it, so a stale attempt does not install its connection. */
    private final AtomicInteger connectionGeneration = new AtomicInteger();

    /** Guards {@link #pollJob}, which the poll thread, a refresh and the dispose all replace or cancel. */
    private final Object jobLock = new Object();

    private @Nullable ScheduledFuture<?> pollJob;

    /** The blocking device access runs on a pool of its own, so a slow device does not hold the shared one. */
    private final ScheduledExecutorService ioExecutor = ThreadPoolManager
            .getScheduledPool(E3DCBindingConstants.THREAD_POOL);

    /**
     * Serializes the connect and poll cycles; the poll state is only touched while it is held.
     */
    private final ReentrantLock pollLock = new ReentrantLock();

    private final TimeZoneProvider timeZoneProvider;

    private final AtomicLong lastRefreshMillis = new AtomicLong();

    public E3DCBridgeHandler(Bridge bridge, TimeZoneProvider timeZoneProvider) {
        super(bridge);
        this.timeZoneProvider = timeZoneProvider;
    }

    /** The zone the history periods are counted in; the device counts them in local time. */
    public ZoneId getZone() {
        return timeZoneProvider.getTimeZone();
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(E3DCDiscoveryService.class);
    }

    @Override
    public void initialize() {
        // a re-initialization starts over: no job and no connection of the previous initialization may outlive it
        int generation = connectionGeneration.incrementAndGet();
        cancelPollJob();
        closeClient();
        E3DCBridgeConfiguration current = getConfigAs(E3DCBridgeConfiguration.class);
        config = current;
        // configuration and generation are published together: an attempt either sees both of this initialization
        // or neither, so it cannot pair the old configuration with the new generation
        settings = current == null ? null : new ConnectionSettings(current, generation);

        if (current == null) {
            return;
        }
        // the updateStatus overloads with a detail are deprecated since 5.3 but are the only ones 5.2 offers
        if (current.host.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "Host is not configured");
            return;
        }
        if (current.rscpPassword.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "RSCP password is not configured");
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);
        ioExecutor.execute(this::connectAndPoll);
    }

    /** Whether a connection attempt still belongs to the initialization that is current now. */
    boolean isCurrent(ConnectionSettings connection) {
        return connection.generation() == connectionGeneration.get();
    }

    /** The settings of the current initialization; package private so a test can pin the pairing. */
    @Nullable
    ConnectionSettings currentConnection() {
        return settings;
    }

    private void connectAndPoll() {
        pollLock.lock();
        try {
            connectAndPollLocked();
        } finally {
            pollLock.unlock();
        }
    }

    private void connectAndPollLocked() {
        ConnectionSettings attempt = settings;
        if (attempt == null || !isActive()) {
            return;
        }
        E3DCBridgeConfiguration current = attempt.config();
        RscpClient newClient = new RscpClient(current.host, current.port, current.username, current.password,
                current.rscpPassword, (int) TimeUnit.SECONDS.toMillis(current.timeoutSeconds()));
        // a dispose during the blocking connect has to be able to close the socket this attempt has opened
        pendingClient = newClient;
        try {
            newClient.connect();
        } catch (RscpException e) {
            newClient.close();
            pendingClient = null;
            if (!isActive() || !isCurrent(attempt)) {
                // a dispose closed the socket of this attempt, which is no error of the device
                return;
            }
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            logger.debug("Cannot connect to {}:{}: {}", current.host, current.port, e.getMessage());
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            // without a scheduled retry the bridge would stay offline until the thing is re-enabled
            scheduleReconnect();
            return;
        }
        pendingClient = null;
        closeClient();
        client = newClient;
        if (!isActive() || !isCurrent(attempt)) {
            // the handler was disposed or initialized again while the connection was being established
            closeClient();
            return;
        }
        droppedTags.clear();
        loggedAnswers.clear();
        loggedErrors.clear();
        // a new connection starts with the history, so the channels are filled with the first poll
        lastHistoryPollMillis = 0;
        lastBusyNanos = newClient.getBusyNanos();
        updateStatus(ThingStatus.ONLINE);
        logger.debug("Connected to E3/DC device at {}:{}", current.host, current.port);
        for (Runnable listener : onlineListeners) {
            listener.run();
        }

        pollGuarded();
        // a first poll that lost the connection has already scheduled the next attempt
        if (isConnected()) {
            scheduleNextPoll();
        }
    }

    private void scheduleNextPoll() {
        E3DCBridgeConfiguration current = config;
        if (current == null) {
            return;
        }
        schedule(this::pollCycle, current.refreshIntervalSeconds());
    }

    private void scheduleReconnect() {
        schedule(this::connectAndPoll, RECONNECT_DELAY_SECONDS);
    }

    /** Replaces any pending job with the given one, so exactly one timer is ever outstanding. */
    private void schedule(Runnable task, long delaySeconds) {
        if (!isActive()) {
            return;
        }
        synchronized (jobLock) {
            cancelPollJob();
            pollJob = ioExecutor.schedule(task, delaySeconds, TimeUnit.SECONDS);
        }
    }

    /** Asks for an immediate poll; queued because a refresh arrives on a framework thread and the poll blocks. */
    public void requestRefresh() {
        if (!isActive() || !isConnected()) {
            return;
        }
        long now = System.currentTimeMillis();
        long previous = lastRefreshMillis.get();
        if (now - previous < REFRESH_MIN_INTERVAL_MILLIS || !lastRefreshMillis.compareAndSet(previous, now)) {
            return;
        }
        ioExecutor.execute(() -> {
            // a poll that is running delivers fresh data anyway, so a refresh does not queue up behind it
            if (!pollLock.tryLock()) {
                logger.trace("Refresh skipped, a poll is already running");
                return;
            }
            try {
                if (isActive() && isConnected()) {
                    pollCycleLocked();
                }
            } finally {
                pollLock.unlock();
            }
        });
    }

    private void pollCycle() {
        pollLock.lock();
        try {
            pollCycleLocked();
        } finally {
            pollLock.unlock();
        }
    }

    private void pollCycleLocked() {
        if (!isActive()) {
            return;
        }
        if (!isConnected()) {
            connectAndPoll();
            return;
        }
        pollGuarded();
        // the reconnect of a failed poll reports offline, so the status is only restored while connected
        if (isConnected() && getThing().getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatus.ONLINE);
        }
        if (isConnected()) {
            scheduleNextPoll();
        }
        // otherwise the reconnect that the failed poll scheduled continues the cycle
    }

    /**
     * Polls once and treats an unexpected failure like a lost connection: after a defective frame the cipher
     * chaining cannot be trusted, so the connection is closed and built up again.
     */
    private void pollGuarded() {
        try {
            pollOnce();
        } catch (RuntimeException e) {
            logger.warn("Unexpected problem during the poll, the connection is built up again", e);
            handleCommunicationFailure(new RscpException("Unexpected problem during the poll: " + e, e));
        }
    }

    private void pollOnce() {
        RscpClient current = client;
        if (current == null) {
            return;
        }
        try {
            long pollStarted = System.nanoTime();
            boolean withHistory = isHistoryDue();
            RscpValue response = current.request(buildRequest(withHistory));
            long answered = System.nanoTime();
            if (withHistory) {
                markHistoryPoll(response);
            }
            reportTagSupport(response);
            logContainerAnswers(response);
            for (E3DCDataListener listener : listeners) {
                try {
                    listener.onData(response);
                } catch (RuntimeException e) {
                    logger.warn("A thing handler failed to process poll data", e);
                }
            }
            long dispatched = System.nanoTime();
            recordLoopRatio(current, withHistory, dispatched - answered);
            if (logger.isTraceEnabled()) {
                logger.trace(
                        "Poll: history {}, answer {} ms, dispatch to {} listeners {} ms, "
                                + "weight of the answer by element: {}",
                        withHistory ? "included" : "skipped", (answered - pollStarted) / 1_000_000, listeners.size(),
                        (dispatched - answered) / 1_000_000, answerWeight(response));
            }
        } catch (RscpException e) {
            logger.debug("Poll failed: {}", e.getMessage());
            handleCommunicationFailure(e);
        }
    }

    /** Records the loop ratio: device busy time with this client divided by the poll interval. */
    private void recordLoopRatio(RscpClient current, boolean withHistory, long dispatchNanos) {
        E3DCBridgeConfiguration currentConfig = config;
        if (currentConfig == null) {
            return;
        }
        long busy = current.getBusyNanos();
        long busyDelta = busy - lastBusyNanos;
        lastBusyNanos = busy;
        long intervalNanos = TimeUnit.SECONDS.toNanos(currentConfig.refreshIntervalSeconds());
        double ratio = (double) busyDelta / intervalNanos;
        if (logger.isTraceEnabled()) {
            logger.trace("Loop ratio {} % (busy {} ms of {} ms interval, history {})",
                    String.format("%.1f", ratio * 100), busyDelta / 1_000_000, intervalNanos / 1_000_000,
                    withHistory ? "included" : "skipped");
        }
        updateStatistics(current, ratio, dispatchNanos);
        windowPolls++;
        windowRatioSum += ratio;
        windowRatioMax = Math.max(windowRatioMax, ratio);
        if (ratio > LOOP_RATIO_TARGET) {
            windowAboveTarget++;
        }
        if (windowPolls >= LOOP_RATIO_WINDOW) {
            updateWindowStatistics(windowRatioSum / windowPolls, windowRatioMax);
            logger.debug(
                    "Loop ratio over the last {} polls: average {} %, peak {} %, "
                            + "{} polls above the target of {} %",
                    windowPolls, String.format("%.1f", windowRatioSum / windowPolls * 100),
                    String.format("%.1f", windowRatioMax * 100), windowAboveTarget,
                    String.format("%.0f", LOOP_RATIO_TARGET * 100));
            windowPolls = 0;
            windowRatioSum = 0;
            windowRatioMax = 0;
            windowAboveTarget = 0;
        }
    }

    private void updateStatistics(RscpClient current, double ratio, long dispatchNanos) {
        publishStatistic(E3DCBindingConstants.CHANNEL_LOOP_RATIO, new QuantityType<>(ratio * 100, Units.PERCENT));
        publishStatistic(E3DCBindingConstants.CHANNEL_POLL_DURATION, milliseconds(current.getLastWireNanos()));
        publishStatistic(E3DCBindingConstants.CHANNEL_DEVICE_WAIT, milliseconds(current.getLastDeviceWaitNanos()));
        publishStatistic(E3DCBindingConstants.CHANNEL_DISPATCH_TIME, milliseconds(dispatchNanos));
        publishStatistic(E3DCBindingConstants.CHANNEL_ANSWER_SIZE,
                new QuantityType<>(current.getLastAnswerBytes(), Units.BYTE));
    }

    private void updateWindowStatistics(double average, double peak) {
        publishStatistic(E3DCBindingConstants.CHANNEL_LOOP_RATIO_AVERAGE,
                new QuantityType<>(average * 100, Units.PERCENT));
        publishStatistic(E3DCBindingConstants.CHANNEL_LOOP_RATIO_PEAK, new QuantityType<>(peak * 100, Units.PERCENT));
    }

    private static QuantityType<?> milliseconds(long nanos) {
        return new QuantityType<>(nanos / 1_000_000.0, MetricPrefix.MILLI(Units.SECOND));
    }

    private void publishStatistic(String channelId, QuantityType<?> value) {
        ChannelUID channelUID = new ChannelUID(getThing().getUID(), E3DCBindingConstants.GROUP_STATISTICS, channelId);
        if (isLinked(channelUID)) {
            updateState(channelUID, value);
        }
    }

    /** The size of the answer per top level element, in values, only used for the trace. */
    private static String answerWeight(RscpValue response) {
        List<RscpValue> elements = response.getTag() == 0 ? response.getChildren() : List.of(response);
        StringBuilder text = new StringBuilder();
        for (RscpValue element : elements) {
            if (text.length() > 0) {
                text.append(", ");
            }
            text.append(RscpTag.nameOf(element.getTag())).append('=').append(countValues(element));
        }
        return text.toString();
    }

    private static int countValues(RscpValue value) {
        int count = 1;
        for (RscpValue child : value.getChildren()) {
            count += countValues(child);
        }
        return count;
    }

    /** Logs the containers the parameterised requests were answered with, so a rejected request is visible. */
    private void logContainerAnswers(RscpValue response) {
        // the trees are long texts, so nothing is searched or built while debug logging is off
        if (!logger.isDebugEnabled()) {
            return;
        }
        for (E3DCContainerRequests.Container container : E3DCContainerRequests.all()) {
            // the trees are the same with every poll, so debug shows each one once per connection
            if (!logger.isTraceEnabled() && !loggedAnswers.add(container.responseTag())) {
                continue;
            }
            for (RscpValue answer : response.findAll(container.responseTag())) {
                logger.debug("Answer of {}: {}", RscpTag.nameOf(container.responseTag()), answer.describeTree());
            }
        }
    }

    /** Builds one request; the device requires the matching {@code *_REQ_*} tag, not the response tag. */
    private List<RscpValue> buildRequest(boolean withHistory) {
        List<RscpValue> items = new ArrayList<>();
        for (int responseTag : POLL_TAGS) {
            if (!droppedTags.contains(responseTag)) {
                items.add(RscpValue.none(RscpTag.pollTagFor(responseTag)));
            }
        }
        for (int container : POLL_CONTAINERS) {
            if (WINDOWED_CONTAINERS.contains(container)) {
                // built separately below, its mandatory time parameters would be missing here
                continue;
            }
            int requestTag = RscpTag.pollTagFor(container);
            // the container itself is requested, its own tag acting as the requested data point
            items.add(RscpValue.container(requestTag, List.of(RscpValue.none(requestTag))));
        }
        for (int container : WINDOWED_CONTAINERS) {
            if (withHistory && POLL_CONTAINERS.contains(container)) {
                items.add(historyRequest(container));
            }
        }
        items.addAll(containerRequests());
        if (logger.isTraceEnabled()) {
            StringBuilder names = new StringBuilder();
            for (RscpValue item : items) {
                names.append(names.length() > 0 ? ", " : "").append(RscpTag.nameOf(item.getTag())).append('(')
                        .append(item.getChildren().size()).append(')');
            }
            logger.trace("Request of {} elements, name(children): {}", items.size(), names);
        }
        return items;
    }

    /** How long a history request waits for another try when the answer carried no history container. */
    private static final long HISTORY_RETRY_MILLIS = 60_000;

    /** Remembers the poll that carried the history; an answer without it is retried sooner than the interval. */
    void markHistoryPoll(RscpValue response) {
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(getZone());
        if (hasHistoryData(response)) {
            lastHistoryPollMillis = now;
            lastHistoryDay = today;
            return;
        }
        // the failed request must record the day as well, otherwise the retry would look like a new day
        lastHistoryDay = today;
        E3DCBridgeConfiguration currentConfig = config;
        if (currentConfig == null) {
            lastHistoryPollMillis = now;
            return;
        }
        logger.debug("The answer carried no history containers, the history is requested again in {} ms",
                HISTORY_RETRY_MILLIS);
        lastHistoryPollMillis = now - TimeUnit.SECONDS.toMillis(currentConfig.historyIntervalSeconds())
                + HISTORY_RETRY_MILLIS;
    }

    private static boolean hasHistoryData(RscpValue response) {
        // every windowed container the poll asks for counts as history data, the week one included
        return !response.findAll(RscpTag.DB_HISTORY_DATA_YEAR).isEmpty()
                || !response.findAll(RscpTag.DB_HISTORY_DATA_MONTH).isEmpty()
                || !response.findAll(RscpTag.DB_HISTORY_DATA_WEEK).isEmpty()
                || !response.findAll(RscpTag.DB_HISTORY_DATA_DAY).isEmpty();
    }

    boolean isHistoryDue() {
        E3DCBridgeConfiguration current = config;
        if (current == null || lastHistoryPollMillis == 0) {
            return true;
        }
        if (!LocalDate.now(getZone()).equals(lastHistoryDay)) {
            return true;
        }
        return System.currentTimeMillis() - lastHistoryPollMillis >= TimeUnit.SECONDS
                .toMillis(current.historyIntervalSeconds());
    }

    /**
     * One request per container whose answer depends on the request parameters; a thing that exists more than
     * once is requested once per configured index.
     */
    private List<RscpValue> containerRequests() {
        Map<String, RscpValue> requests = new LinkedHashMap<>();
        // a module index counts inside its battery, so the modules are requested with the data of their battery
        Map<Integer, Set<Integer>> modules = moduleIndexesByBattery();
        for (Thing thing : getThing().getThings()) {
            for (GroupRequest group : GROUP_REQUESTS.getOrDefault(thing.getThingTypeUID(), List.of())) {
                E3DCContainerRequests.Container container = E3DCContainerRequests.forGroup(group.groupId());
                Integer index = configuredIndex(thing, group.indexConfigurationKey());
                if (index == null && E3DCBindingConstants.THING_TYPE_BATTERY_MODULE.equals(thing.getThingTypeUID())) {
                    // a module thing created from a file may omit its battery, which is the first one
                    index = 0;
                }
                if (container != null && index != null) {
                    Set<Integer> moduleIndexes = modules.get(index);
                    requests.putIfAbsent(container.containerTag() + "/" + index,
                            container.request(index, droppedTags, moduleIndexes != null ? moduleIndexes : Set.of()));
                }
            }
        }
        return new ArrayList<>(requests.values());
    }

    private Map<Integer, Set<Integer>> moduleIndexesByBattery() {
        Map<Integer, Set<Integer>> modules = new TreeMap<>();
        for (Thing thing : getThing().getThings()) {
            if (E3DCBindingConstants.THING_TYPE_BATTERY_MODULE.equals(thing.getThingTypeUID())) {
                Integer module = configuredIndex(thing, E3DCBindingConstants.CONFIG_MODULE_INDEX);
                Integer battery = configuredIndex(thing, E3DCBindingConstants.CONFIG_BATTERY_INDEX);
                if (module != null && module >= 0 && (battery == null || battery >= 0)) {
                    int batteryIndex = battery != null ? battery : 0;
                    Set<Integer> indexes = modules.get(batteryIndex);
                    if (indexes == null) {
                        indexes = new TreeSet<>();
                        modules.put(batteryIndex, indexes);
                    }
                    indexes.add(module);
                }
            }
        }
        return modules;
    }

    /** The index a container is requested with, or the first device of that kind when no config key applies. */
    private static @Nullable Integer configuredIndex(Thing thing, @Nullable String configKey) {
        if (configKey == null) {
            return 0;
        }
        Object value = thing.getConfiguration().get(configKey);
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text) {
            try {
                return Integer.valueOf(text.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * A history request must state its period, or the device answers with an error: {@code START} is the
     * beginning, {@code INTERVAL} the resolution of a value and {@code SPAN} the length of the period.
     */
    private RscpValue historyRequest(int container) {
        int requestTag = RscpTag.pollTagFor(container);
        // the device counts its periods in local time, so the date and the start of the period use one zone
        ZoneId zone = getZone();
        LocalDate today = LocalDate.now(zone);
        LocalDate start = switch (container) {
            case RscpTag.DB_HISTORY_DATA_DAY -> today;
            case RscpTag.DB_HISTORY_DATA_WEEK -> today.minusDays(6);
            case RscpTag.DB_HISTORY_DATA_MONTH -> today.withDayOfMonth(1);
            case RscpTag.DB_HISTORY_DATA_YEAR -> today.withDayOfYear(1);
            default -> today;
        };
        Instant startTime = start.atStartOfDay(zone).toInstant();
        // the span has to reach the end of the current period, so it covers the days from start to today
        long dayCount = switch (container) {
            case RscpTag.DB_HISTORY_DATA_WEEK -> 7;
            case RscpTag.DB_HISTORY_DATA_MONTH -> today.lengthOfMonth();
            case RscpTag.DB_HISTORY_DATA_YEAR -> today.lengthOfYear();
            default -> 1;
        };
        return historyPeriodRequest(requestTag, startTime, Duration.ofDays(dayCount).toSeconds());
    }

    /**
     * The interface declares the three parameters as timestamps, so each is a twelve-byte moment; the duration
     * is carried in its seconds, with zero nanoseconds.
     */
    private static RscpValue historyPeriodRequest(int requestTag, Instant start, long seconds) {
        return RscpValue.container(requestTag,
                List.of(RscpValue.timestamp(RscpTag.DB_REQ_HISTORY_TIME_START, start),
                        RscpValue.timestamp(RscpTag.DB_REQ_HISTORY_TIME_INTERVAL, Instant.ofEpochSecond(seconds)),
                        RscpValue.timestamp(RscpTag.DB_REQ_HISTORY_TIME_SPAN, Instant.ofEpochSecond(seconds))));
    }

    public static RscpValue periodHistoryRequest(int container, LocalDate start, int days, ZoneId zone) {
        Instant startTime = start.atStartOfDay(zone).toInstant();
        return historyPeriodRequest(RscpTag.pollTagFor(container), startTime, Duration.ofDays(days).toSeconds());
    }

    /** Counts error responses per tag and stops requesting tags the device does not implement. */
    private void reportTagSupport(RscpValue response) {
        // one depth-first pass gives the first error of every tag, so the answer is not walked again per tag
        Map<Integer, RscpError> errors = collectErrors(response);
        for (Map.Entry<Integer, RscpError> entry : errors.entrySet()) {
            int tag = entry.getKey();
            RscpError error = entry.getValue();
            // an error that stays is logged once, the repeats only at trace level
            if (loggedErrors.add(tag)) {
                logger.debug("{} was answered with {}", RscpTag.nameOf(tag), error);
            } else {
                logger.trace("{} was answered with {}", RscpTag.nameOf(tag), error);
            }
            // the trackers and sensors are asked for indexes the inverter may not have, which says nothing about them
            if (E3DCContainerRequests.isProbed(tag)) {
                continue;
            }
            if (isUnsupported(error)) {
                Integer previous = tagFailures.get(tag);
                int failures = (previous != null ? previous : 0) + 1;
                tagFailures.put(tag, failures);
                if (failures >= UNSUPPORTED_TAG_THRESHOLD && droppedTags.add(tag)) {
                    logger.debug("The device does not provide {} ({}); it will no longer be requested",
                            RscpTag.nameOf(tag), error);
                }
            } else {
                // a condition that passes, such as NOT_AVAILABLE, says nothing about the data point itself
                tagFailures.remove(tag);
            }
        }
        loggedErrors.retainAll(errors.keySet());
        tagFailures.keySet().retainAll(errors.keySet());
    }

    /** The first error of each tag, collected in one depth-first pass. */
    private static Map<Integer, RscpError> collectErrors(RscpValue item) {
        Map<Integer, RscpError> errors = new HashMap<>();
        collectErrors(item, errors);
        return errors;
    }

    private static void collectErrors(RscpValue item, Map<Integer, RscpError> errors) {
        RscpError error = item.getError();
        if (error != null) {
            errors.putIfAbsent(item.getTag(), error);
        }
        for (RscpValue child : item.getChildren()) {
            collectErrors(child, errors);
        }
    }

    /**
     * Whether the error proves that the device does not implement the data point; every other error may pass,
     * as {@code NOT_AVAILABLE} does while the inverter is switched off and has to be asked again when it returns.
     */
    static boolean isUnsupported(@Nullable RscpError error) {
        return error == RscpError.UNKNOWN_TAG || error == RscpError.NOT_HANDLED;
    }

    private void handleCommunicationFailure(RscpException e) {
        closeClient();
        if (Thread.currentThread().isInterrupted()) {
            // the thread was interrupted, so the handler is shutting down and must not reconnect
            return;
        }
        if (isActive()) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            scheduleReconnect();
        }
    }

    public RscpValue sendRequest(List<RscpValue> items) throws RscpException {
        RscpClient current = client;
        if (current == null || !current.isConnected()) {
            throw new RscpException("Not connected to the device");
        }
        try {
            return current.request(items);
        } catch (RscpException e) {
            // the client dropped the connection after a wire failure; a local encode failure keeps it
            if (!current.isConnected()) {
                handleCommunicationFailure(e);
            }
            throw e;
        }
    }

    public int getRefreshIntervalSeconds() {
        E3DCBridgeConfiguration current = config;
        return current != null ? current.refreshIntervalSeconds() : 60;
    }

    public boolean isConnected() {
        RscpClient current = client;
        return current != null && current.isConnected();
    }

    public void addOnlineListener(Runnable listener) {
        onlineListeners.add(listener);
    }

    public void removeOnlineListener(Runnable listener) {
        onlineListeners.remove(listener);
    }

    public void registerDataListener(E3DCDataListener listener) {
        listeners.add(listener);
    }

    public void unregisterDataListener(E3DCDataListener listener) {
        listeners.remove(listener);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // the channels of the bridge are read only statistics
        if (command instanceof RefreshType) {
            logger.trace("A refresh of the statistics is answered with the next poll");
            requestRefresh();
        }
    }

    @Override
    public void dispose() {
        // an attempt that is still under way has to stop and must not install its connection afterwards
        connectionGeneration.incrementAndGet();
        cancelPollJob();
        closeClient();
        // the listener lists are deliberately kept: the framework re-initializes only this handler on a
        // configuration change, and every owner unregisters itself in its own dispose
        super.dispose();
    }

    private void cancelPollJob() {
        synchronized (jobLock) {
            ScheduledFuture<?> job = pollJob;
            pollJob = null;
            if (job != null) {
                job.cancel(false);
            }
        }
    }

    private void closeClient() {
        // the attempt that is under way comes first, because it is not in client while it is being established
        RscpClient pending = pendingClient;
        pendingClient = null;
        if (pending != null) {
            pending.close();
        }
        RscpClient current = client;
        client = null;
        if (current != null) {
            current.close();
        }
    }

    /** Whether this handler still wants to talk to the device, so a disposed retry cannot outlive it. */
    private boolean isActive() {
        return getThing().getStatus() != ThingStatus.UNINITIALIZED && getCallback() != null;
    }
}
