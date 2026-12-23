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
package org.openhab.binding.teslafi.internal;

import static org.openhab.binding.teslafi.internal.TeslaFiBindingConstants.*;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

/**
 * The {@link TeslaFiHandler} polls the TeslaFi feed for one car and publishes what it reads. It sends no command to the
 * car. The rate of polling follows the state of the car, see {@link TeslaFiPollSchedule}.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class TeslaFiHandler extends BaseThingHandler {

    // The navigation fields are null for one sample now and then while a route is active, see TeslaFiNullFilter.
    private static final Set<String> NAVIGATION_CHANNELS = Set.of(CHANNEL_DESTINATION, CHANNEL_MINUTES_TO_ARRIVAL);

    private final Logger logger = LoggerFactory.getLogger(TeslaFiHandler.class);
    private final TeslaFiApiClient apiClient;
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final TeslaFiNullFilter nullFilter = new TeslaFiNullFilter();
    private final Object lock = new Object();

    private TeslaFiConfiguration config = new TeslaFiConfiguration();
    private TeslaFiPollSchedule schedule = new TeslaFiPollSchedule(Duration.ofSeconds(60), Duration.ofSeconds(120),
            Duration.ofSeconds(600), Duration.ofMinutes(15));
    private boolean disposed = true;
    private @Nullable ScheduledFuture<?> pollTask;

    public TeslaFiHandler(Thing thing, TeslaFiApiClient apiClient) {
        super(thing);
        this.apiClient = apiClient;
    }

    @Override
    public void initialize() {
        TeslaFiConfiguration newConfig = getConfigAs(TeslaFiConfiguration.class);
        if (newConfig.personalAccessToken.isBlank()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.no-token");
            return;
        }
        config = newConfig;
        states.clear();
        nullFilter.reset();
        updateStatus(ThingStatus.UNKNOWN);
        synchronized (lock) {
            schedule = new TeslaFiPollSchedule(Duration.ofSeconds(config.refreshInterval),
                    Duration.ofSeconds(config.idleRefreshInterval), Duration.ofSeconds(config.sleepRefreshInterval),
                    Duration.ofMinutes(config.cooldown));
            disposed = false;
            scheduleNext(Duration.ZERO);
        }
    }

    @Override
    public void dispose() {
        synchronized (lock) {
            disposed = true;
            ScheduledFuture<?> task = pollTask;
            if (task != null) {
                task.cancel(true);
                pollTask = null;
            }
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            State state = states.get(channelUID.getId());
            if (state != null) {
                updateState(channelUID, state);
            }
        }
        // all channels are read only
    }

    /** Must be called with the lock held. */
    private void scheduleNext(Duration delay) {
        if (disposed) {
            return;
        }
        pollTask = scheduler.schedule(this::poll, delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void poll() {
        TeslaFiConfiguration current;
        synchronized (lock) {
            if (disposed) {
                return;
            }
            current = config;
        }
        Duration next;
        try {
            JsonObject answer = apiClient.fetchLastGood(current.personalAccessToken);
            next = process(answer);
        } catch (TeslaFiAuthenticationException e) {
            // A wrong token does not heal by itself; the user has to change it, which restarts the handler.
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.bad-token");
            return;
        } catch (TeslaFiVehicleAsleepException e) {
            logger.debug("TeslaFi reports the car as asleep without data");
            updateStatus(ThingStatus.ONLINE);
            synchronized (lock) {
                next = schedule.afterAsleep();
            }
        } catch (TeslaFiCommunicationException e) {
            logger.debug("Poll failed: {}", e.getMessage());
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            synchronized (lock) {
                next = schedule.afterFailure();
            }
        } catch (RuntimeException e) {
            logger.warn("Unexpected error while processing the TeslaFi answer", e);
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.unexpected");
            synchronized (lock) {
                next = schedule.afterFailure();
            }
        }
        logger.debug("Next poll in {} s", next.toSeconds());
        synchronized (lock) {
            scheduleNext(next);
        }
    }

    private Duration process(JsonObject answer) {
        Map<String, State> mapped = new HashMap<>(TeslaFiChannelMapper.map(answer));
        mapped.put(CHANNEL_LAST_SUCCESS, new DateTimeType(ZonedDateTime.now(ZoneId.systemDefault())));
        TeslaFiConfiguration current;
        synchronized (lock) {
            current = config;
        }
        mapped.putAll(TeslaFiChannelMapper.staleness(mapped.get(CHANNEL_LAST_UPDATE), Instant.now(),
                Duration.ofMinutes(current.staleAfter)));
        for (Map.Entry<String, State> entry : mapped.entrySet()) {
            String channel = entry.getKey();
            State state = entry.getValue();
            if (NAVIGATION_CHANNELS.contains(channel) && !nullFilter.accept(channel, state, states.get(channel))) {
                continue;
            }
            publish(channel, state);
        }
        updateProperties(answer);
        updateStatus(ThingStatus.ONLINE);
        synchronized (lock) {
            return schedule.afterAnswer(Instant.now(), TeslaFiChannelMapper.observe(answer));
        }
    }

    private void publish(String channel, State state) {
        states.put(channel, state);
        ChannelUID uid = new ChannelUID(thing.getUID(), channel);
        if (isLinked(uid)) {
            updateState(uid, state);
        }
    }

    private void updateProperties(JsonObject answer) {
        Map<String, String> properties = new HashMap<>(thing.getProperties());
        put(properties, PROPERTY_VIN, answer, "vin");
        put(properties, PROPERTY_NAME, answer, "display_name");
        put(properties, PROPERTY_MODEL, answer, "car_type");
        String version = TeslaFiChannelMapper
                .firstWord(answer.has("car_version") && answer.get("car_version").isJsonPrimitive()
                        ? answer.get("car_version").getAsString()
                        : null);
        if (version != null) {
            properties.put(PROPERTY_SOFTWARE, version);
        }
        if (!properties.equals(thing.getProperties())) {
            updateProperties(properties);
        }
    }

    private static void put(Map<String, String> properties, String property, JsonObject answer, String field) {
        if (answer.has(field) && answer.get(field).isJsonPrimitive()) {
            String value = answer.get(field).getAsString().trim();
            if (!value.isEmpty()) {
                properties.put(property, value);
            }
        }
    }
}
