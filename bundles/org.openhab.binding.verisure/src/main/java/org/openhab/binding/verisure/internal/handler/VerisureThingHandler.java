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
package org.openhab.binding.verisure.internal.handler;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.*;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNull;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.verisure.internal.DeviceStatusListener;
import org.openhab.binding.verisure.internal.VerisureSession;
import org.openhab.binding.verisure.internal.VerisureThingConfiguration;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO.Threshold;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Base class and handler for some of the different thing types that Verisure provides.
 *
 * @author Jarle Hjortland - Initial contribution
 * @author Jan Gustafsson - Further development
 *
 */
@NonNullByDefault
public abstract class VerisureThingHandler<@NonNull T extends VerisureThingDTO> extends BaseThingHandler
        implements DeviceStatusListener<T> {

    protected final Logger logger = LoggerFactory.getLogger(VerisureThingHandler.class);
    protected final Gson gson = new Gson();
    protected VerisureThingConfiguration config = new VerisureThingConfiguration();

    public VerisureThingHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        logger.debug("VerisureThingHandler handleCommand, channel: {}, command: {}", channelUID, command);
        if (command instanceof RefreshType) {
            Bridge bridge = getBridge();
            if (bridge != null) {
                BridgeHandler bridgeHandler = bridge.getHandler();
                if (bridgeHandler != null) {
                    bridgeHandler.handleCommand(channelUID, command);
                    String deviceId = config.getDeviceId();
                    VerisureSession session = getSession();
                    if (session != null) {
                        @Nullable
                        T thing = session.getVerisureThing(deviceId, getVerisureThingClass());
                        if (thing != null) {
                            update(thing);
                        } else {
                            logger.trace("Thing is null!");
                        }
                    } else {
                        logger.debug("Session is null!");
                    }
                } else {
                    logger.debug("BridgeHandler is null!");
                }
            } else {
                logger.warn("Bridge is null!");
            }
        } else {
            logger.warn("Unknown command! {}", command);
        }
    }

    @Override
    public void initialize() {
        synchronized (triggerLock) {
            lifecycleGeneration++;
            disposed = false;
        }
        // Do not go online
        config = getConfigAs(VerisureThingConfiguration.class);
        // Set status to UNKNOWN and let background task set correct status
        updateStatus(ThingStatus.UNKNOWN);
        Bridge bridge = getBridge();
        if (bridge != null) {
            this.bridgeStatusChanged(bridge.getStatusInfo());
        }
    }

    @Override
    public void dispose() {
        logger.debug("dispose on thing: {}", thing);
        synchronized (triggerLock) {
            disposed = true;
            lifecycleGeneration++;
            for (ScheduledFuture<?> job : pendingTriggerJobs) {
                job.cancel(false);
            }
            pendingTriggerJobs.clear();
        }
        VerisureSession session = getSession();
        if (session != null) {
            session.unregisterDeviceStatusListener(this);
            session.removeVerisureThingHandler(config.getDeviceId());
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            VerisureSession session = getSession();
            if (session != null) {
                String deviceId = config.getDeviceId();
                @Nullable
                T thing = session.getVerisureThing(deviceId, getVerisureThingClass());
                if (thing != null) {
                    update(thing);
                } else {
                    logger.warn("Please check that you have configured correct deviceId for thing!");
                }
                session.registerDeviceStatusListener(this);
                session.setVerisureThingHandler(this, config.getDeviceId());
            }
        }
        super.bridgeStatusChanged(bridgeStatusInfo);
    }

    @Override
    public void onDeviceStateChanged(T thing) {
        String deviceId = thing.getDeviceId();
        // Make sure device id is normalized
        if (config.getDeviceId().equalsIgnoreCase((VerisureThingConfiguration.normalizeDeviceId(deviceId)))) {
            update(thing);
        }
    }

    public abstract void update(T thing);

    public abstract void updateTriggerChannel(String event);

    protected void updateInstallationChannels(T thing) {
        BigDecimal siteId = thing.getSiteId();
        updateState(CHANNEL_INSTALLATION_ID, new DecimalType(siteId.longValue()));
        updateState(CHANNEL_INSTALLATION_NAME, new StringType(thing.getSiteName()));
    }

    protected void updateTriggerChannel(ArrayList<Event> newEvents) {
        VerisureSession session = getSession();
        int delay = 1;
        for (Event newEvent : newEvents) {
            String deviceId = newEvent.getDeviceId();
            String eventType = newEvent.getEventType();
            String eventCategory = newEvent.getEventCategory();
            logger.debug("Trigger event type {}, event category {} for thing {}", eventType, eventCategory, deviceId);
            if (session != null && eventType != null && deviceId != null) {
                String deviceIdTransformed = VerisureThingConfiguration.normalizeDeviceId(deviceId);
                @Nullable
                T thing = session.getVerisureThing(deviceIdTransformed);
                if (thing != null) {
                    logger.debug("Trigger event {} on deviceId {} on  thing {}", eventType, deviceIdTransformed, thing);
                    VerisureThingHandler<?> vth = session.getVerisureThinghandler(deviceIdTransformed);
                    if (vth == null) {
                        logger.debug("No VerisureThingHandler found for thing {}", thing);
                        continue;
                    }
                    String eventTranslation = "UNKNOWN_EVENT_TYPE";
                    switch (eventType) {
                        case "BA":
                            eventTranslation = TRIGGER_EVENT_INSTRUSION;
                            break;
                        case "FA":
                            eventTranslation = TRIGGER_EVENT_FIRE;
                            break;
                        case "XT":
                            eventTranslation = TRIGGER_EVENT_BATTERY_LOW;
                            break;
                        case "XR":
                            eventTranslation = TRIGGER_EVENT_BATTERY_RESTORED;
                            break;
                        case "SB":
                        case "BP":
                            eventTranslation = TRIGGER_EVENT_COM_TEST;
                            break;
                        case "YC":
                            eventTranslation = TRIGGER_EVENT_COM_FAILURE;
                            break;
                        case "YK":
                            eventTranslation = TRIGGER_EVENT_COM_RESTORED;
                            break;
                        case "TA":
                            eventTranslation = TRIGGER_EVENT_SABOTAGE_ALARM;
                            break;
                        case "TR":
                            eventTranslation = TRIGGER_EVENT_SABOTAGE_RESTORED;
                            break;
                        case "CO":
                        case "CL":
                        case "CT":
                            eventTranslation = TRIGGER_EVENT_ARM;
                            break;
                        case "OP":
                        case "OO":
                        case "OT":
                        case "OH":
                            eventTranslation = TRIGGER_EVENT_DISARM;
                            break;
                        case "LM":
                        case "LO":
                        case "LC":
                        case "LD":
                            eventTranslation = TRIGGER_EVENT_LOCK;
                            break;
                        case "FK":
                            eventTranslation = TRIGGER_EVENT_LOCK_FAILURE;
                            break;
                        case "UA":
                        case "DC":
                        case "DO":
                        case "DK":
                            eventTranslation = TRIGGER_EVENT_UNLOCK;
                            break;
                        case "WA":
                            eventTranslation = TRIGGER_EVENT_WATER;
                            break;
                        case "IA":
                            eventTranslation = TRIGGER_EVENT_MICE;
                            break;
                        case "DOORWINDOW_STATE_CHANGE_OPENED":
                            eventTranslation = TRIGGER_EVENT_DOORWINDOW_OPENED;
                            break;
                        case "DOORWINDOW_STATE_CHANGE_CLOSED":
                            eventTranslation = TRIGGER_EVENT_DOORWINDOW_CLOSED;
                            break;
                        case "LOCATION_HOME":
                            eventTranslation = TRIGGER_EVENT_LOCATION_HOME;
                            break;
                        case "LOCATION_AWAY":
                            eventTranslation = TRIGGER_EVENT_LOCATION_AWAY;
                            break;
                        default:
                            logger.debug("Unhandled event type: {}, event category: {}", eventType, eventCategory);
                    }
                    long targetGeneration = vth.getActiveLifecycleGeneration();
                    if (targetGeneration < 0) {
                        continue;
                    }
                    synchronized (triggerLock) {
                        if (disposed) {
                            return;
                        }
                        long sourceGeneration = lifecycleGeneration;
                        logger.debug("Schedule vth {} and event {} with delay {}", vth, eventTranslation, delay);
                        ScheduledFuture<?> future = scheduler.schedule(
                                new EventTrigger(vth, eventTranslation, sourceGeneration, targetGeneration), delay,
                                TimeUnit.MILLISECONDS);
                        pendingTriggerJobs.add(future);
                        pendingTriggerJobs.removeIf(ScheduledFuture::isDone);
                    }
                    delay = delay + config.getEventTriggerDelay();
                } else {
                    logger.debug("Thing is null!");
                }
            }
        }
    }

    protected void updateTimeStamp(@Nullable String lastUpdatedTimeStamp) {
        updateTimeStamp(lastUpdatedTimeStamp, CHANNEL_TIMESTAMP);
    }

    protected void updateTimeStamp(@Nullable String lastUpdatedTimeStamp, ChannelUID cuid) {
        if (lastUpdatedTimeStamp != null) {
            try {
                logger.trace("Parsing date {} for channel {}", lastUpdatedTimeStamp, cuid);
                ZonedDateTime zdt = ZonedDateTime.parse(lastUpdatedTimeStamp);
                ZonedDateTime zdtLocal = zdt.withZoneSameInstant(ZoneId.systemDefault());
                logger.trace("Parsing datetime successful. Using date. {}", new DateTimeType(zdtLocal));
                updateState(cuid, new DateTimeType(zdtLocal));
            } catch (DateTimeParseException | IllegalArgumentException e) {
                logger.warn("Parsing date '{}' failed: {}", lastUpdatedTimeStamp, e.getMessage());
            }
        } else {
            logger.debug("Timestamp is null!");
        }
    }

    protected void updateTimeStamp(@Nullable String lastUpdatedTimeStamp, String channel) {
        ChannelUID cuid = new ChannelUID(getThing().getUID(), channel);
        updateTimeStamp(lastUpdatedTimeStamp, cuid);
    }

    protected @Nullable VerisureSession getSession() {
        Bridge bridge = getBridge();
        if (bridge != null) {
            VerisureBridgeHandler vbh = (VerisureBridgeHandler) bridge.getHandler();
            if (vbh != null) {
                return vbh.getSession();
            }
        }
        return null;
    }

    protected String createOperationJSON(String operation, String query, JsonObject variables) {
        JsonObject operationJSON = new JsonObject();
        operationJSON.addProperty("operationName", operation);
        operationJSON.add("variables", variables);
        operationJSON.addProperty("query", query);
        JsonArray list = new JsonArray();
        list.add(operationJSON);
        return list.toString();
    }

    private static final int ALERT_LIMIT_REFRESH_DELAY_SECONDS = 10;

    private static final long ALERT_LIMIT_HOLD_NANOS = TimeUnit.SECONDS.toNanos(60);

    private final Object alertLimitLock = new Object();
    private final Object triggerLock = new Object();
    private final Set<ScheduledFuture<?>> pendingTriggerJobs = ConcurrentHashMap.newKeySet();
    private long lifecycleGeneration;
    private boolean disposed;

    private final AtomicReference<@Nullable ChangedAlertLimits> changedAlertLimits = new AtomicReference<>();

    private record ChangedAlertLimits(List<Threshold> thresholds, long time) {
    }

    /**
     * Returns the limits of the last successful change until a poll confirms them, as a poll that was started
     * before the change still returns the old limits.
     *
     * @param polledThresholds the limits of the last poll
     */
    protected List<Threshold> getAlertLimits(List<Threshold> polledThresholds) {
        ChangedAlertLimits changed = changedAlertLimits.get();
        if (changed == null) {
            return polledThresholds;
        }
        if (changed.thresholds().equals(polledThresholds)
                || System.nanoTime() - changed.time() > ALERT_LIMIT_HOLD_NANOS) {
            changedAlertLimits.compareAndSet(changed, null);
            return polledThresholds;
        }
        return changed.thresholds();
    }

    /**
     * Changes one alert limit of a device.
     *
     * @param polledThresholds the limits of the last poll
     */
    protected void changeAlertLimit(List<Threshold> polledThresholds, @Nullable String deviceLabel,
            BigDecimal installationId, String sensorType, boolean isMin, Command command) {
        synchronized (alertLimitLock) {
            sendAlertLimitChange(getAlertLimits(polledThresholds), deviceLabel, installationId, sensorType, isMin,
                    command);
        }
    }

    private void sendAlertLimitChange(List<Threshold> currentThresholds, @Nullable String deviceLabel,
            BigDecimal installationId, String sensorType, boolean isMin, Command command) {
        VerisureSession session = getSession();
        if (session == null) {
            return;
        }
        if (deviceLabel == null
                || currentThresholds.stream().noneMatch(threshold -> sensorType.equals(threshold.getSensorType()))) {
            logger.warn("Device {} has no alert limits for {}", config.getDeviceId(), sensorType);
            return;
        }

        // The API replaces all limits of the device, so the unchanged ones are sent along
        JsonArray input = new JsonArray();
        List<Threshold> changedThresholds = new ArrayList<>();
        for (Threshold current : currentThresholds) {
            Threshold threshold = new Threshold(current);
            changedThresholds.add(threshold);
            if (sensorType.equals(threshold.getSensorType()) && !applyAlertLimitCommand(threshold, isMin, command)) {
                logger.warn("Command {} is not supported for the alert limit", command);
                return;
            }
            JsonObject thresholdJSON = new JsonObject();
            thresholdJSON.addProperty("sensorType", threshold.getSensorType());
            thresholdJSON.addProperty("minActive", threshold.isMinActive());
            thresholdJSON.addProperty("maxActive", threshold.isMaxActive());
            Double min = threshold.getMin();
            if (threshold.isMinActive() && min != null) {
                thresholdJSON.addProperty("min", toNumber(min));
            }
            Double max = threshold.getMax();
            if (threshold.isMaxActive() && max != null) {
                thresholdJSON.addProperty("max", toNumber(max));
            }
            input.add(thresholdJSON);
        }

        JsonObject variables = new JsonObject();
        variables.addProperty("giid", installationId.toString());
        variables.addProperty("deviceLabel", deviceLabel);
        variables.add("input", input);
        String operation = "updateThresholdsSettings";
        String query = "mutation " + operation
                + "($giid: String!, $deviceLabel: String!, $input: [ClimateUpdateDeviceSensorThresholdInput]!) {\n ClimateUpdateDeviceSensorThreshold(giid: $giid, deviceLabel: $deviceLabel, input: $input)\n}\n";
        int httpResultCode = session.sendCommand(START_GRAPHQL, createOperationJSON(operation, query, variables),
                installationId);
        if (httpResultCode == HttpStatus.OK_200) {
            logger.debug("Alert limits successfully changed!");
            changedAlertLimits.set(new ChangedAlertLimits(List.copyOf(changedThresholds), System.nanoTime()));
            scheduleImmediateRefresh(ALERT_LIMIT_REFRESH_DELAY_SECONDS);
        } else {
            logger.warn("Failed to change alert limits, HTTP result code: {}", httpResultCode);
        }
    }

    /**
     * A value sets the limit and enables it, ON and OFF enable and disable it.
     */
    private boolean applyAlertLimitCommand(Threshold threshold, boolean isMin, Command command) {
        if (command instanceof OnOffType onOff) {
            boolean active = onOff == OnOffType.ON;
            if (active && (isMin ? threshold.getMin() : threshold.getMax()) == null) {
                return false;
            }
            if (isMin) {
                threshold.setMinActive(active);
            } else {
                threshold.setMaxActive(active);
            }
            return true;
        }
        Double value = null;
        if (command instanceof QuantityType<?> quantity) {
            Unit<?> unit = Threshold.SENSOR_TYPE_TEMPERATURE.equals(threshold.getSensorType()) ? SIUnits.CELSIUS
                    : Units.PERCENT;
            QuantityType<?> converted = quantity.toUnit(unit);
            value = converted != null ? converted.doubleValue() : null;
        } else if (command instanceof DecimalType decimal) {
            value = decimal.doubleValue();
        }
        if (value == null) {
            return false;
        }
        if (isMin) {
            threshold.setMin(value);
            threshold.setMinActive(true);
        } else {
            threshold.setMax(value);
            threshold.setMaxActive(true);
        }
        return true;
    }

    private Number toNumber(double value) {
        return value == Math.rint(value) ? (Number) Long.valueOf((long) value) : (Number) Double.valueOf(value);
    }

    protected State getAlertLimit(List<Threshold> polledThresholds, String sensorType, boolean isMin) {
        Threshold threshold = findThreshold(getAlertLimits(polledThresholds), sensorType);
        Double value = threshold == null ? null : isMin ? threshold.getMin() : threshold.getMax();
        if (value == null) {
            return UnDefType.UNDEF;
        }
        return Threshold.SENSOR_TYPE_TEMPERATURE.equals(sensorType) ? new QuantityType<>(value, SIUnits.CELSIUS)
                : new QuantityType<>(value, Units.PERCENT);
    }

    protected State getAlertLimitEnabled(List<Threshold> polledThresholds, String sensorType, boolean isMin) {
        Threshold threshold = findThreshold(getAlertLimits(polledThresholds), sensorType);
        if (threshold == null) {
            return UnDefType.UNDEF;
        }
        return OnOffType.from(isMin ? threshold.isMinActive() : threshold.isMaxActive());
    }

    private @Nullable Threshold findThreshold(List<Threshold> thresholds, String sensorType) {
        return thresholds.stream().filter(threshold -> sensorType.equals(threshold.getSensorType())).findFirst()
                .orElse(null);
    }

    protected void scheduleImmediateRefresh(int refreshDelay) {
        logger.debug("scheduleImmediateRefresh on thing: {}", thing);
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getHandler() != null) {
            VerisureBridgeHandler vbh = (VerisureBridgeHandler) bridge.getHandler();
            if (vbh != null) {
                vbh.scheduleImmediateRefresh(refreshDelay);
            }
        }
    }

    long getActiveLifecycleGeneration() {
        synchronized (triggerLock) {
            return disposed ? -1L : lifecycleGeneration;
        }
    }

    boolean isLifecycleGenerationActive(long expectedGeneration) {
        synchronized (triggerLock) {
            return !disposed && lifecycleGeneration == expectedGeneration;
        }
    }

    @Nullable
    Runnable createEventTrigger(VerisureThingHandler<?> target, String event) {
        long targetGeneration = target.getActiveLifecycleGeneration();
        if (targetGeneration < 0) {
            return null;
        }
        long sourceGeneration = getActiveLifecycleGeneration();
        if (sourceGeneration < 0) {
            return null;
        }
        return new EventTrigger(target, event, sourceGeneration, targetGeneration);
    }

    private class EventTrigger implements Runnable {
        private final VerisureThingHandler<?> vth;
        private final String event;
        private final long sourceGeneration;
        private final long targetGeneration;

        public EventTrigger(VerisureThingHandler<?> vth, String event, long sourceGeneration, long targetGeneration) {
            this.vth = vth;
            this.event = event;
            this.sourceGeneration = sourceGeneration;
            this.targetGeneration = targetGeneration;
        }

        @Override
        public void run() {
            if (isLifecycleGenerationActive(sourceGeneration) && vth.isLifecycleGenerationActive(targetGeneration)) {
                logger.debug("Trigger Event {} on {} at time {}", event, vth, ZonedDateTime.now());
                vth.updateTriggerChannel(event);
            }
        }
    }

    protected class Event {
        private @Nullable String deviceId;
        private @Nullable String eventType;
        private @Nullable String eventCategory;

        public Event(@Nullable String deviceId, @Nullable String eventType, @Nullable String eventCategory) {
            this.deviceId = deviceId;
            this.eventType = eventType;
            this.eventCategory = eventCategory;
        }

        public @Nullable String getDeviceId() {
            return deviceId;
        }

        public @Nullable String getEventType() {
            return eventType;
        }

        public @Nullable String getEventCategory() {
            return eventCategory;
        }
    }
}
