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
package org.openhab.binding.bydbatterybox.internal.handler;

import static org.openhab.binding.bydbatterybox.internal.BydBatteryBoxBindingConstants.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.MessageFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.bydbatterybox.internal.BydBatteryBoxConfiguration;
import org.openhab.binding.bydbatterybox.internal.dto.BatteryType;
import org.openhab.binding.bydbatterybox.internal.dto.CellStatistics;
import org.openhab.binding.bydbatterybox.internal.dto.EventRecord;
import org.openhab.binding.bydbatterybox.internal.dto.SystemInfo;
import org.openhab.binding.bydbatterybox.internal.dto.SystemStatus;
import org.openhab.binding.bydbatterybox.internal.dto.TowerData;
import org.openhab.binding.bydbatterybox.internal.protocol.BydClient;
import org.openhab.binding.bydbatterybox.internal.protocol.BydCommunicationException;
import org.openhab.binding.bydbatterybox.internal.protocol.BydCommunicationException.Reason;
import org.openhab.binding.bydbatterybox.internal.protocol.BydConnection;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.MetricPrefix;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.thing.type.ChannelDefinition;
import org.openhab.core.thing.type.ChannelGroupType;
import org.openhab.core.thing.type.ChannelGroupTypeRegistry;
import org.openhab.core.thing.type.ChannelGroupTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.TimeSeries;
import org.openhab.core.types.UnDefType;
import org.osgi.framework.Bundle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Polls one BYD Battery-Box over a short-lived TCP session per cycle.
 * <p>
 * The battery serves a single client only. Every cycle therefore opens one connection, reads identity and status,
 * optionally the cell details and the event logs, and closes the connection again. The job runs on a binding-specific
 * thread pool because the session blocks for up to a few seconds (socket reads, waiting for a measurement).
 *
 * @author Michael Weger - Initial contribution
 */
@NonNullByDefault
public class BydBatteryBoxHandler extends BaseThingHandler {

    private static final Unit<?> MILLIVOLT = MetricPrefix.MILLI(Units.VOLT);
    private static final long MAX_BACKOFF_SECONDS = 15 * 60;
    private static final long INITIAL_DELAY_SECONDS = 2;
    static final long RETRY_DELAY_MILLIS = 20_000;
    static final Duration MIN_EVENT_LOG_SPACING = Duration.ofSeconds(150);
    /**
     * Deviation of the battery clock from openHAB that is reported once instead of being passed over in silence. A
     * battery whose clock is off by less than a minute files its events close enough to the other series of an
     * installation; beyond that the deviation is worth a look, because it cannot be corrected afterwards.
     */
    private static final Duration MAX_CLOCK_DEVIATION = Duration.ofMinutes(1);
    /**
     * The BMU and the towers keep their own logs, which are read one after the other. Their entries are ordered by
     * time before they are reported, so that the {@code event} trigger delivers one chronological stream.
     */
    private static final Comparator<EventRecord> BY_TIME = Comparator.comparing(EventRecord::getTimestamp)
            .thenComparingInt(EventRecord::getUnit);
    /**
     * Inverter setting of HVS and HVM systems, in the order of the inverter list of BYD's configuration tool, as used
     * by the Home Assistant integration byd_battery_box. LVS and HVL systems number their inverters differently.
     */
    private static final String[] HV_INVERTERS = { "Fronius HV", "Goodwe HV/Viessmann HV", "Goodwe LV/Viessmann LV",
            "KOSTAL HV", "Selectronic LV", "SMA SBS3.7/5.0/6.0 HV", "SMA LV", "Victron LV", "SUNTECH LV", "Sungrow HV",
            "KACO HV", "Studer LV", "SolarEdge LV", "Ingeteam HV", "Sungrow LV", "Schneider LV", "SMA SBS2.5 HV",
            "Solis LV", "Solis HV", "SMA STP 5.0-10.0 SE HV", "Deye LV", "Phocos LV", "GE HV", "Deye HV", "Raion LV",
            "KACO NH", "Solplanet", "Western HV", "SOSEN", "Hoymiles LV", "Hoymiles HV", "SAJ HV" };
    /**
     * Application and phase settings, in the order of BYD's configuration tool. Confirmed on an HVS by changing both
     * settings there and reading the values before and after.
     */
    private static final String[] APPLICATIONS = { "Off Grid", "On Grid", "Backup" };
    private static final String[] PHASES = { "Single-phase", "Three-phase" };

    private final Logger logger = LoggerFactory.getLogger(BydBatteryBoxHandler.class);
    private final ScheduledExecutorService executor = ThreadPoolManager.getScheduledPool(BINDING_ID);
    private final TranslationProvider i18nProvider;
    private final LocaleProvider localeProvider;
    private final TimeZoneProvider timeZoneProvider;
    private final ChannelGroupTypeRegistry channelGroupTypeRegistry;
    private final Bundle bundle;
    private final EventLogStore eventLogStore;
    private final BydClient.Sleeper sleeper;
    private final BydTexts texts;

    /** Incremented on every (re)initialization and on dispose; a job of an older generation must not publish. */
    private final AtomicInteger generation = new AtomicInteger();
    private @Nullable ScheduledFuture<?> pollJob;
    /** Last published state per channel, to answer REFRESH commands without contacting the battery. */
    private final Map<ChannelUID, State> lastStates = new ConcurrentHashMap<>();
    /** Connection of the running cycle, closed by {@link #dispose()} to abort blocking reads. */
    private final AtomicReference<@Nullable BydConnection> activeConnection = new AtomicReference<>();

    /** State of one initialization; only accessed by its polling job. */
    static final class PollContext {
        final int generation;
        final BydBatteryBoxConfiguration config;
        final EventTracker eventTracker = new EventTracker();
        @Nullable
        Instant lastDetail;
        @Nullable
        Instant lastEventLog;
        @Nullable
        Instant lastEventLogRequest;
        @Nullable
        String topology;
        boolean positionsLoaded;
        Map<Integer, EventRecord> savedPositions = Map.of();
        Map<Integer, EventTracker.Recovery> savedRecovered = Map.of();
        @Nullable
        Duration savedClockOffset;
        /** Offset of the battery clock as read in this cycle, {@code null} if the battery reports no clock. */
        @Nullable
        Duration measuredOffset;
        /** The offset the event times are corrected by, pinned once and kept; see {@link #eventOffset(PollContext)}. */
        @Nullable
        Duration pinnedOffset;
        /** The configured oldest entry a history may reach, parsed once; {@code null} for no limit. */
        @Nullable
        Instant eventLogFrom;
        boolean offsetDeviationLogged;
        int failures;
        long skipCycles;
        boolean unsupportedTypeLogged;

        PollContext(int generation, BydBatteryBoxConfiguration config, Instant startedAt) {
            this.generation = generation;
            this.config = config;
            // the previous context may have read the log moments ago, and the battery only starts at its newest page
            // again after a pause: without this the first reading returns a page that is too old to be used
            this.lastEventLogRequest = startedAt;
        }
    }

    public BydBatteryBoxHandler(Thing thing, TranslationProvider i18nProvider, LocaleProvider localeProvider,
            TimeZoneProvider timeZoneProvider, ChannelGroupTypeRegistry channelGroupTypeRegistry, Bundle bundle,
            Storage<String> storage) {
        this(thing, i18nProvider, localeProvider, timeZoneProvider, channelGroupTypeRegistry, bundle, storage,
                Thread::sleep);
    }

    BydBatteryBoxHandler(Thing thing, TranslationProvider i18nProvider, LocaleProvider localeProvider,
            TimeZoneProvider timeZoneProvider, ChannelGroupTypeRegistry channelGroupTypeRegistry, Bundle bundle,
            Storage<String> storage, BydClient.Sleeper sleeper) {
        super(thing);
        this.i18nProvider = i18nProvider;
        this.localeProvider = localeProvider;
        this.timeZoneProvider = timeZoneProvider;
        this.channelGroupTypeRegistry = channelGroupTypeRegistry;
        this.bundle = bundle;
        this.eventLogStore = new EventLogStore(storage, thing.getUID());
        this.sleeper = sleeper;
        this.texts = new BydTexts(this::text);
    }

    @Override
    public void initialize() {
        BydBatteryBoxConfiguration config = getConfigAs(BydBatteryBoxConfiguration.class);
        if (config.hostname.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.no-hostname");
            return;
        }
        if (config.refreshInterval < BydBatteryBoxConfiguration.MIN_REFRESH_INTERVAL || config.detailInterval < 0
                || config.eventLogInterval < 0 || config.connectionTimeout < 1) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.invalid-interval");
            return;
        }
        if (config.eventLogPages < BydBatteryBoxConfiguration.MIN_EVENT_LOG_PAGES) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.invalid-event-log-pages");
            return;
        }
        Instant eventLogFrom;
        try {
            eventLogFrom = eventLogFrom(config);
        } catch (DateTimeParseException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.invalid-event-log-from");
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        lastStates.clear();
        PollContext context = new PollContext(generation.incrementAndGet(), config, Instant.now());
        context.eventLogFrom = eventLogFrom;
        pollJob = executor.scheduleWithFixedDelay(() -> poll(context), INITIAL_DELAY_SECONDS, config.refreshInterval,
                TimeUnit.SECONDS);
    }

    @Override
    public void handleRemoval() {
        eventLogStore.remove();
        super.handleRemoval();
    }

    @Override
    public void dispose() {
        generation.incrementAndGet();
        ScheduledFuture<?> job = pollJob;
        pollJob = null;
        if (job != null) {
            // interrupt a running cycle, e.g. while it waits for a measurement to complete
            job.cancel(true);
        }
        BydConnection connection = activeConnection.get();
        if (connection != null) {
            connection.close();
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // all channels are read-only; a REFRESH (e.g. for a newly linked item) gets the last published state, the
        // battery itself is only read by the polling job
        if (command instanceof RefreshType) {
            State state = lastStates.get(channelUID);
            if (state != null) {
                updateState(channelUID, state);
            }
        }
    }

    private boolean isCurrent(PollContext context) {
        return context.generation == generation.get();
    }

    private void poll(PollContext context) {
        if (context.skipCycles > 0) {
            context.skipCycles--;
            logger.debug("Poll of {} skipped (backoff after {} failed cycle(s), {} more to skip)", getThing().getUID(),
                    context.failures, context.skipCycles);
            return;
        }
        try {
            try {
                attempt(context, "cycle");
            } catch (BydCommunicationException e) {
                if (context.failures > 0 || !isTransient(e)) {
                    throw e;
                }
                // a battery without internet access stops answering for about 15 s every 100 s; retry once after
                // such an outage instead of going offline (this is the binding's own pool, so blocking is acceptable)
                logger.debug("Retrying the poll of {} in {} s", getThing().getUID(), RETRY_DELAY_MILLIS / 1000);
                sleeper.sleep(RETRY_DELAY_MILLIS);
                if (isCurrent(context)) {
                    attempt(context, "retry");
                }
            }
        } catch (BydCommunicationException e) {
            handleFailure(context, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            // keep the scheduled job alive; an unexpected error must not stop polling
            logger.warn("Unexpected error while polling {}", getThing().getUID(), e);
        }
    }

    /**
     * Logs every connection attempt with its outcome and duration, to analyze when the battery is reachable.
     * UNREACHABLE means the connection could not be opened, BUSY that it was closed before the first reply, TIMEOUT
     * that a reply did not arrive in time.
     */
    private void attempt(PollContext context, String kind) throws BydCommunicationException, InterruptedException {
        long start = System.nanoTime();
        try {
            readBattery(context);
            logger.debug("Poll attempt ({}) of {}: OK in {} ms", kind, getThing().getUID(), elapsedMillis(start));
        } catch (BydCommunicationException e) {
            logger.debug("Poll attempt ({}) of {}: {} after {} ms: {}", kind, getThing().getUID(), e.getReason(),
                    elapsedMillis(start), e.getMessage());
            throw e;
        }
    }

    private static long elapsedMillis(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }

    private static boolean isTransient(BydCommunicationException e) {
        return e.getReason() == Reason.UNREACHABLE || e.getReason() == Reason.TIMEOUT;
    }

    private void readBattery(PollContext context) throws BydCommunicationException, InterruptedException {
        Instant now = Instant.now();
        BydBatteryBoxConfiguration config = context.config;
        boolean detailDue = isDue(context.lastDetail, config.detailInterval, config.refreshInterval, now);
        boolean eventsDue = isEventLogDue(context.lastEventLog, context.lastEventLogRequest, config.eventLogInterval,
                config.refreshInterval, now);
        BydConnection connection = BydConnection.open(config.hostname, config.port, config.connectionTimeout * 1000);
        activeConnection.set(connection);
        try (connection) {
            if (!isCurrent(context)) {
                return;
            }
            BydClient client = new BydClient(connection, sleeper);
            SystemInfo info = client.readIdentity();
            SystemStatus status = client.readStatus();
            if (!isCurrent(context)) {
                return;
            }
            applyIdentity(context, info);
            publishStatus(status, info);
            context.failures = 0;
            updateStatus(ThingStatus.ONLINE);

            if (detailDue && info.batteryType().hasCellDetails() && readDetails(context, client, info)) {
                context.lastDetail = now;
            }
            if (eventsDue && readEventLogs(context, client, info)) {
                context.lastEventLog = now;
            }
        } finally {
            // a newer cycle may already have registered its own connection
            activeConnection.compareAndSet(connection, null);
        }
    }

    /**
     * The event log is read at most every {@link #MIN_EVENT_LOG_SPACING} after the previous request, even a failed one:
     * the battery only starts at its newest page again after a pause of about two minutes, and returns the next older
     * page otherwise. A restart counts as such a request, because the battery does not know that openHAB is a new
     * instance and the one before it may have read the log moments ago.
     */
    static boolean isEventLogDue(@Nullable Instant lastRead, @Nullable Instant lastRequest, int intervalSeconds,
            int refreshSeconds, Instant now) {
        return isDue(lastRead, intervalSeconds, refreshSeconds, now)
                && (lastRequest == null || Duration.between(lastRequest, now).compareTo(MIN_EVENT_LOG_SPACING) >= 0);
    }

    /**
     * Interval steps are aligned to the polling cycle: a step is due if at least the interval minus half a cycle has
     * passed, so that an interval of n cycles really runs every n cycles.
     */
    private static boolean isDue(@Nullable Instant last, int intervalSeconds, int refreshSeconds, Instant now) {
        if (intervalSeconds <= 0) {
            return false;
        }
        return last == null
                || Duration.between(last, now).toMillis() >= intervalSeconds * 1000L - refreshSeconds * 500L;
    }

    private void handleFailure(PollContext context, BydCommunicationException e) {
        if (!isCurrent(context)) {
            return;
        }
        context.failures++;
        long maxSkip = Math.max(0, MAX_BACKOFF_SECONDS / context.config.refreshInterval - 1);
        context.skipCycles = Math.min(maxSkip, (1L << Math.min(context.failures - 1, 16)) - 1);
        logger.debug("Polling {} failed {} time(s) in a row; next attempt in {} cycle(s)", getThing().getUID(),
                context.failures, context.skipCycles + 1);
        String key = switch (e.getReason()) {
            case UNREACHABLE -> "offline.unreachable";
            case BUSY -> "offline.busy";
            case TIMEOUT -> "offline.timeout";
            case NOT_READY -> "offline.not-ready";
            case PROTOCOL -> "offline.protocol";
        };
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/" + key);
    }

    /**
     * @return {@code true} if all towers were read
     */
    private boolean readDetails(PollContext context, BydClient client, SystemInfo info)
            throws BydCommunicationException, InterruptedException {
        for (int tower = 1; tower <= info.towers(); tower++) {
            TowerData data;
            try {
                data = client.readTower(tower, info, context.config.readExtendedCells);
            } catch (BydCommunicationException e) {
                if (e.getReason() != BydCommunicationException.Reason.NOT_READY) {
                    throw e;
                }
                logger.debug("Cell measurement of tower {} not ready: {}", tower, e.getMessage());
                return false;
            }
            if (!isCurrent(context)) {
                return false;
            }
            publishTower(data, info);
        }
        update(GROUP_DIAGNOSTICS, CHANNEL_LAST_DETAIL_UPDATE, new DateTimeType(Instant.now()));
        return true;
    }

    private void publishTower(TowerData data, SystemInfo info) {
        String group = ChannelLayout.towerGroup(data.tower());
        update(group, CHANNEL_STATE_OF_CHARGE, new QuantityType<>(data.stateOfCharge(), Units.PERCENT));
        update(group, CHANNEL_STATE_OF_HEALTH, new QuantityType<>(data.stateOfHealth(), Units.PERCENT));
        update(group, CHANNEL_VOLTAGE, new QuantityType<>(data.voltage(), Units.VOLT));
        update(group, CHANNEL_OUTPUT_VOLTAGE, new QuantityType<>(data.outputVoltage(), Units.VOLT));
        update(group, CHANNEL_CURRENT, new QuantityType<>(data.current(), Units.AMPERE));
        update(group, CHANNEL_POWER, new QuantityType<>(
                data.current().multiply(data.outputVoltage()).setScale(0, RoundingMode.HALF_UP), Units.WATT));
        update(group, CHANNEL_CHARGED_ENERGY,
                new QuantityType<>(BigDecimal.valueOf(data.chargedEnergyWh(), 3), Units.KILOWATT_HOUR));
        update(group, CHANNEL_DISCHARGED_ENERGY,
                new QuantityType<>(BigDecimal.valueOf(data.dischargedEnergyWh(), 3), Units.KILOWATT_HOUR));
        update(group, CHANNEL_USABLE_CAPACITY, energy(towerCapacityWh(info), data.stateOfHealth()));
        update(group, CHANNEL_STORED_ENERGY,
                energy(towerCapacityWh(info), BigDecimal.valueOf(data.stateOfHealth()), data.stateOfCharge()));
        update(group, CHANNEL_EFFICIENCY,
                data.chargedEnergyWh() > 0
                        ? new QuantityType<>(
                                BigDecimal.valueOf(data.dischargedEnergyWh() * 100)
                                        .divide(BigDecimal.valueOf(data.chargedEnergyWh()), 1, RoundingMode.HALF_UP),
                                Units.PERCENT)
                        : UnDefType.UNDEF);
        update(group, CHANNEL_BALANCING_CELLS, new DecimalType(data.balancingCells()));
        int warningBits = data.warningBits1() | data.warningBits2() | data.warningBits3();
        update(group, CHANNEL_WARNING, OnOffType.from(warningBits != 0));
        update(group, CHANNEL_WARNINGS,
                new StringType(texts.towerWarnings(data.warningBits1(), data.warningBits2(), data.warningBits3())));
        update(group, CHANNEL_ERROR, OnOffType.from(data.errorBits() != 0));
        update(group, CHANNEL_ERRORS, new StringType(texts.towerErrors(data.errorBits())));

        List<Integer> cells = data.cellVoltages();
        CellStatistics cellStats = CellStatistics.of(cells, 0, cells.size());
        publishCellStatistics(group, cellStats);
        update(group, CHANNEL_MAX_CELL_VOLTAGE_CELL,
                cellStats == null ? UnDefType.UNDEF : new DecimalType(cellStats.maxPosition()));
        update(group, CHANNEL_MIN_CELL_VOLTAGE_CELL,
                cellStats == null ? UnDefType.UNDEF : new DecimalType(cellStats.minPosition()));

        List<Integer> temperatures = data.temperatures();
        CellStatistics tempStats = CellStatistics.of(temperatures, 0, temperatures.size());
        update(group, CHANNEL_MAX_CELL_TEMPERATURE,
                tempStats == null ? UnDefType.UNDEF : new QuantityType<>(tempStats.max(), SIUnits.CELSIUS));
        update(group, CHANNEL_MAX_CELL_TEMPERATURE_SENSOR,
                tempStats == null ? UnDefType.UNDEF : new DecimalType(tempStats.maxPosition()));
        update(group, CHANNEL_MIN_CELL_TEMPERATURE,
                tempStats == null ? UnDefType.UNDEF : new QuantityType<>(tempStats.min(), SIUnits.CELSIUS));
        update(group, CHANNEL_MIN_CELL_TEMPERATURE_SENSOR,
                tempStats == null ? UnDefType.UNDEF : new DecimalType(tempStats.minPosition()));
        update(group, CHANNEL_AVERAGE_CELL_TEMPERATURE,
                tempStats == null ? UnDefType.UNDEF : new QuantityType<>(tempStats.average(), SIUnits.CELSIUS));

        int cellsPerModule = info.batteryType().getCellsPerModule();
        int sensorsPerModule = info.batteryType().getTemperatureSensorsPerModule();
        for (int module = 1; module <= info.modulesPerTower(); module++) {
            String moduleGroup = ChannelLayout.moduleGroup(data.tower(), module);
            int firstCell = (module - 1) * cellsPerModule;
            CellStatistics moduleStats = CellStatistics.of(cells, firstCell, firstCell + cellsPerModule);
            publishCellStatistics(moduleGroup, moduleStats);
            update(moduleGroup, CHANNEL_VOLTAGE, moduleStats == null ? UnDefType.UNDEF
                    : new QuantityType<>(BigDecimal.valueOf(moduleStats.sum(), 3), Units.VOLT));
            update(moduleGroup, CHANNEL_MAX_CELL_VOLTAGE_CELL,
                    moduleStats == null ? UnDefType.UNDEF : new DecimalType(moduleStats.maxPosition() - firstCell));
            update(moduleGroup, CHANNEL_MIN_CELL_VOLTAGE_CELL,
                    moduleStats == null ? UnDefType.UNDEF : new DecimalType(moduleStats.minPosition() - firstCell));
            int lastCell = firstCell + cellsPerModule;
            // the balancing flags of a module are only known if all its cells were read
            if (lastCell <= cells.size()) {
                List<Integer> balancing = data.balancingCellNumbers().stream()
                        .filter(number -> number > firstCell && number <= lastCell).map(number -> number - firstCell)
                        .toList();
                update(moduleGroup, CHANNEL_BALANCING_CELLS, new DecimalType(balancing.size()));
                update(moduleGroup, CHANNEL_BALANCING_CELL_NUMBERS, new StringType(texts.cellNumbers(balancing)));
            } else {
                update(moduleGroup, CHANNEL_BALANCING_CELLS, UnDefType.UNDEF);
                update(moduleGroup, CHANNEL_BALANCING_CELL_NUMBERS, UnDefType.UNDEF);
            }
            for (int i = 0; i < cellsPerModule; i++) {
                int index = firstCell + i;
                update(moduleGroup, CHANNEL_CELL_VOLTAGE_PREFIX + twoDigits(i + 1),
                        index < cells.size() ? new QuantityType<>(cells.get(index), MILLIVOLT) : UnDefType.UNDEF);
            }
            int firstSensor = (module - 1) * sensorsPerModule;
            CellStatistics moduleTemps = CellStatistics.of(temperatures, firstSensor, firstSensor + sensorsPerModule);
            update(moduleGroup, CHANNEL_MAX_CELL_TEMPERATURE,
                    moduleTemps == null ? UnDefType.UNDEF : new QuantityType<>(moduleTemps.max(), SIUnits.CELSIUS));
            update(moduleGroup, CHANNEL_MAX_CELL_TEMPERATURE_SENSOR,
                    moduleTemps == null ? UnDefType.UNDEF : new DecimalType(moduleTemps.maxPosition() - firstSensor));
            update(moduleGroup, CHANNEL_MIN_CELL_TEMPERATURE,
                    moduleTemps == null ? UnDefType.UNDEF : new QuantityType<>(moduleTemps.min(), SIUnits.CELSIUS));
            update(moduleGroup, CHANNEL_MIN_CELL_TEMPERATURE_SENSOR,
                    moduleTemps == null ? UnDefType.UNDEF : new DecimalType(moduleTemps.minPosition() - firstSensor));
            update(moduleGroup, CHANNEL_AVERAGE_CELL_TEMPERATURE,
                    moduleTemps == null ? UnDefType.UNDEF : new QuantityType<>(moduleTemps.average(), SIUnits.CELSIUS));
            for (int i = 0; i < sensorsPerModule; i++) {
                int index = firstSensor + i;
                update(moduleGroup, CHANNEL_CELL_TEMPERATURE_PREFIX + twoDigits(i + 1),
                        index < temperatures.size() ? new QuantityType<>(temperatures.get(index), SIUnits.CELSIUS)
                                : UnDefType.UNDEF);
            }
        }

        updateProperty(String.format(PROPERTY_TOWER_SERIAL_NUMBER, data.tower()), data.serialNumber());
        updateProperty(String.format(PROPERTY_TOWER_FIRMWARE, data.tower()),
                data.bmsFirmwareA() + " / " + data.bmsFirmwareB());
    }

    private void publishCellStatistics(String group, @Nullable CellStatistics stats) {
        if (stats == null) {
            update(group, CHANNEL_MAX_CELL_VOLTAGE, UnDefType.UNDEF);
            update(group, CHANNEL_MIN_CELL_VOLTAGE, UnDefType.UNDEF);
            update(group, CHANNEL_AVERAGE_CELL_VOLTAGE, UnDefType.UNDEF);
            update(group, CHANNEL_CELL_VOLTAGE_SPREAD, UnDefType.UNDEF);
            return;
        }
        update(group, CHANNEL_MAX_CELL_VOLTAGE, new QuantityType<>(stats.max(), MILLIVOLT));
        update(group, CHANNEL_MIN_CELL_VOLTAGE, new QuantityType<>(stats.min(), MILLIVOLT));
        update(group, CHANNEL_AVERAGE_CELL_VOLTAGE, new QuantityType<>(stats.average(), MILLIVOLT));
        update(group, CHANNEL_CELL_VOLTAGE_SPREAD, new QuantityType<>(stats.spread(), MILLIVOLT));
    }

    /**
     * @return {@code true} if all units were read
     */
    private boolean readEventLogs(PollContext context, BydClient client, SystemInfo info)
            throws BydCommunicationException, InterruptedException {
        if (!context.positionsLoaded) {
            EventLogStore.Stored stored = eventLogStore.load(info.serialNumber());
            context.eventTracker.restore(stored.positions(), stored.recovered());
            // what was loaded counts as saved, so that an unchanged position is not written back on every start
            context.savedPositions = stored.positions();
            context.savedRecovered = stored.recovered();
            context.savedClockOffset = stored.clockOffset();
            context.pinnedOffset = stored.clockOffset();
            context.positionsLoaded = true;
        }
        Map<Integer, EventTracker.Reading> logs = new LinkedHashMap<>();
        // reading a whole log takes about three seconds per page, so only one unit recovers its history per cycle
        int pages = context.config.eventLogPages;
        Instant from = context.eventLogFrom;
        Duration offset = eventOffset(context);
        EventTracker.Limit limit = from == null ? null : new EventTracker.Limit(from, offset);
        int historyUnit = context.eventTracker.nextHistoryUnit(info.towers(), this::linkedHistoryChannels, pages, from);
        if (historyUnit >= 0) {
            logger.debug("Reading up to {} page(s) of the event log of unit {} of {} back to {} to recover {}", pages,
                    historyUnit, getThing().getUID(), from == null ? "its end" : from,
                    linkedHistoryChannels(historyUnit));
        }
        try {
            for (int unit = EventRecord.UNIT_BMU; unit <= info.towers(); unit++) {
                int logUnit = unit;
                try {
                    EventTracker.Reading reading = context.eventTracker.collect(unit, pages, unit == historyUnit, limit,
                            () -> client.readEventLog(logUnit));
                    if (reading.usable()) {
                        logger.debug("Event log of unit {} of {} returned {} entry(s)", unit, getThing().getUID(),
                                reading.entries().size());
                    } else {
                        logger.debug("Event log of unit {} of {} did not start at its newest page, reading it again",
                                unit, getThing().getUID());
                    }
                    logs.put(unit, reading);
                } catch (BydCommunicationException e) {
                    if (e.getReason() != BydCommunicationException.Reason.NOT_READY) {
                        throw e;
                    }
                    logger.debug("Event log of unit {} not ready: {}", unit, e.getMessage());
                    return false;
                }
                if (!isCurrent(context)) {
                    return false;
                }
            }
        } finally {
            // every request moves the battery's read position one page back, even one that failed
            context.lastEventLogRequest = Instant.now();
        }
        // the links are read here, not when the unit was selected: publishing is what delivers a history, reading a
        // log can take the better part of an hour, and a channel linked or unlinked in between receives it or does
        // not, whatever it was when the unit was selected
        EventTracker.Recovery recovery = historyUnit < 0 ? null
                : new EventTracker.Recovery(linkedHistoryChannels(historyUnit), pages, from);
        // the tracker only advances once all units were read, so that an aborted cycle loses no events
        List<EventRecord> fresh = new ArrayList<>();
        List<EventRecord> history = new ArrayList<>();
        EventRecord newest = null;
        for (Map.Entry<Integer, EventTracker.Reading> log : logs.entrySet()) {
            List<EventRecord> records = log.getValue().entries();
            EventTracker.Update update = context.eventTracker.update(log.getKey(), log.getValue(),
                    log.getKey() == historyUnit ? recovery : null);
            fresh.addAll(update.fresh());
            history.addAll(update.history());
            if (!records.isEmpty()
                    && (newest == null || records.getFirst().getTimestamp().isAfter(newest.getTimestamp()))) {
                newest = records.getFirst();
            }
        }
        fresh.sort(BY_TIME);
        history.sort(BY_TIME);
        publishEvents(fresh, history, newest, offset);
        // only a read that published its entries advances the position a later run continues from
        Map<Integer, EventRecord> positions = context.eventTracker.newestSeen();
        Map<Integer, EventTracker.Recovery> recovered = context.eventTracker.recoveredUnits();
        Duration pinned = context.pinnedOffset;
        // the correction has to reach the storage even if nothing else changed, or the next run pins another one
        if (!positions.equals(context.savedPositions) || !recovered.equals(context.savedRecovered)
                || !Objects.equals(pinned, context.savedClockOffset)) {
            eventLogStore.save(info.serialNumber(), pinned, positions, recovered);
            context.savedPositions = positions;
            context.savedRecovered = recovered;
            context.savedClockOffset = pinned;
        }
        return true;
    }

    /**
     * Updates the last event channels to the newest entry and publishes the history before triggering, so that both
     * are current when rules run. With several new entries, the channels describe the newest one; the trigger payloads
     * describe each entry.
     *
     * @param fresh the entries not reported before, oldest first across all units
     * @param history the entries to publish as a time series, oldest first across all units
     */
    void publishEvents(List<EventRecord> fresh, List<EventRecord> history, @Nullable EventRecord newest,
            Duration clockOffset) {
        if (newest != null) {
            update(GROUP_EVENTS, CHANNEL_LAST_EVENT, new StringType(texts.event(newest)));
            update(GROUP_EVENTS, CHANNEL_LAST_EVENT_TIME, new DateTimeType(eventTime(newest, clockOffset)));
        }
        publishHistory(history, clockOffset);
        for (EventRecord record : fresh) {
            triggerChannel(new ChannelUID(thing.getUID(), GROUP_EVENTS, CHANNEL_EVENT), texts.eventId(record));
            triggerChannel(new ChannelUID(thing.getUID(), GROUP_EVENTS, CHANNEL_EVENT_DETAILS),
                    texts.eventDetails(record, eventTime(record, clockOffset).atZone(timeZoneProvider.getTimeZone())));
        }
    }

    /**
     * The history of a unit only reaches a persistence service through a linked item. Publishing it while no item is
     * linked would drop it, which is what happens while a thing is being set up: the first reading of the log
     * follows the first status reading within seconds, long before the items of the thing exist. The channels a
     * history was published to are therefore remembered, so that a channel linked later is filled from a new
     * reading. {@code events#last-event} carries the entries of every unit, so linking it says nothing about the own
     * code channel of a unit.
     *
     * @return the channels the history of the unit would reach, i.e. those an item is linked to
     */
    private Set<String> linkedHistoryChannels(int unit) {
        Set<String> linked = new LinkedHashSet<>();
        addIfLinked(linked, new ChannelUID(thing.getUID(), GROUP_EVENTS, CHANNEL_LAST_EVENT));
        if (unit == EventRecord.UNIT_BMU) {
            addIfLinked(linked, new ChannelUID(thing.getUID(), GROUP_EVENTS, CHANNEL_BMU_EVENT));
            addIfLinked(linked, new ChannelUID(thing.getUID(), GROUP_EVENTS, CHANNEL_SYSTEM_STATE));
        } else {
            addIfLinked(linked, new ChannelUID(thing.getUID(), ChannelLayout.towerGroup(unit), CHANNEL_TOWER_EVENT));
        }
        return linked;
    }

    private void addIfLinked(Set<String> linked, ChannelUID channelUID) {
        if (isLinked(channelUID)) {
            linked.add(channelUID.getId());
        }
    }

    /**
     * Publishes the entries as a time series per channel, so that a persistence service records each entry at the
     * time the battery logged it instead of the time openHAB read it. {@link TimeSeries.Policy#ADD} is used because
     * the log only grows: re-reading a log after a restart offers the same entries at the same times again, which a
     * persistence service keeps as one value per time, while replacing the window would also drop everything else
     * recorded in it.
     * <p>
     * Only a {@code ModifiablePersistenceService} stores a time series, and only for an item with the {@code
     * everyUpdate} or {@code forecast} strategy.
     */
    private void publishHistory(List<EventRecord> history, Duration clockOffset) {
        if (history.isEmpty()) {
            return;
        }
        Map<ChannelUID, TimeSeries> series = new LinkedHashMap<>();
        Map<ChannelUID, State> current = new LinkedHashMap<>();
        Map<ChannelUID, Instant> published = new HashMap<>();
        ChannelUID lastEvent = new ChannelUID(thing.getUID(), GROUP_EVENTS, CHANNEL_LAST_EVENT);
        ChannelUID systemState = new ChannelUID(thing.getUID(), GROUP_EVENTS, CHANNEL_SYSTEM_STATE);
        for (EventRecord record : history) {
            Instant time = eventTime(record, clockOffset);
            ChannelUID code = record.isBmu() ? new ChannelUID(thing.getUID(), GROUP_EVENTS, CHANNEL_BMU_EVENT)
                    : new ChannelUID(thing.getUID(), ChannelLayout.towerGroup(record.getUnit()), CHANNEL_TOWER_EVENT);
            add(series, published, current, code, time, new DecimalType(record.getCode()));
            // the last event channels are updated from the newest entry of all units, so only the series is built here
            add(series, published, null, lastEvent, time, new StringType(texts.event(record)));
            texts.recordedSystemState(record)
                    .ifPresent(state -> add(series, published, current, systemState, time, new DecimalType(state)));
        }
        // the entries are ordered by time, so the last value of a channel is its current one
        current.forEach(this::update);
        series.forEach(this::sendTimeSeries);
        if (logger.isDebugEnabled()) {
            logger.debug("Published {} event log entries of {} from {} to {} as a time series on {}", history.size(),
                    getThing().getUID(), eventTime(history.getFirst(), clockOffset),
                    eventTime(history.getLast(), clockOffset),
                    series.keySet().stream().map(ChannelUID::getId).toList());
        }
    }

    /**
     * Adds one entry to the series of a channel. The battery logs whole seconds, so several entries of a unit can
     * carry the same time, and a {@link TimeSeries} keeps one entry per timestamp. An entry that would land on the
     * time of the previous one is therefore moved a millisecond further, which keeps every entry and the order the
     * battery logged them in. Requires the entries to be passed oldest first.
     *
     * @param current also remembers the state as the newest one of the channel, unless {@code null}
     */
    private static void add(Map<ChannelUID, TimeSeries> series, Map<ChannelUID, Instant> published,
            @Nullable Map<ChannelUID, State> current, ChannelUID channel, Instant time, State state) {
        Instant previous = published.get(channel);
        Instant at = previous == null || time.isAfter(previous) ? time : previous.plusMillis(1);
        published.put(channel, at);
        TimeSeries channelSeries = series.get(channel);
        if (channelSeries == null) {
            channelSeries = new TimeSeries(TimeSeries.Policy.ADD);
            series.put(channel, channelSeries);
        }
        channelSeries.add(at, state);
        if (current != null) {
            current.put(channel, state);
        }
    }

    /**
     * Converts the time of an entry, which the battery reports without a time zone, with the correction the event
     * times of this battery are pinned to.
     */
    private static Instant eventTime(EventRecord record, Duration offset) {
        return record.getTimestamp().toInstant(ZoneOffset.UTC).minusSeconds(offset.toSeconds());
    }

    /**
     * The whole seconds the event times of this battery are corrected by: the offset of its clock against openHAB,
     * measured once and then kept for as long as the position is kept.
     * <p>
     * The offset is not measured again, although the battery clock moves: an entry read a second time has to keep
     * the time it was published with, because a persistence service stores an entry at another time next to the one
     * it already holds instead of over it, and a reading that recovers a history publishes every entry of the log
     * again. A measurement cannot be repeated with that result, as the battery clock has a resolution of one second
     * and the offset is measured against {@link Instant#now()}, so even a battery whose clock never moved yields a
     * value that differs between two readings.
     * <p>
     * The correction is therefore only as good as the clock was when it was pinned, and it says nothing about the
     * clock of years ago that wrote the oldest entries of a log. It is kept small by synchronising the battery clock
     * before the binding reads the battery for the first time, which the README asks for; the deviation is reported
     * once if it is larger than {@link #MAX_CLOCK_DEVIATION}.
     */
    /**
     * Reads the configured oldest entry a history may reach, which is a date and time of the openHAB time zone or
     * one that names its own offset.
     *
     * @return the limit, or {@code null} if none is configured
     * @throws DateTimeParseException if the configured text is not a date and time
     */
    private @Nullable Instant eventLogFrom(BydBatteryBoxConfiguration config) {
        String text = config.eventLogFrom.trim();
        if (text.isEmpty()) {
            return null;
        }
        TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(text, ZonedDateTime::from,
                LocalDateTime::from);
        return parsed instanceof ZonedDateTime zoned ? zoned.toInstant()
                : ((LocalDateTime) parsed).atZone(timeZoneProvider.getTimeZone()).toInstant();
    }

    Duration eventOffset(PollContext context) {
        Duration measured = context.measuredOffset;
        Duration pinned = context.pinnedOffset;
        if (pinned != null) {
            if (measured != null && !context.offsetDeviationLogged
                    && measured.minus(pinned).abs().compareTo(MAX_CLOCK_DEVIATION) > 0) {
                context.offsetDeviationLogged = true;
                logger.warn(
                        "The clock of {} deviates by {} s from openHAB, but its event times are corrected by the {} s pinned earlier. Synchronise the battery clock and create the Thing again to pin the new value; the entries already stored keep their times.",
                        getThing().getUID(), measured.toSeconds(), pinned.toSeconds());
            }
            return pinned;
        }
        if (measured == null) {
            // the battery reports no clock, so there is no offset to correct with and none to pin
            return Duration.ZERO;
        }
        pinned = Duration.ofSeconds(Math.round(measured.toMillis() / 1000d));
        context.pinnedOffset = pinned;
        if (pinned.abs().compareTo(MAX_CLOCK_DEVIATION) > 0) {
            logger.warn(
                    "The clock of {} deviates by {} s from openHAB. Its event log is filed with that correction for as long as this Thing exists, and the entries already stored cannot be corrected afterwards. Synchronise the battery clock and create the Thing again to pin a new correction.",
                    getThing().getUID(), pinned.toSeconds());
        } else {
            logger.debug("Event times of {} are corrected by {} s from here on", getThing().getUID(),
                    pinned.toSeconds());
        }
        return pinned;
    }

    private void applyIdentity(PollContext context, SystemInfo info) {
        Map<String, String> properties = new HashMap<>(editProperties());
        properties.put(Thing.PROPERTY_SERIAL_NUMBER, info.serialNumber());
        properties.put(Thing.PROPERTY_MODEL_ID,
                info.batteryType() == BatteryType.UNSUPPORTED ? "unknown (" + info.batteryTypeCode() + ")"
                        : info.batteryType().name());
        properties.put(Thing.PROPERTY_FIRMWARE_VERSION, info.activeBmuFirmware());
        properties.put(PROPERTY_BMU_FIRMWARE_A, info.bmuFirmwareA());
        properties.put(PROPERTY_BMU_FIRMWARE_B, info.bmuFirmwareB());
        properties.put(PROPERTY_BMS_FIRMWARE, info.bmsFirmware() + "-" + info.activeBmsSection());
        properties.put(PROPERTY_TOWERS, String.valueOf(info.towers()));
        properties.put(PROPERTY_MODULES_PER_TOWER, String.valueOf(info.modulesPerTower()));
        properties.put(PROPERTY_CELLS_PER_MODULE, String.valueOf(info.batteryType().getCellsPerModule()));
        properties.put(PROPERTY_TEMPERATURE_SENSORS_PER_MODULE,
                String.valueOf(info.batteryType().getTemperatureSensorsPerModule()));
        properties.put(PROPERTY_INVERTER_TYPE, inverter(info));
        properties.put(PROPERTY_APPLICATION, named(APPLICATIONS, info.application()));
        properties.put(PROPERTY_PHASE, named(PHASES, info.phase()));
        int nominalCapacityWh = info.towers() * towerCapacityWh(info);
        if (nominalCapacityWh > 0) {
            properties.put(PROPERTY_NOMINAL_CAPACITY,
                    BigDecimal.valueOf(nominalCapacityWh, 3).stripTrailingZeros().toPlainString() + " kWh");
        } else {
            properties.remove(PROPERTY_NOMINAL_CAPACITY);
        }
        if (!properties.equals(editProperties())) {
            updateProperties(properties);
        }

        if (!info.batteryType().hasCellDetails() && !context.unsupportedTypeLogged) {
            context.unsupportedTypeLogged = true;
            logger.info("Battery type code {} of {} has no known cell layout; cell details are not available",
                    info.batteryTypeCode(), getThing().getUID());
        }
        String topology = info.batteryType() + "/" + info.towers() + "/" + info.modulesPerTower();
        // an incomplete reconciliation is repeated with the next reading instead of being remembered as done
        if (!topology.equals(context.topology) && reconcileChannels(info)) {
            context.topology = topology;
        }

        LocalDateTime clock = info.clock();
        if (clock != null) {
            Duration measured = Duration.between(Instant.now(), clock.toInstant(ZoneOffset.UTC));
            context.measuredOffset = measured;
            update(GROUP_DIAGNOSTICS, CHANNEL_BMU_CLOCK_OFFSET, new QuantityType<>(measured.toSeconds(), Units.SECOND));
        } else {
            context.measuredOffset = null;
            update(GROUP_DIAGNOSTICS, CHANNEL_BMU_CLOCK_OFFSET, UnDefType.UNDEF);
        }
    }

    /**
     * Removes the channels of towers, modules, cells and sensors that do not exist, and adds back missing channels of
     * the static groups and of the reported topology (e.g. after a module was added). Idempotent: the Thing is only
     * updated if channels need to be removed or added.
     *
     * @return whether every type the groups need was available, so that the result is complete; openHAB reports that
     *         the types of a binding that was just installed can take over two minutes to appear
     */
    private boolean reconcileChannels(SystemInfo info) {
        ThingHandlerCallback callback = getCallback();
        if (callback == null) {
            return false;
        }
        boolean complete = true;
        Set<ChannelUID> present = new HashSet<>();
        thing.getChannels().forEach(c -> present.add(c.getUID()));
        List<Channel> missing = new ArrayList<>();
        Set<ChannelUID> defined = new HashSet<>();
        Set<String> knownGroups = new HashSet<>();
        Map<String, ChannelGroupTypeUID> groups = new LinkedHashMap<>();
        groups.put(GROUP_STATUS, GROUP_TYPE_STATUS);
        groups.put(GROUP_EVENTS, GROUP_TYPE_EVENTS);
        groups.put(GROUP_DIAGNOSTICS, GROUP_TYPE_DIAGNOSTICS);
        for (String group : ChannelLayout.groups(info)) {
            groups.put(group, group.contains(GROUP_MODULE_INFIX) ? GROUP_TYPE_MODULE : GROUP_TYPE_TOWER);
        }
        for (Map.Entry<String, ChannelGroupTypeUID> entry : groups.entrySet()) {
            String group = entry.getKey();
            ChannelGroupUID groupUID = new ChannelGroupUID(thing.getUID(), group);
            ChannelGroupType groupType = channelGroupTypeRegistry.getChannelGroupType(entry.getValue());
            if (groupType == null) {
                complete = false;
                continue;
            }
            knownGroups.add(group);
            // the definitions of the group type, not the builders: a channel whose channel type the registry does
            // not hold yet is silently left out of the builders, and must not count as a channel that was dropped
            List<ChannelDefinition> definitions = groupType.getChannelDefinitions();
            definitions.forEach(definition -> defined.add(new ChannelUID(groupUID, definition.getId())));
            List<ChannelBuilder> builders = callback.createChannelBuilders(groupUID, entry.getValue());
            complete &= builders.size() == definitions.size();
            for (ChannelBuilder builder : builders) {
                Channel channel = builder.build();
                if (!present.contains(channel.getUID()) && exists(channel.getUID(), info)) {
                    missing.add(channel);
                }
            }
        }
        // a channel of a group the binding fills that its group type does not describe was renamed or dropped by an
        // earlier version of the binding; it keeps a channel type that does not exist, which openHAB cannot resolve
        List<Channel> obsolete = thing.getChannels().stream().filter(c -> !exists(c.getUID(), info)
                || (knownGroups.contains(c.getUID().getGroupId()) && !defined.contains(c.getUID()))).toList();
        if (!obsolete.isEmpty() || !missing.isEmpty()) {
            logger.debug("Adapting channels of {} to {} tower(s) with {} {} module(s): removing {}, adding {}",
                    thing.getUID(), info.towers(), info.modulesPerTower(), info.batteryType(), obsolete.size(),
                    missing.size());
            // ThingBuilder.withChannels() would replace all channels; add the missing ones individually
            ThingBuilder builder = editThing().withoutChannels(obsolete);
            missing.forEach(builder::withChannel);
            updateThing(builder.build());
        }
        return complete;
    }

    private static boolean exists(ChannelUID uid, SystemInfo info) {
        String group = uid.getGroupId();
        return group == null || ChannelLayout.exists(group, uid.getIdWithoutGroup(), info);
    }

    private static String twoDigits(int number) {
        return String.format("%02d", number);
    }

    private static String inverter(SystemInfo info) {
        int type = info.inverterType();
        return info.batteryType().hasCellDetails() && type < HV_INVERTERS.length
                ? HV_INVERTERS[type] + " (" + type + ")"
                : String.valueOf(type);
    }

    /**
     * @return the name with the raw value, e.g. {@code On Grid (1)}, or only the raw value if it has no name
     */
    private static String named(String[] names, int value) {
        return value < names.length ? names[value] + " (" + value + ")" : String.valueOf(value);
    }

    private static int towerCapacityWh(SystemInfo info) {
        return info.modulesPerTower() * info.batteryType().getModuleCapacityWh();
    }

    /**
     * @return the capacity scaled by the given percentages, in kWh with 10 Wh resolution, or {@code UNDEF} if the
     *         capacity is not known
     */
    private static State energy(int capacityWh, int... percents) {
        return energy(capacityWh, Arrays.stream(percents).mapToObj(BigDecimal::valueOf).toArray(BigDecimal[]::new));
    }

    private static State energy(int capacityWh, BigDecimal... percents) {
        if (capacityWh <= 0) {
            return UnDefType.UNDEF;
        }
        BigDecimal wh = BigDecimal.valueOf(capacityWh);
        for (BigDecimal percent : percents) {
            wh = wh.multiply(percent).movePointLeft(2);
        }
        return new QuantityType<>(wh.movePointLeft(3).setScale(2, RoundingMode.HALF_UP), Units.KILOWATT_HOUR);
    }

    private void publishStatus(SystemStatus status, SystemInfo info) {
        update(GROUP_STATUS, CHANNEL_STATE_OF_CHARGE, new QuantityType<>(status.stateOfCharge(), Units.PERCENT));
        update(GROUP_STATUS, CHANNEL_STATE_OF_HEALTH, new QuantityType<>(status.stateOfHealth(), Units.PERCENT));
        update(GROUP_STATUS, CHANNEL_VOLTAGE, new QuantityType<>(status.voltage(), Units.VOLT));
        update(GROUP_STATUS, CHANNEL_OUTPUT_VOLTAGE, new QuantityType<>(status.outputVoltage(), Units.VOLT));
        update(GROUP_STATUS, CHANNEL_CURRENT, new QuantityType<>(status.current(), Units.AMPERE));
        update(GROUP_STATUS, CHANNEL_POWER, new QuantityType<>(
                status.current().multiply(status.outputVoltage()).setScale(0, RoundingMode.HALF_UP), Units.WATT));
        update(GROUP_STATUS, CHANNEL_MAX_CELL_VOLTAGE, new QuantityType<>(status.maxCellVoltage(), Units.VOLT));
        update(GROUP_STATUS, CHANNEL_MIN_CELL_VOLTAGE, new QuantityType<>(status.minCellVoltage(), Units.VOLT));
        update(GROUP_STATUS, CHANNEL_CELL_VOLTAGE_SPREAD, new QuantityType<>(status.maxCellVoltage()
                .subtract(status.minCellVoltage()).movePointRight(3).setScale(0, RoundingMode.HALF_UP), MILLIVOLT));
        update(GROUP_STATUS, CHANNEL_MAX_CELL_TEMPERATURE,
                new QuantityType<>(status.maxCellTemperature(), SIUnits.CELSIUS));
        update(GROUP_STATUS, CHANNEL_MIN_CELL_TEMPERATURE,
                new QuantityType<>(status.minCellTemperature(), SIUnits.CELSIUS));
        update(GROUP_STATUS, CHANNEL_BMU_TEMPERATURE, new QuantityType<>(status.bmuTemperature(), SIUnits.CELSIUS));
        update(GROUP_STATUS, CHANNEL_CHARGED_ENERGY, new QuantityType<>(status.chargedEnergy(), Units.KILOWATT_HOUR));
        update(GROUP_STATUS, CHANNEL_DISCHARGED_ENERGY,
                new QuantityType<>(status.dischargedEnergy(), Units.KILOWATT_HOUR));
        update(GROUP_STATUS, CHANNEL_EFFICIENCY,
                status.chargedEnergy().signum() > 0
                        ? new QuantityType<>(status.dischargedEnergy().multiply(BigDecimal.valueOf(100))
                                .divide(status.chargedEnergy(), 1, RoundingMode.HALF_UP), Units.PERCENT)
                        : UnDefType.UNDEF);
        int nominalCapacityWh = info.towers() * towerCapacityWh(info);
        update(GROUP_STATUS, CHANNEL_USABLE_CAPACITY, energy(nominalCapacityWh, status.stateOfHealth()));
        update(GROUP_STATUS, CHANNEL_STORED_ENERGY,
                energy(nominalCapacityWh, status.stateOfHealth(), status.stateOfCharge()));
        update(GROUP_STATUS, CHANNEL_ERROR, OnOffType.from(status.errorBits() != 0));
        update(GROUP_STATUS, CHANNEL_ERRORS, new StringType(texts.systemErrors(status.errorBits())));
        updateProperty(PROPERTY_PARAMETER_TABLE, status.parameterTable());
    }

    private void update(String group, String channel, State state) {
        update(new ChannelUID(thing.getUID(), group, channel), state);
    }

    private void update(ChannelUID channelUID, State state) {
        lastStates.put(channelUID, state);
        updateState(channelUID, state);
    }

    private String text(String key, String defaultText, Object... arguments) {
        String text = i18nProvider.getText(bundle, key, null, localeProvider.getLocale(), arguments);
        return text != null ? text : MessageFormat.format(defaultText, arguments);
    }
}
