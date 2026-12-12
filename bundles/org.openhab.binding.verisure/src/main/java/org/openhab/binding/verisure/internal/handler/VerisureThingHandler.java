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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNull;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.DeviceStatusListener;
import org.openhab.binding.verisure.internal.VerisureThingConfiguration;
import org.openhab.binding.verisure.internal.api.VerisureGraphQL;
import org.openhab.binding.verisure.internal.dto.VerisureBaseThingDTO;
import org.openhab.binding.verisure.internal.dto.VerisureClimatesDTO.Threshold;
import org.openhab.binding.verisure.internal.dto.VerisureThingDTO;
import org.openhab.binding.verisure.internal.session.VerisureSession;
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

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Base class and handler for Verisure device things.
 *
 * @author Jarle Hjortland - Initial contribution
 * @author Jan Gustafsson - Further development
 * @author Pauli Anttila - Thing properties and GraphQL refactoring
 */
@NonNullByDefault
public abstract class VerisureThingHandler<@NonNull T extends VerisureThingDTO> extends BaseThingHandler
        implements DeviceStatusListener<T> {

    private static final int ALERT_LIMIT_REFRESH_DELAY_SECONDS = 10;
    private static final long ALERT_LIMIT_HOLD_NANOS = TimeUnit.SECONDS.toNanos(60);

    protected final Logger logger = LoggerFactory.getLogger(VerisureThingHandler.class);
    protected VerisureThingConfiguration config = new VerisureThingConfiguration();

    private final Object alertLimitLock = new Object();
    private final Set<ScheduledFuture<?>> pendingTriggerJobs = ConcurrentHashMap.newKeySet();
    private final AtomicReference<@Nullable ChangedAlertLimits> changedAlertLimits = new AtomicReference<>();

    private record ChangedAlertLimits(List<Threshold> thresholds, long time) {
    }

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
        config = getConfigAs(VerisureThingConfiguration.class);
        logger.debug("Initializing Verisure thing {} (deviceId={})", thing.getUID(), config.getDeviceId());
        updateStatus(ThingStatus.UNKNOWN);
        Bridge bridge = getBridge();
        if (bridge != null) {
            this.bridgeStatusChanged(bridge.getStatusInfo());
        }
    }

    @Override
    public void dispose() {
        logger.debug("dispose on thing: {}", thing.getUID());
        for (ScheduledFuture<?> job : pendingTriggerJobs) {
            job.cancel(false);
        }
        pendingTriggerJobs.clear();
        VerisureSession session = getSession();
        if (session != null) {
            session.unregisterDeviceStatusListener(this);
            session.removeVerisureThingHandler(config.getDeviceId());
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        logger.debug("Thing {} observed bridge status change: {}", thing.getUID(), bridgeStatusInfo.getStatus());
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            VerisureSession session = getSession();
            if (session != null) {
                String deviceId = config.getDeviceId();
                @Nullable
                T thing = session.getVerisureThing(deviceId, getVerisureThingClass());
                if (thing != null) {
                    logger.debug("Thing {} initialized from cached session state (deviceId={})", this.thing.getUID(),
                            deviceId);
                    update(thing);
                } else {
                    logger.debug("Device {} not yet present in Verisure session cache", deviceId);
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
        if (config.getDeviceId().equalsIgnoreCase(VerisureThingConfiguration.normalizeDeviceId(deviceId))) {
            update(thing);
        }
    }

    public abstract void update(T thing);

    public abstract void updateTriggerChannel(String event);

    protected void updateInstallationChannels(T thing) {
        BigDecimal siteId = thing.getSiteId();
        updateState(CHANNEL_INSTALLATION_ID, new DecimalType(siteId.longValue()));
        String siteName = thing.getSiteName();
        updateState(CHANNEL_INSTALLATION_NAME, siteName != null ? new StringType(siteName) : UnDefType.UNDEF);
    }

    /**
     * Populates standard Thing properties (vendor, deviceLabel, installationId, installationName, location)
     * plus any handler-specific extra properties, updating only if values changed.
     */
    protected void updateCommonProperties(T dto, Map<String, String> extraProperties) {
        Map<String, String> props = new HashMap<>(editProperties());
        props.put(Thing.PROPERTY_VENDOR, "Verisure");
        if (dto instanceof VerisureBaseThingDTO base) {
            String rawLabel = base.getRawDeviceLabel();
            if (rawLabel != null && !rawLabel.isBlank()) {
                props.put(PROPERTY_DEVICE_LABEL, rawLabel);
            }
        }
        BigDecimal siteId = dto.getSiteId();
        if (siteId.compareTo(BigDecimal.ZERO) != 0) {
            props.put(PROPERTY_INSTALLATION_ID, siteId.toPlainString());
        }
        String siteName = dto.getSiteName();
        if (siteName != null && !siteName.isBlank()) {
            props.put(PROPERTY_INSTALLATION_NAME, siteName);
        }
        String location = dto.getLocation();
        if (location != null && !location.isBlank()) {
            props.put(PROPERTY_LOCATION, location);
        }
        extraProperties.forEach((k, v) -> {
            if (!v.isBlank()) {
                props.put(k, v);
            }
        });
        if (!props.equals(getThing().getProperties())) {
            updateProperties(props);
        }
    }

    protected void updateCommonProperties(T dto) {
        updateCommonProperties(dto, Map.of());
    }

    protected void updateTriggerChannel(List<Event> newEvents) {
        VerisureSession session = getSession();
        if (session == null) {
            return;
        }
        int delay = 1;
        for (Event newEvent : newEvents) {
            String deviceId = newEvent.getDeviceId();
            String eventType = newEvent.getEventType();
            String eventCategory = newEvent.getEventCategory();
            logger.debug("Trigger event type {}, event category {} for thing {}", eventType, eventCategory, deviceId);
            if (eventType == null || deviceId == null) {
                continue;
            }
            String deviceIdTransformed = VerisureThingConfiguration.normalizeDeviceId(deviceId);
            @Nullable
            VerisureThingDTO matchedThing = session.getVerisureThing(deviceIdTransformed);
            if (matchedThing == null) {
                logger.debug("No Verisure thing found for deviceId {}", deviceIdTransformed);
                continue;
            }
            VerisureThingHandler<?> vth = session.getVerisureThingHandler(deviceIdTransformed);
            if (vth == null) {
                logger.debug("No VerisureThingHandler found for deviceId {}", deviceIdTransformed);
                continue;
            }
            String eventTranslation = translateEventType(eventType, eventCategory);
            logger.debug("Schedule vth {} and event {} with delay {}", vth.getThing().getUID(), eventTranslation,
                    delay);
            ScheduledFuture<?> future = scheduler.schedule(new EventTrigger(vth, eventTranslation), delay,
                    TimeUnit.MILLISECONDS);
            pendingTriggerJobs.add(future);
            pendingTriggerJobs.removeIf(ScheduledFuture::isDone);
            delay = delay + config.getEventTriggerDelay();
        }
    }

    private String translateEventType(String eventType, @Nullable String eventCategory) {
        return switch (eventType) {
            case "BA" -> TRIGGER_EVENT_INSTRUSION;
            case "FA" -> TRIGGER_EVENT_FIRE;
            case "XT" -> TRIGGER_EVENT_BATTERY_LOW;
            case "XR" -> TRIGGER_EVENT_BATTERY_RESTORED;
            case "SB", "BP" -> TRIGGER_EVENT_COM_TEST;
            case "YC" -> TRIGGER_EVENT_COM_FAILURE;
            case "YK" -> TRIGGER_EVENT_COM_RESTORED;
            case "TA" -> TRIGGER_EVENT_SABOTAGE_ALARM;
            case "TR" -> TRIGGER_EVENT_SABOTAGE_RESTORED;
            case "CO", "CL", "CT" -> TRIGGER_EVENT_ARM;
            case "OP", "OO", "OT", "OH" -> TRIGGER_EVENT_DISARM;
            case "LM", "LO", "LC", "LD" -> TRIGGER_EVENT_LOCK;
            case "FK" -> TRIGGER_EVENT_LOCK_FAILURE;
            case "UA", "DC", "DO", "DK" -> TRIGGER_EVENT_UNLOCK;
            case "WA" -> TRIGGER_EVENT_WATER;
            case "IA" -> TRIGGER_EVENT_MICE;
            case "DOORWINDOW_STATE_CHANGE_OPENED" -> TRIGGER_EVENT_DOORWINDOW_OPENED;
            case "DOORWINDOW_STATE_CHANGE_CLOSED" -> TRIGGER_EVENT_DOORWINDOW_CLOSED;
            case "LOCATION_HOME" -> TRIGGER_EVENT_LOCATION_HOME;
            case "LOCATION_AWAY" -> TRIGGER_EVENT_LOCATION_AWAY;
            default -> {
                logger.debug("Unhandled event type: {}, event category: {}", eventType, eventCategory);
                yield "UNKNOWN_EVENT_TYPE";
            }
        };
    }

    protected void updateTimeStamp(@Nullable String lastUpdatedTimeStamp) {
        updateTimeStamp(lastUpdatedTimeStamp, CHANNEL_TIMESTAMP);
    }

    protected void updateTimeStamp(@Nullable String lastUpdatedTimeStamp, ChannelUID cuid) {
        if (lastUpdatedTimeStamp != null && !lastUpdatedTimeStamp.isBlank()) {
            try {
                ZonedDateTime zdt = ZonedDateTime.parse(lastUpdatedTimeStamp);
                ZonedDateTime zdtLocal = zdt.withZoneSameInstant(ZoneId.systemDefault());
                updateState(cuid, new DateTimeType(zdtLocal));
            } catch (DateTimeParseException | IllegalArgumentException e) {
                logger.warn("Parsing date '{}' failed: {}", lastUpdatedTimeStamp, e.getMessage());
            }
        } else {
            logger.debug("Timestamp is null or blank for channel {}", cuid);
        }
    }

    protected void updateTimeStamp(@Nullable String lastUpdatedTimeStamp, String channel) {
        ChannelUID cuid = new ChannelUID(getThing().getUID(), channel);
        updateTimeStamp(lastUpdatedTimeStamp, cuid);
    }

    protected @Nullable VerisureSession getSession() {
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getHandler() instanceof VerisureBridgeHandler vbh) {
            return vbh.getSession();
        }
        return null;
    }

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

    protected void changeAlertLimit(List<Threshold> polledThresholds, @Nullable String deviceLabel,
            BigDecimal installationId, String sensorType, boolean isMin, Command command) {
        scheduler.execute(() -> {
            synchronized (alertLimitLock) {
                sendAlertLimitChange(getAlertLimits(polledThresholds), deviceLabel, installationId, sensorType, isMin,
                        command);
            }
        });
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

        boolean ok = session.executeMutation(
                VerisureGraphQL.updateClimateThresholds(installationId.toString(), deviceLabel, input));
        if (ok) {
            logger.debug("Alert limits successfully changed");
            changedAlertLimits.set(new ChangedAlertLimits(List.copyOf(changedThresholds), System.nanoTime()));
            scheduleImmediateRefresh(ALERT_LIMIT_REFRESH_DELAY_SECONDS);
        } else {
            logger.warn("Failed to change alert limits for device {}", config.getDeviceId());
        }
    }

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
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getHandler() instanceof VerisureBridgeHandler vbh) {
            vbh.scheduleImmediateRefresh(refreshDelay);
        }
    }

    private static class EventTrigger implements Runnable {
        private final VerisureThingHandler<?> vth;
        private final String event;

        public EventTrigger(VerisureThingHandler<?> vth, String event) {
            this.vth = vth;
            this.event = event;
        }

        @Override
        public void run() {
            vth.updateTriggerChannel(event);
        }
    }

    protected static class Event {
        private final @Nullable String deviceId;
        private final @Nullable String eventType;
        private final @Nullable String eventCategory;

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
