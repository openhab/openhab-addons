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

package org.openhab.binding.tedee.internal.handler;

import java.time.ZoneId;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.tedee.internal.TedeeBindingConstants;
import org.openhab.binding.tedee.internal.api.TedeeApiException;
import org.openhab.binding.tedee.internal.api.TedeeClient;
import org.openhab.binding.tedee.internal.api.TedeeLock;
import org.openhab.binding.tedee.internal.api.TedeePin;
import org.openhab.binding.tedee.internal.configuration.TedeeLockConfiguration;
import org.openhab.binding.tedee.internal.handler.TedeePinRequestValidator.InvalidPinRequestException;
import org.openhab.core.i18n.TimeZoneProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Handles a Tedee lock Thing, including polling its status, processing commands,
 * and applying updates received through webhooks.
 *
 * @author Alex Goll - Initial contribution
 * @author Alexander Goll - PIN creation support
 * @author Alexander Goll - PIN list and deletion, configurable unlock mode
 */
@NonNullByDefault
public class TedeeLockHandler extends BaseThingHandler {
    static final String PIN_CREATED = "CREATED";
    static final String PIN_LOCK_RECONFIGURED = "ERROR: the lock was reconfigured, the PIN was not created";
    static final String PIN_BRIDGE_RECONFIGURED = "ERROR: the Tedee bridge was reconfigured, the PIN was not created";

    static final String PIN_DELETED = "DELETED";
    static final String NO_PINS = "NONE";
    static final String PIN_ID_INVALID = "ERROR: a valid PIN ID is required";
    static final String PIN_TARGET_OFFLINE = "ERROR: the lock or its Tedee bridge is offline";
    static final String PIN_TARGET_CHANGED = "ERROR: the lock or its Tedee bridge was reconfigured";

    private volatile TedeeLockConfiguration cfg = new TedeeLockConfiguration();
    private @Nullable ScheduledFuture<?> job;
    private final Logger logger = LoggerFactory.getLogger(TedeeLockHandler.class);
    private final Set<ScheduledFuture<?>> pendingCommands = new HashSet<>();
    private final TimeZoneProvider timeZoneProvider;

    private long commandGeneration;
    private boolean disposed;

    /**
     * Creates a handler for a Tedee lock.
     *
     * @param t the Tedee lock Thing
     * @param timeZoneProvider provides the time zone of PIN dates given without offset
     */
    public TedeeLockHandler(Thing t, TimeZoneProvider timeZoneProvider) {
        super(t);
        this.timeZoneProvider = timeZoneProvider;
    }

    /**
     * Initializes the handler, validates the lock configuration, and schedules
     * periodic status polling.
     */
    @Override
    public void initialize() {
        ScheduledFuture<?> currentJob = job;
        if (currentJob != null) {
            currentJob.cancel(true);
            job = null;
        }

        TedeeLockConfiguration newCfg = getConfigAs(TedeeLockConfiguration.class);
        final long generation;
        synchronized (pendingCommands) {
            // Configuration and generation change together, so that a command never pairs one with the other's
            // previous value.
            disposed = false;
            commandGeneration++;
            generation = commandGeneration;
            cfg = newCfg;
            pendingCommands.forEach(future -> future.cancel(false));
            pendingCommands.clear();
        }

        if (newCfg.deviceId <= 0) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/status.lock.device-id-required");
            return;
        }

        int n = Math.max(2, newCfg.pollInterval);

        logger.info("Starting polling for Tedee lock {} every {} seconds", newCfg.deviceId, n);

        job = scheduler.scheduleWithFixedDelay(() -> refresh(generation), 0, n, TimeUnit.SECONDS);
    }

    /**
     * Handles commands received on the Tedee lock's channels.
     *
     * A refresh command schedules a status update. Lock and action commands
     * are forwarded to the bridge handler when the transport is available.
     *
     * @param c the channel on which the command was received
     * @param x the command to handle
     */
    @Override
    public void handleCommand(ChannelUID c, Command x) {
        // Captured together: a reconfiguration during the transport lookup below must not pair the previous device
        // ID with the new generation, which would let the action pass its lifecycle checks.
        final int deviceId;
        final long generation;
        final String unlockMode;
        synchronized (pendingCommands) {
            deviceId = cfg.deviceId;
            generation = commandGeneration;
            unlockMode = cfg.unlockMode;
        }

        if (x instanceof RefreshType) {
            logger.debug("Refresh requested for Tedee lock {}", deviceId);
            scheduleRefresh(0);
            return;
        }

        logger.debug("Command '{}' received on channel '{}' for Tedee lock {}", x, c.getId(), deviceId);

        TedeeTransportProvider provider = transportProvider();
        TedeeClient session = provider == null ? null : provider.session();
        if (provider == null || session == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, "@text/status.lock.transport-offline");
            return;
        }

        if (TedeeBindingConstants.C_LOCK.equals(c.getId()) && x instanceof OnOffType) {
            queueAction(provider, session, deviceId, generation,
                    x == OnOffType.ON ? TedeeBindingConstants.ACTION_LOCK : unlockMode);
        } else if (TedeeBindingConstants.C_ACTION.equals(c.getId()) && x instanceof StringType) {
            queueAction(provider, session, deviceId, generation, x.toString().toUpperCase(Locale.ROOT));
        }
    }

    /**
     * Returns the services provided by this handler.
     *
     * @return the Thing actions of the lock
     */
    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(TedeeLockActions.class);
    }

    /**
     * Creates a PIN on the lock and waits for the result.
     *
     * <p>
     * This is called by {@link TedeeLockActions}, so the PIN is passed directly and never travels over the event bus
     * as an Item command. The result is also published on the {@code pin-result} channel; neither the result nor
     * any log message contains the PIN.
     *
     * @param pin the PIN, 5 to 8 digits
     * @param alias the name of the PIN, or {@code null} for none
     * @param startDate the ISO-8601 start of the validity, or {@code null} for unbounded
     * @param endDate the ISO-8601 end of the validity, or {@code null} for unbounded
     * @param dayStartTime the daily start time such as {@code 08:00}, or {@code null} for unbounded
     * @param dayEndTime the daily end time such as {@code 18:00}, or {@code null} for unbounded
     * @param weekdays the comma-separated day numbers from 1 (Monday) to 7 (Sunday), or {@code null} for every day
     * @return {@link #PIN_CREATED}, or a message starting with {@code ERROR:} that gives the reason
     */
    String createPin(@Nullable String pin, @Nullable String alias, @Nullable String startDate, @Nullable String endDate,
            @Nullable String dayStartTime, @Nullable String dayEndTime, @Nullable String weekdays) {
        final int deviceId;
        final long generation;
        synchronized (pendingCommands) {
            if (disposed) {
                return "ERROR: the lock handler is not initialized";
            }
            deviceId = cfg.deviceId;
            generation = commandGeneration;
        }

        TedeeTransportProvider provider = transportProvider();
        TedeeClient session = provider == null ? null : provider.session();
        if (provider == null || session == null) {
            return updatePinResult(generation, "ERROR: the Tedee bridge is offline");
        }

        JsonObject request;
        try {
            JsonObject input = pinRequest(pin, alias, startDate, endDate, dayStartTime, dayEndTime, weekdays);
            ZoneId zone = timeZoneProvider.getTimeZone();
            request = provider instanceof TedeeCloudBridgeHandler ? TedeePinRequestValidator.toCloudRequest(input, zone)
                    : TedeePinRequestValidator.toLocalRequest(input, zone);
        } catch (InvalidPinRequestException e) {
            return updatePinResult(generation, "ERROR: invalid PIN request: " + e.getMessage());
        }

        // The device ID and the request belong to the lock configuration and the bridge session captured above.
        // Sending them after either changed could create the PIN on another lock or through other credentials.
        synchronized (pendingCommands) {
            if (disposed || generation != commandGeneration) {
                return PIN_LOCK_RECONFIGURED;
            }
        }
        if (!provider.isCurrentSession(session)) {
            return updatePinResult(generation, PIN_BRIDGE_RECONFIGURED);
        }

        logger.debug("Creating a PIN on Tedee lock {}", deviceId);
        try {
            session.createPin(deviceId, request);
            return updatePinResult(generation, PIN_CREATED);
        } catch (TedeeApiException e) {
            logger.debug("PIN creation failed for Tedee lock {}: {}", deviceId, e.getMessage());
            return updatePinResult(generation, "ERROR: " + e.getMessage());
        }
    }

    private String updatePinResult(long generation, String result) {
        synchronized (pendingCommands) {
            if (!disposed && generation == commandGeneration) {
                updateState(TedeeBindingConstants.C_PIN_RESULT, new StringType(result));
            }
        }
        return result;
    }

    /**
     * Reads the IDs and names of the PINs on the lock. The PIN codes are not requested.
     *
     * @return the PINs such as {@code 1: Cleaner, 2: Guest}, {@link #NO_PINS}, or a message starting with
     *         {@code ERROR:} that gives the reason
     */
    String listPins() {
        return runPinRequest(target -> {
            List<TedeePin> pins = target.session().getPins(target.deviceId());
            // PIN IDs of another lock must not be offered for deletion on this one.
            if (!isCurrent(target)) {
                return PIN_TARGET_CHANGED;
            }
            return pins.isEmpty() ? NO_PINS
                    : pins.stream().map(pin -> pin.id() + ": " + pin.alias()).collect(Collectors.joining(", "));
        });
    }

    /**
     * Deletes a PIN from the lock.
     *
     * @param pinId the PIN ID as reported by {@link #listPins()}
     * @return {@link #PIN_DELETED}, or a message starting with {@code ERROR:} that gives the reason
     */
    String deletePin(@Nullable Integer pinId) {
        if (pinId == null || pinId < 0) {
            return PIN_ID_INVALID;
        }
        return runPinRequest(target -> {
            target.session().deletePin(target.deviceId(), pinId);
            return PIN_DELETED;
        });
    }

    private String runPinRequest(PinRequest request) {
        PinTarget target = pinTarget();
        if (target == null) {
            return PIN_TARGET_OFFLINE;
        }
        if (!isCurrent(target)) {
            return PIN_TARGET_CHANGED;
        }
        try {
            return request.send(target);
        } catch (TedeeApiException e) {
            logger.debug("PIN request failed for Tedee lock {}: {}", target.deviceId(), e.getMessage());
            return "ERROR: " + e.getMessage();
        }
    }

    private @Nullable PinTarget pinTarget() {
        final int deviceId;
        final long generation;
        synchronized (pendingCommands) {
            if (disposed) {
                return null;
            }
            deviceId = cfg.deviceId;
            generation = commandGeneration;
        }
        TedeeTransportProvider provider = transportProvider();
        TedeeClient session = provider == null ? null : provider.session();
        return provider == null || session == null ? null : new PinTarget(provider, session, deviceId, generation);
    }

    private boolean isCurrent(PinTarget target) {
        synchronized (pendingCommands) {
            if (disposed || target.generation() != commandGeneration) {
                return false;
            }
        }
        return target.provider().isCurrentSession(target.session());
    }

    @FunctionalInterface
    private interface PinRequest {
        String send(PinTarget target) throws TedeeApiException;
    }

    /** The lock configuration and bridge session that a PIN request belongs to. */
    private record PinTarget(TedeeTransportProvider provider, TedeeClient session, int deviceId, long generation) {
    }

    private static JsonObject pinRequest(@Nullable String pin, @Nullable String alias, @Nullable String startDate,
            @Nullable String endDate, @Nullable String dayStartTime, @Nullable String dayEndTime,
            @Nullable String weekdays) {
        JsonObject request = new JsonObject();
        addIfPresent(request, "pin", pin);
        request.addProperty("alias", alias == null ? "" : alias);
        addIfPresent(request, "startDate", startDate);
        addIfPresent(request, "endDate", endDate);
        addIfPresent(request, "dayStartTime", dayStartTime);
        addIfPresent(request, "dayEndTime", dayEndTime);
        if (weekdays != null && !weekdays.isBlank()) {
            request.addProperty("weekDays", weekdaysMask(weekdays));
        }
        return request;
    }

    private static void addIfPresent(JsonObject request, String name, @Nullable String value) {
        if (value != null && !value.isBlank()) {
            request.addProperty(name, value);
        }
    }

    /**
     * Converts a comma-separated list of day numbers such as {@code 1,2,5}, where {@code 1} is Monday and
     * {@code 7} is Sunday, into the weekday bitmask expected by the Tedee API (Monday is bit 0).
     *
     * @param days the comma-separated day numbers
     * @return the weekday bitmask
     * @throws InvalidPinRequestException if an entry is not a day number from 1 to 7
     */
    static int weekdaysMask(String days) {
        int mask = 0;
        for (String entry : days.split(",", -1)) {
            String day = entry.trim();
            if (!day.matches("[1-7]")) {
                throw new InvalidPinRequestException("weekdays must be day numbers from 1 to 7");
            }
            mask |= 1 << (Integer.parseInt(day) - 1);
        }
        return mask;
    }

    /**
     * Executes a lock action through the API client of a bridge session.
     *
     * @param client the API client used to communicate with the lock
     * @param deviceId the identifier of the Tedee lock
     * @param action the action to execute
     * @throws TedeeApiException if the API request fails
     */
    void executeAction(TedeeClient client, int deviceId, String action) throws TedeeApiException {
        switch (action) {
            case TedeeBindingConstants.ACTION_LOCK -> client.lock(deviceId);
            case TedeeBindingConstants.ACTION_UNLOCK -> client.unlock(deviceId);
            case TedeeBindingConstants.ACTION_UNLOCK_NO_PULL -> client.unlockWithoutPull(deviceId);
            case TedeeBindingConstants.ACTION_UNLOCK_OR_PULL -> client.unlockOrPull(deviceId);
            case TedeeBindingConstants.ACTION_PULL -> client.pull(deviceId);
            default -> logger.warn("Unsupported Tedee action '{}'", action);
        }
    }

    private void refresh(long generation) {
        final int deviceId;
        synchronized (pendingCommands) {
            if (disposed || generation != commandGeneration) {
                return;
            }
            deviceId = cfg.deviceId;
        }
        logger.info("Polling Tedee lock {}", deviceId);

        TedeeTransportProvider provider = transportProvider();
        if (provider == null || !provider.ready()) {
            synchronized (pendingCommands) {
                if (!disposed && generation == commandGeneration) {
                    updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, "@text/status.lock.transport-offline");
                }
            }
            return;
        }

        try {
            TedeeLock l = provider.getLock(deviceId);
            synchronized (pendingCommands) {
                if (disposed || generation != commandGeneration) {
                    logger.debug("Ignoring stale refresh result for Tedee lock {}", deviceId);
                    return;
                }
                if (l.id != deviceId) {
                    logger.warn("Ignoring refresh response for Tedee lock {} while polling lock {}", l.id, deviceId);
                    return;
                }

                logger.debug(
                        "Tedee lock {} status: state={}, doorState={}, battery={}%, charging={}, jammed={}, connected={}, firmware='{}'",
                        deviceId, l.state, l.doorState, l.batteryLevel, l.isCharging, l.jammed, l.isConnected,
                        l.version);

                if (l.state == 6) {
                    updateState(TedeeBindingConstants.C_LOCK, OnOffType.ON);
                } else if (l.state == 2) {
                    updateState(TedeeBindingConstants.C_LOCK, OnOffType.OFF);
                }

                updateState(TedeeBindingConstants.C_STATE, new StringType(state(l.state)));

                if (l.doorState != null) {
                    updateState(TedeeBindingConstants.C_DOOR, new StringType(door(l.doorState.intValue())));
                }
                if (l.batteryLevel != null) {
                    updateState(TedeeBindingConstants.C_BATTERY, new DecimalType(l.batteryLevel.intValue()));
                }
                if (l.isCharging != null) {
                    updateState(TedeeBindingConstants.C_CHARGING, OnOffType.from(l.isCharging != 0));
                }
                if (l.jammed != null) {
                    updateState(TedeeBindingConstants.C_JAMMED, OnOffType.from(l.jammed != 0));
                }
                if (l.isConnected != null) {
                    updateState(TedeeBindingConstants.C_CONNECTED, OnOffType.from(l.isConnected != 0));
                }

                TedeeLock.DeviceSettings settings = l.deviceSettings;
                if (settings != null) {
                    if (settings.autoLockEnabled != null) {
                        updateState(TedeeBindingConstants.C_AUTO_LOCK_ENABLED,
                                OnOffType.from(settings.autoLockEnabled != 0));
                    }
                    if (settings.autoLockDelay != null) {
                        updateState(TedeeBindingConstants.C_AUTO_LOCK_DELAY,
                                new DecimalType(settings.autoLockDelay.intValue()));
                    }
                    if (settings.autoLockImplicitEnabled != null) {
                        updateState(TedeeBindingConstants.C_AUTO_LOCK_IMPLICIT_ENABLED,
                                OnOffType.from(settings.autoLockImplicitEnabled != 0));
                    }
                    if (settings.autoLockImplicitDelay != null) {
                        updateState(TedeeBindingConstants.C_AUTO_LOCK_IMPLICIT_DELAY,
                                new DecimalType(settings.autoLockImplicitDelay.intValue()));
                    }
                    if (settings.pullSpringEnabled != null) {
                        updateState(TedeeBindingConstants.C_PULL_SPRING_ENABLED,
                                OnOffType.from(settings.pullSpringEnabled != 0));
                    }
                    if (settings.pullSpringDuration != null) {
                        updateState(TedeeBindingConstants.C_PULL_SPRING_DURATION,
                                new DecimalType(settings.pullSpringDuration.intValue()));
                    }
                    if (settings.autoPullSpringEnabled != null) {
                        updateState(TedeeBindingConstants.C_AUTO_PULL_SPRING_ENABLED,
                                OnOffType.from(settings.autoPullSpringEnabled != 0));
                    }
                    if (settings.postponedLockEnabled != null) {
                        updateState(TedeeBindingConstants.C_POSTPONED_LOCK_ENABLED,
                                OnOffType.from(settings.postponedLockEnabled != 0));
                    }
                    if (settings.postponedLockDelay != null) {
                        updateState(TedeeBindingConstants.C_POSTPONED_LOCK_DELAY,
                                new DecimalType(settings.postponedLockDelay.intValue()));
                    }
                    if (settings.buttonLockEnabled != null) {
                        updateState(TedeeBindingConstants.C_BUTTON_LOCK_ENABLED,
                                OnOffType.from(settings.buttonLockEnabled != 0));
                    }
                    if (settings.buttonUnlockEnabled != null) {
                        updateState(TedeeBindingConstants.C_BUTTON_UNLOCK_ENABLED,
                                OnOffType.from(settings.buttonUnlockEnabled != 0));
                    }
                }

                updateProperty("name", l.name);
                updateProperty("serialNumber", l.serialNumber);
                updateProperty("deviceType", "" + l.type);
                updateProperty("firmwareVersion", l.version);

                updateStatus(ThingStatus.ONLINE);
            }
        } catch (TedeeApiException e) {
            logger.warn("Polling failed for Tedee lock {}: {}", deviceId, e.getMessage());
            synchronized (pendingCommands) {
                if (!disposed && generation == commandGeneration) {
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                            localizedStatusDescription("status.lock.polling-error", e.getMessage()));
                }
            }
        } catch (RuntimeException e) {
            logger.error("Unexpected error while polling Tedee lock {}", deviceId, e);
        }
    }

    /**
     * Applies a webhook update containing the lock state, door state, and jammed status.
     *
     * @param state the lock state reported by Tedee
     * @param doorState the door state reported by Tedee
     * @param jammed the jammed status reported by Tedee, where zero means not jammed
     */
    void handleWebhook(int state, int doorState, int jammed) {
        logger.debug("Applying Tedee webhook to lock {}: state={}, doorState={}, jammed={}", cfg.deviceId, state,
                doorState, jammed);

        if (state == 6) {
            updateState(TedeeBindingConstants.C_LOCK, OnOffType.ON);
        } else if (state == 2) {
            updateState(TedeeBindingConstants.C_LOCK, OnOffType.OFF);
        }

        updateState(TedeeBindingConstants.C_STATE, new StringType(state(state)));
        updateState(TedeeBindingConstants.C_DOOR, new StringType(door(doorState)));
        updateState(TedeeBindingConstants.C_JAMMED, OnOffType.from(jammed != 0));

        if (isTransientState(state)) {
            scheduleRefresh(3);
        }

        updateStatus(ThingStatus.ONLINE);
    }

    /**
     * Applies a webhook update for the lock's bridge connectivity.
     *
     * @param isConnected the connection status reported by Tedee, where zero means disconnected
     */
    void handleConnectionWebhook(int isConnected) {
        logger.debug("Applying Tedee connection webhook to lock {}: isConnected={}", cfg.deviceId, isConnected);

        updateState(TedeeBindingConstants.C_CONNECTED, OnOffType.from(isConnected != 0));
        updateStatus(ThingStatus.ONLINE);
    }

    /**
     * Applies a webhook update for the lock's battery level.
     *
     * @param batteryLevel the battery level reported by Tedee, as a percentage
     */
    void handleBatteryWebhook(int batteryLevel) {
        logger.debug("Applying Tedee battery webhook to lock {}: batteryLevel={}", cfg.deviceId, batteryLevel);

        updateState(TedeeBindingConstants.C_BATTERY, new DecimalType(batteryLevel));
        updateStatus(ThingStatus.ONLINE);
    }

    /**
     * Applies a webhook update for the lock's charging status.
     *
     * @param charging whether the lock is charging
     */
    void handleChargingWebhook(boolean charging) {
        logger.debug("Applying Tedee charging webhook to lock {}: charging={}", cfg.deviceId, charging);

        updateState(TedeeBindingConstants.C_CHARGING, OnOffType.from(charging));
        updateStatus(ThingStatus.ONLINE);
    }

    void handleSettingsWebhook() {
        logger.debug("Scheduling Tedee lock refresh after settings webhook for lock {}", cfg.deviceId);
        scheduleRefresh(0);
    }

    private @Nullable TedeeTransportProvider transportProvider() {
        Bridge b = getBridge();

        if (b == null) {
            return null;
        }

        return b.getHandler() instanceof TedeeTransportProvider provider ? provider : null;
    }

    private static String state(int s) {
        return switch (s) {
            case 0 -> "UNCALIBRATED";
            case 1 -> "CALIBRATION";
            case 2 -> "OPEN";
            case 3 -> "PARTIALLY_OPEN";
            case 4 -> "OPENING";
            case 5 -> "CLOSING";
            case 6 -> "CLOSED";
            case 7 -> "PULL_SPRING";
            case 8 -> "PULLING";
            case 9 -> "UNKNOWN";
            case 255 -> "UNPULLING";
            default -> "UNKNOWN";
        };
    }

    private static boolean isTransientState(int state) {
        return switch (state) {
            case 4, 5, 7, 8, 255 -> true;
            default -> false;
        };
    }

    private static String door(int s) {
        return switch (s) {
            case 0 -> "NOT_PAIRED";
            case 1 -> "UNKNOWN"; // Disconnected
            case 2 -> "OPEN";
            case 3 -> "CLOSED";
            default -> "UNKNOWN";
        };
    }

    /**
     * Queues a lock action while binding the action to the current device configuration and bridge session.
     *
     * @param provider transport provider that returned the session
     * @param session bridge session captured when the command was accepted
     * @param deviceId device ID captured when the command was accepted
     * @param generation lock generation captured together with the device ID
     * @param action Tedee action to execute
     */
    private void queueAction(TedeeTransportProvider provider, TedeeClient session, int deviceId, long generation,
            String action) {
        synchronized (pendingCommands) {
            if (disposed || generation != commandGeneration) {
                logger.debug("Ignoring stale Tedee action '{}' for lock {}", action, deviceId);
                return;
            }

            schedulePending(() -> runQueuedAction(provider, session, deviceId, action, generation), 0);
        }
    }

    private void scheduleRefresh(long delaySeconds) {
        synchronized (pendingCommands) {
            if (!disposed) {
                scheduleRefresh(delaySeconds, commandGeneration);
            }
        }
    }

    private void scheduleRefresh(long delaySeconds, long generation) {
        if (!disposed && generation == commandGeneration) {
            schedulePending(() -> runScheduledRefresh(generation), delaySeconds);
        }
    }

    private void runScheduledRefresh(long generation) {
        try {
            synchronized (pendingCommands) {
                if (disposed || generation != commandGeneration) {
                    return;
                }
            }
            refresh(generation);
        } finally {
            synchronized (pendingCommands) {
                pendingCommands.removeIf(ScheduledFuture::isDone);
            }
        }
    }

    private void schedulePending(Runnable task, long delaySeconds) {
        pendingCommands.removeIf(ScheduledFuture::isDone);
        pendingCommands.add(scheduler.schedule(task, delaySeconds, TimeUnit.SECONDS));
    }

    private void runQueuedAction(TedeeTransportProvider provider, TedeeClient session, int deviceId, String action,
            long generation) {
        try {
            synchronized (pendingCommands) {
                if (disposed || generation != commandGeneration) {
                    logger.debug("Ignoring stale Tedee action '{}' for lock {}", action, deviceId);
                    return;
                }
            }

            if (!provider.ready()) {
                logger.debug("Ignoring Tedee action '{}' because the transport is offline", action);
                return;
            }

            // Sending the captured device ID through a bridge session with other settings or credentials could
            // operate another lock.
            if (!provider.isCurrentSession(session)) {
                logger.debug("Ignoring Tedee action '{}' because the Tedee bridge was reconfigured", action);
                return;
            }

            synchronized (pendingCommands) {
                if (disposed || generation != commandGeneration) {
                    logger.debug("Ignoring stale Tedee action '{}' for lock {}", action, deviceId);
                    return;
                }
            }

            logger.debug("Sending Tedee action '{}' to lock {}", action, deviceId);

            executeAction(session, deviceId, action);

            logger.debug("Tedee action '{}' accepted for lock {}", action, deviceId);

            synchronized (pendingCommands) {
                if (!disposed && generation == commandGeneration) {
                    scheduleRefresh(1, generation);
                    scheduleRefresh(3, generation);
                    scheduleRefresh(5, generation);
                    scheduleRefresh(10, generation);
                }
            }
        } catch (TedeeApiException e) {
            logger.warn("Tedee action '{}' failed for lock {}: {}", action, deviceId, e.getMessage());
            updateStatus(
                    e.getStatus() == HttpStatus.UNAUTHORIZED_401 || e.getStatus() == HttpStatus.FORBIDDEN_403
                            ? ThingStatusDetail.CONFIGURATION_ERROR
                            : ThingStatusDetail.COMMUNICATION_ERROR,
                    localizedStatusDescription("status.lock.action-error", e.getMessage()));
        } finally {
            synchronized (pendingCommands) {
                pendingCommands.removeIf(ScheduledFuture::isDone);
            }
        }
    }

    private static String localizedStatusDescription(String key, @Nullable String detail) {
        if (detail == null || detail.isBlank()) {
            return "@text/status.unknown-error";
        }

        JsonArray arguments = new JsonArray();
        arguments.add(detail);
        return "@text/" + key + " " + arguments;
    }

    /**
     * Stops scheduled polling and releases the resources associated with this handler.
     */
    @Override
    public void dispose() {
        ScheduledFuture<?> currentJob = job;
        if (currentJob != null) {
            currentJob.cancel(true);
            job = null;
        }

        synchronized (pendingCommands) {
            disposed = true;
            commandGeneration++;
            pendingCommands.forEach(future -> future.cancel(false));
            pendingCommands.clear();
        }

        super.dispose();
    }
}
