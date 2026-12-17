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
package org.openhab.binding.mhiwfrac.internal.handler;

import static org.openhab.binding.mhiwfrac.internal.MhiWfracBindingConstants.*;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.mhiwfrac.internal.MhiWfracConfiguration;
import org.openhab.binding.mhiwfrac.internal.protocol.AccountMode;
import org.openhab.binding.mhiwfrac.internal.protocol.AirconStatCodec;
import org.openhab.binding.mhiwfrac.internal.protocol.AirconState;
import org.openhab.binding.mhiwfrac.internal.protocol.Changes;
import org.openhab.binding.mhiwfrac.internal.protocol.HttpWfracTransport;
import org.openhab.binding.mhiwfrac.internal.protocol.WfracClient;
import org.openhab.binding.mhiwfrac.internal.protocol.WfracDevice;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

/**
 * Handler of one WF-RAC indoor unit.
 *
 * Commands arriving within {@value #COMMAND_DEBOUNCE_MS} ms are combined into one setAirconStat
 * (the unit always takes a full state block).
 *
 * The module handles one request at a time and needs a pause between requests, so talking to it blocks. That
 * work runs on the binding's virtual threads ({@code io}); openHAB's shared scheduler only times the jobs.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public class MhiWfracHandler extends BaseThingHandler {
    private static final long COMMAND_DEBOUNCE_MS = 300;

    private final Logger logger = LoggerFactory.getLogger(MhiWfracHandler.class);
    private final TimeZoneProvider timeZoneProvider;
    private final HttpClient httpClient;
    private final Storage<String> storage;
    private final Executor io;
    private final Gson gson = new GsonBuilder().disableHtmlEscaping().create();
    /** Guards {@link #start()} and {@link #stop()}; the handler itself is locked by the framework. */
    private final Object lifecycleLock = new Object();
    private final Object pendingLock = new Object();
    /**
     * A poll is running. Further polls are skipped meanwhile: REFRESH commands for all linked channels arrive at
     * once, and a slow unit must not pile up polls.
     */
    private final AtomicBoolean polling = new AtomicBoolean();

    private volatile @Nullable WfracDevice device;
    private volatile @Nullable ScheduledFuture<?> pollJob;
    /**
     * Set by {@link #dispose()}: work that arrives late (a queued command or REFRESH) must not start polling
     * again.
     */
    private volatile boolean disposed;
    /**
     * Set by {@link #handleRemoval()}: nothing may be written to the storage or the thing any more, so that no
     * data of the removed thing is left behind.
     */
    private volatile boolean removing;
    private @Nullable ScheduledFuture<?> commandJob;
    private @Nullable Changes pending;

    public MhiWfracHandler(Thing thing, TimeZoneProvider timeZoneProvider, HttpClient httpClient,
            Storage<String> storage, Executor io) {
        super(thing);
        this.timeZoneProvider = timeZoneProvider;
        this.httpClient = httpClient;
        this.storage = storage;
        this.io = io;
    }

    @Override
    public void initialize() {
        disposed = false;
        updateStatus(ThingStatus.UNKNOWN);
        // a configuration change calls dispose() and initialize(); stop() makes sure only one poll job runs
        stop();
        start();
    }

    @Override
    public void dispose() {
        disposed = true;
        stop();
    }

    private void start() {
        synchronized (lifecycleLock) {
            if (disposed) {
                return;
            }
            MhiWfracConfiguration cfg = getConfigAs(MhiWfracConfiguration.class);
            if (cfg.host.isBlank()) {
                updateStatus(ThingStatusDetail.OFFLINE.CONFIGURATION_ERROR, "@text/offline.conf-error-host-missing");
                return;
            }
            int refresh = Math.max(10, cfg.refreshInterval);
            int timeoutMs = Math.max(2, cfg.timeout) * 1000;
            StorageStore store = new StorageStore();
            String operatorId = cfg.operatorId.trim();
            if (!operatorId.isEmpty()) {
                // the configured ID wins and is the binding's own
                store.put(Map.of(WfracDevice.K_OPERATOR_ID, operatorId, WfracDevice.K_OPERATOR_BORROWED, "false"));
            } else {
                operatorId = nz(store.get(WfracDevice.K_OPERATOR_ID));
            }
            if (operatorId.isEmpty()) {
                // Derived from the thing UID: the same name after the stored data was lost.
                operatorId = UUID.nameUUIDFromBytes(("mhiwfrac:" + thing.getUID()).getBytes(StandardCharsets.UTF_8))
                        .toString();
            }
            String airconId = nz(store.get(WfracDevice.K_AIRCON_ID));
            device = new WfracDevice(new HttpWfracTransport(httpClient, cfg.host.trim(), cfg.port), store, airconId,
                    operatorId, timeoutMs, timeZoneProvider.getTimeZone().getId());
            pollJob = scheduler.scheduleWithFixedDelay(() -> runIo(this::pollCycle), 0, refresh, TimeUnit.SECONDS);
        }
    }

    private void stop() {
        synchronized (lifecycleLock) {
            ScheduledFuture<?> job = pollJob;
            if (job != null) {
                job.cancel(true);
                pollJob = null;
            }
            synchronized (pendingLock) {
                ScheduledFuture<?> cmd = commandJob;
                if (cmd != null) {
                    cmd.cancel(false);
                    commandJob = null;
                }
                pending = null;
            }
            device = null;
        }
    }

    @Override
    public void handleRemoval() {
        removing = true;
        WfracDevice d = device;
        stop(); // no more polls; one that is running meanwhile is ignored
        try {
            io.execute(() -> {
                if (d != null) {
                    d.deregister(); // decides under the device lock, after an enrolment that is still running
                }
                finishRemoval();
            });
        } catch (RejectedExecutionException e) {
            logger.debug("{}: binding stopped, account on the module not deleted", thing.getUID());
            finishRemoval();
        }
    }

    private void finishRemoval() {
        new StorageStore().clear();
        updateStatus(ThingStatus.REMOVED);
    }

    /** Runs blocking work on a virtual thread. */
    private void runIo(Runnable task) {
        try {
            io.execute(task);
        } catch (RejectedExecutionException e) {
            logger.debug("{}: binding stopped, work dropped", thing.getUID());
        }
    }

    private void pollCycle() {
        WfracDevice d = device;
        if (d == null || !polling.compareAndSet(false, true)) {
            return;
        }
        try {
            if (!d.isEnrolled()) {
                d.enroll();
            }
            publish(d, d.poll());
        } catch (InterruptedIOException e) {
            logger.debug("{}: poll interrupted, binding stopping", thing.getUID());
        } catch (IOException | RuntimeException e) {
            handleFailure(d, e);
        } finally {
            polling.set(false);
        }
    }

    private void handleFailure(WfracDevice d, Exception e) {
        if (device != d) { // NOPMD: identity, is d still this handler's device?
            return; // handler disposed or re-initialised meanwhile
        }
        if (!d.isEnrolled()) {
            updateStatus(ThingStatusDetail.OFFLINE.COMMUNICATION_ERROR,
                    statusText("offline.comm-error-enrolment-failed", e.getMessage()));
        } else if (d.consecutiveFailures() >= WfracDevice.UNREACHABLE_POLLS) {
            updateStatus(ThingStatusDetail.OFFLINE.COMMUNICATION_ERROR,
                    statusText("offline.comm-error-unreachable", e.getMessage()));
        }
        logger.debug("{}: poll failed ({} in a row): {}", thing.getUID(), d.consecutiveFailures(), e.toString());
    }

    private void publish(WfracDevice d, WfracDevice.PollResult r) {
        if (device != d) { // NOPMD: identity, is d still this handler's device?
            return; // handler disposed or re-initialised meanwhile
        }
        AirconState s = r.state;
        if (s != null) {
            updateState(CH_POWER, OnOffType.from(s.power));
            updateState(CH_HVAC_MODE, new StringType(s.hvacMode()));
            updateState(CH_MODE, new StringType(s.mode));
            updateState(CH_TARGET_TEMPERATURE, new QuantityType<>(s.targetTemperature, SIUnits.CELSIUS));
            updateState(CH_FAN, new StringType(s.fan));
            updateState(CH_VANE_VERTICAL, new StringType(s.vaneVertical));
            updateState(CH_VANE_HORIZONTAL, new StringType(s.vaneHorizontal));
            updateState(CH_AUTO_3D, OnOffType.from(s.auto3d));
            updateState(CH_INDOOR_TEMPERATURE, temperature(s.indoorTemperature));
            updateState(CH_OUTDOOR_TEMPERATURE, temperature(s.outdoorTemperature));
            Double run = s.energyRunKwh;
            updateState(CH_ENERGY_RUN, run == null ? UnDefType.UNDEF : new QuantityType<>(run, Units.KILOWATT_HOUR));
            updateState(CH_ERROR_CODE, new StringType(s.errorCode));
        }
        if (logger.isTraceEnabled()) {
            logger.trace("{}: poll result {}", thing.getUID(), debugJson(d, r));
        }
        Map<String, String> p = new HashMap<>();
        p.put(Thing.PROPERTY_VENDOR, "Mitsubishi Heavy Industries");
        p.put(Thing.PROPERTY_FIRMWARE_VERSION, r.firmware.toString());
        if (s != null) {
            p.put(Thing.PROPERTY_MODEL_ID, Integer.toString(s.modelNr));
        }
        updateProperties(p);
        updateStatus(ThingStatus.ONLINE);
    }

    /** Module answer, decoded state block, account handling and last command, for trace logging. */
    private String debugJson(WfracDevice d, WfracDevice.PollResult r) {
        JsonObject o = new JsonObject();
        o.add("response", r.raw);
        String blob = WfracClient.str(WfracClient.contents(r.raw), "airconStat");
        if (!blob.isEmpty()) {
            o.add("blob", gson.toJsonTree(AirconStatCodec.debugBlob(blob)));
        }
        AccountMode mode = d.accountMode();
        o.addProperty("account_mode", mode == null ? "" : mode.id());
        o.addProperty("account_fallback", d.accountFallback());
        o.addProperty("byte12_legacy", d.byte12Legacy());
        JsonObject lastCommand = d.lastCommandDebug();
        if (lastCommand != null) {
            o.add("last_command", lastCommand);
        }
        return gson.toJson(o);
    }

    /**
     * Translatable status description with one argument. openHAB splits the arguments at commas and strips
     * quotes, so neither may appear inside the argument.
     */
    static String statusText(String key, @Nullable String arg) {
        String a = arg == null ? "" : arg.replace(',', ';').replace('"', '\'');
        return "@text/" + key + " [\"" + a + "\"]";
    }

    private static State temperature(@Nullable Double v) {
        return v == null ? UnDefType.UNDEF : new QuantityType<>(v, SIUnits.CELSIUS);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            runIo(this::pollCycle);
            return;
        }
        Changes c = new Changes();
        try {
            toChanges(channelUID.getId(), command, c);
        } catch (IllegalArgumentException e) {
            logger.debug("{}: command {} on {} rejected: {}", thing.getUID(), command, channelUID.getId(),
                    e.getMessage());
            return;
        }
        if (c.isEmpty()) {
            return;
        }
        // shows the value actually sent, e.g. a setpoint rounded or clamped to the unit's range
        logger.debug("{}: command {} on {} -> {}", thing.getUID(), command, channelUID.getId(), c);
        synchronized (pendingLock) {
            Changes p = pending;
            if (p == null) {
                pending = c;
            } else {
                p.merge(c);
            }
            ScheduledFuture<?> cmd = commandJob;
            if (cmd == null || cmd.isDone()) {
                commandJob = scheduler.schedule(() -> runIo(this::flushCommands), COMMAND_DEBOUNCE_MS,
                        TimeUnit.MILLISECONDS);
            }
        }
    }

    private void flushCommands() {
        Changes c;
        synchronized (pendingLock) {
            c = pending;
            pending = null;
        }
        WfracDevice d = device;
        if (c == null) {
            return;
        }
        if (d == null) {
            logger.debug("{}: not running (offline or starting), command {} dropped", thing.getUID(), c);
            return;
        }
        if (!d.isEnrolled()) {
            logger.debug("{}: not enrolled yet, command {} dropped", thing.getUID(), c);
            return;
        }
        try {
            publish(d, d.apply(c));
        } catch (InterruptedIOException e) {
            logger.debug("{}: command {} interrupted, binding stopping", thing.getUID(), c);
        } catch (IOException | RuntimeException e) {
            logger.debug("{}: command {} failed: {}", thing.getUID(), c, e.getMessage());
            handleFailure(d, e);
        }
    }

    static void toChanges(String channel, Command command, Changes c) {
        switch (channel) {
            case CH_POWER -> c.power = onOff(command);
            case CH_AUTO_3D -> c.auto3d = onOff(command);
            case CH_HVAC_MODE -> c.hvacMode(command.toString());
            case CH_MODE -> c.mode = option(command, AirconState.MODES);
            case CH_FAN -> c.fan = option(command, AirconState.FANS);
            case CH_VANE_VERTICAL -> c.vaneVertical = option(command, AirconState.VANES_VERTICAL);
            case CH_VANE_HORIZONTAL -> c.vaneHorizontal = option(command, AirconState.VANES_HORIZONTAL);
            case CH_TARGET_TEMPERATURE -> c.targetTemperature = celsius(command);
            default -> throw new IllegalArgumentException("channel is read-only");
        }
    }

    private static boolean onOff(Command command) {
        if (command instanceof OnOffType o) {
            return o == OnOffType.ON;
        }
        String v = command.toString().trim().toLowerCase(Locale.ROOT);
        return switch (v) {
            case "on", "true", "1" -> true;
            case "off", "false", "0" -> false;
            default -> throw new IllegalArgumentException("expected ON/OFF");
        };
    }

    private static String option(Command command, String[] options) {
        String v = command.toString().trim().toLowerCase(Locale.ROOT);
        if (!AirconState.isOneOf(v, options)) {
            throw new IllegalArgumentException("expected one of " + String.join(", ", options));
        }
        return v;
    }

    private static double celsius(Command command) {
        double value;
        if (command instanceof QuantityType<?> q) {
            QuantityType<?> c = q.toUnit(SIUnits.CELSIUS);
            if (c == null) {
                throw new IllegalArgumentException("not a temperature: " + command);
            }
            value = c.doubleValue();
        } else if (command instanceof DecimalType d) {
            value = d.doubleValue();
        } else {
            try {
                value = Double.parseDouble(command.toString().trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("not a number: " + command);
            }
        }
        return AirconStatCodec.setpoint(value);
    }

    /**
     * The MAC in the form discovery uses (12 lower-case hex digits), so that the representation property matches.
     * Only for the thing property: the module gets its MAC as it reports it.
     */
    static String macProperty(String mac) {
        return mac.trim().replaceAll("[:-]", "").toLowerCase(Locale.ROOT);
    }

    private static String nz(@Nullable String s) {
        return s == null ? "" : s;
    }

    /**
     * The device data of this thing in the binding's storage, under keys prefixed with the thing UID. The MAC
     * address is also shown as thing property (the representation property).
     */
    private final class StorageStore implements WfracDevice.Store {
        private final String prefix = thing.getUID().getAsString() + ".";

        @Override
        public @Nullable String get(String key) {
            return storage.get(prefix + key);
        }

        @Override
        public void put(Map<String, String> values) {
            if (removing) {
                return;
            }
            values.forEach((k, v) -> storage.put(prefix + k, v));
            String mac = values.get(WfracDevice.K_MAC);
            if (mac != null && !mac.isEmpty()) {
                updateProperty(Thing.PROPERTY_MAC_ADDRESS, macProperty(mac));
            }
        }

        void clear() {
            WfracDevice.STORE_KEYS.forEach(k -> storage.remove(prefix + k));
        }
    }
}
