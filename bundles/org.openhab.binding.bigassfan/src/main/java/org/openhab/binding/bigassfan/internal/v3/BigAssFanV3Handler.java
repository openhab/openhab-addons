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
package org.openhab.binding.bigassfan.internal.v3;

import static org.openhab.binding.bigassfan.internal.BigAssFanBindingConstants.*;
import static org.openhab.binding.bigassfan.internal.v3.BafProperties.*;
import static org.openhab.binding.bigassfan.internal.v3.BigAssFanV3Channels.*;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.bigassfan.internal.v3.BafProtocol.FrameDecoder;
import org.openhab.binding.bigassfan.internal.v3.BafProtocol.MalformedMessageException;
import org.openhab.binding.bigassfan.internal.v3.BafProtocol.Property;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handler for Big Ass Fans devices running firmware 3.x (Haiku, i6, es6).
 * <p>
 * The device keeps one TCP connection open and pushes every property change on it, so no polling is needed for
 * state updates. A periodic query keeps the connection alive and resynchronizes the full state.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
public class BigAssFanV3Handler extends BaseThingHandler {

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int FRAME_DRAIN_TIMEOUT_MS = 5000;
    private static final int INITIAL_RECONNECT_DELAY_S = 5;
    private static final int MAX_RECONNECT_DELAY_S = 120;
    private static final int MIN_REFRESH_INTERVAL_S = 10;
    private static final int BRIGHTNESS_STEP = 10;

    private final Logger logger = LoggerFactory.getLogger(BigAssFanV3Handler.class);

    private final Object connectionLock = new Object();
    /**
     * Held while a received frame is checked against the active connection and applied. {@link #dispose()} takes it
     * after invalidating the connection, so a frame that passed the check is fully applied before dispose() returns
     * and no stale frame can change the Thing afterwards. Always acquired before {@link #connectionLock}.
     */
    private final ReentrantLock frameLock = new ReentrantLock();
    private final Map<Integer, Long> values = new ConcurrentHashMap<>();

    private BigAssFanV3Config config = new BigAssFanV3Config();
    private @Nullable Connection connection;
    private @Nullable ScheduledFuture<?> connectJob;
    private @Nullable ScheduledFuture<?> refreshJob;
    private @Nullable Socket connectingSocket;
    private int reconnectAttempts;
    private boolean disposed;
    /**
     * Incremented by {@link #initialize()} and {@link #dispose()}. A connection attempt only takes effect while the
     * generation it was started in is still current, so an attempt that outlives a re-initialization (for example
     * after a configuration change) can neither replace nor tear down the connection of its successor.
     */
    private int generation;
    private volatile @Nullable Capabilities capabilities;

    public BigAssFanV3Handler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        config = getConfigAs(BigAssFanV3Config.class);
        if (config.host.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.v3.missing-host");
            return;
        }
        if (config.refreshInterval < MIN_REFRESH_INTERVAL_S) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.v3.invalid-refresh-interval");
            return;
        }
        values.clear();
        capabilities = null;
        updateStatus(ThingStatus.UNKNOWN);
        synchronized (connectionLock) {
            disposed = false;
            reconnectAttempts = 0;
            int currentGeneration = ++generation;
            connectJob = scheduler.schedule(() -> connect(currentGeneration), 0, TimeUnit.SECONDS);
        }
    }

    @Override
    public void dispose() {
        Connection current;
        Socket connecting;
        synchronized (connectionLock) {
            disposed = true;
            generation++;
            cancelJobs();
            current = connection;
            connection = null;
            connecting = connectingSocket;
            connectingSocket = null;
        }
        if (connecting != null) {
            // Socket.connect() does not react to interruption; closing the socket aborts it.
            closeQuietly(connecting);
        }
        if (current != null) {
            current.close();
        }
        awaitFrameInProgress();
    }

    /**
     * Waits until a frame that was being applied while the connection was invalidated has been fully applied. Bounded,
     * so dispose() cannot hang if applying the frame blocks.
     */
    private void awaitFrameInProgress() {
        try {
            if (frameLock.tryLock(FRAME_DRAIN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                frameLock.unlock();
            } else {
                logger.debug("Frame from {} still being applied after {} ms", config.host, FRAME_DRAIN_TIMEOUT_MS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    Socket createSocket() {
        return new Socket();
    }

    private boolean isCurrent(int connectGeneration) {
        return !disposed && connectGeneration == generation;
    }

    private void cancelJobs() {
        ScheduledFuture<?> job = connectJob;
        if (job != null) {
            job.cancel(true);
            connectJob = null;
        }
        job = refreshJob;
        if (job != null) {
            job.cancel(true);
            refreshJob = null;
        }
    }

    private void connect(int connectGeneration) {
        BigAssFanV3Config connectConfig;
        Socket socket = createSocket();
        synchronized (connectionLock) {
            if (!isCurrent(connectGeneration)) {
                return;
            }
            connectConfig = config;
            connectingSocket = socket;
        }
        String host = connectConfig.host;
        Connection newConnection;
        try {
            socket.connect(new InetSocketAddress(host, BafProtocol.PORT), CONNECT_TIMEOUT_MS);
            // The device answers the periodic query, so silence for three intervals means the link is dead.
            socket.setSoTimeout(connectConfig.refreshInterval * 3000);
            socket.setKeepAlive(true);
            newConnection = new Connection(socket);
        } catch (IOException e) {
            closeQuietly(socket);
            handleConnectFailure(connectGeneration, socket, e.getMessage());
            return;
        }

        synchronized (connectionLock) {
            if (socket.equals(connectingSocket)) {
                connectingSocket = null;
            }
            if (!isCurrent(connectGeneration)) {
                newConnection.close();
                return;
            }
            connection = newConnection;
            connectJob = null;
            int interval = connectConfig.refreshInterval;
            refreshJob = scheduler.scheduleWithFixedDelay(() -> refresh(newConnection), interval, interval,
                    TimeUnit.SECONDS);
        }
        logger.debug("Connected to {}", host);
        newConnection.start(getThing().getUID().getAsString());
        newConnection.send(BafProtocol.QUERY_CAPABILITIES);
        newConnection.send(BafProtocol.QUERY_ALL);
    }

    private void refresh(Connection target) {
        target.send(BafProtocol.QUERY_PROBE);
        target.send(BafProtocol.QUERY_ALL);
    }

    /**
     * Schedules a reconnect after a failed connection attempt. Ignored when the attempt belongs to an earlier
     * generation, so a late failure cannot affect the handler after it was disposed or re-initialized.
     */
    private void handleConnectFailure(int connectGeneration, Socket socket, @Nullable String reason) {
        long delay;
        synchronized (connectionLock) {
            if (socket.equals(connectingSocket)) {
                connectingSocket = null;
            }
            if (!isCurrent(connectGeneration)) {
                return;
            }
            // This runs inside the connect job, which must not cancel (and interrupt) itself.
            delay = scheduleReconnect();
        }
        reportFailure(reason, delay);
    }

    /**
     * Drops the given connection and schedules a reconnect. Ignored when the connection is no longer the active one,
     * so a failure reported late by a stale connection cannot tear down its successor.
     */
    private void handleConnectionFailure(Connection failed, @Nullable String reason) {
        long delay;
        synchronized (connectionLock) {
            if (disposed || !failed.equals(connection)) {
                return;
            }
            connection = null;
            ScheduledFuture<?> job = refreshJob;
            if (job != null) {
                job.cancel(false);
                refreshJob = null;
            }
            delay = scheduleReconnect();
        }
        failed.close();
        reportFailure(reason, delay);
    }

    /**
     * Must be called while holding {@link #connectionLock}.
     *
     * @return the reconnect delay in seconds
     */
    private long scheduleReconnect() {
        long delay = Math.min(MAX_RECONNECT_DELAY_S,
                (long) INITIAL_RECONNECT_DELAY_S << Math.min(reconnectAttempts, 5));
        reconnectAttempts++;
        int currentGeneration = generation;
        connectJob = scheduler.schedule(() -> connect(currentGeneration), delay, TimeUnit.SECONDS);
        return delay;
    }

    private void reportFailure(@Nullable String reason, long delay) {
        logger.debug("Connection to {} failed ({}), reconnecting in {} s", config.host, reason, delay);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, reason);
    }

    private void handleFrame(Connection source, byte[] frame) {
        frameLock.lock();
        try {
            synchronized (connectionLock) {
                if (!source.equals(connection)) {
                    return;
                }
                reconnectAttempts = 0;
            }
            applyFrame(frame);
        } finally {
            frameLock.unlock();
        }
    }

    private void applyFrame(byte[] frame) {
        List<Property> properties;
        try {
            properties = BafProtocol.parseStateReport(frame);
        } catch (MalformedMessageException e) {
            logger.debug("Ignoring malformed frame from {}: {}", config.host, e.getMessage());
            return;
        }
        if (getThing().getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatus.ONLINE);
        }

        Map<String, String> thingProperties = new HashMap<>();
        for (Property property : properties) {
            switch (property.field()) {
                case NAME -> thingProperties.put(PROPERTY_DEVICE_NAME, property.asString());
                case MODEL -> thingProperties.put(Thing.PROPERTY_MODEL_ID, property.asString());
                case FIRMWARE_VERSION -> {
                    // Some firmware sends this property empty.
                    if (!property.asString().isEmpty()) {
                        thingProperties.put(Thing.PROPERTY_FIRMWARE_VERSION, property.asString());
                    }
                }
                case MAC_ADDRESS ->
                    thingProperties.put(Thing.PROPERTY_MAC_ADDRESS, property.asString().toUpperCase(Locale.ROOT));
                case UUID -> thingProperties.put(PROPERTY_UUID, property.asString().toLowerCase(Locale.ROOT));
                case CAPABILITIES -> handleCapabilities(property);
                default -> {
                    if (property.isNumeric() && isValid(property)) {
                        Long previous = values.put(property.field(), property.value());
                        if (!Objects.equals(previous, property.value())) {
                            updateChannelsForField(property.field());
                        }
                    }
                }
            }
        }
        if (!thingProperties.isEmpty()) {
            Map<String, String> current = editProperties();
            if (!current.entrySet().containsAll(thingProperties.entrySet())) {
                current.putAll(thingProperties);
                updateProperties(current);
            }
        }
    }

    private void handleCapabilities(Property property) {
        Capabilities parsed;
        try {
            parsed = Capabilities.parse(BafProtocol.parseMessage(property.bytes()));
        } catch (MalformedMessageException e) {
            logger.debug("Ignoring malformed capabilities from {}: {}", config.host, e.getMessage());
            return;
        }
        if (parsed.equals(capabilities)) {
            return;
        }
        logger.debug("Capabilities of {}: {}", config.host, parsed);
        capabilities = parsed;
        updateThingChannels(parsed);
        values.keySet().forEach(this::updateChannelsForField);
    }

    /**
     * Adds the channels the device supports and removes the others. Idempotent: running it again with the same
     * capabilities changes nothing.
     */
    private void updateThingChannels(Capabilities caps) {
        ThingHandlerCallback callback = getCallback();
        if (callback == null) {
            return;
        }
        ThingBuilder builder = editThing();
        boolean changed = false;
        for (ChannelDefinition definition : CHANNELS) {
            ChannelUID uid = new ChannelUID(getThing().getUID(), definition.id());
            boolean supported = definition.supportedBy().test(caps);
            Channel existing = getThing().getChannel(uid);
            if (!supported && existing != null) {
                builder.withoutChannel(uid);
                changed = true;
            } else if (supported && existing == null) {
                builder.withChannel(callback.createChannelBuilder(uid, definition.type()).build());
                changed = true;
            }
        }
        if (changed) {
            updateThing(builder.build());
        }
    }

    private void updateChannelsForField(int field) {
        switch (field) {
            case FAN_MODE -> updateChannels(CHANNEL_FAN_POWER, CHANNEL_FAN_AUTO, CHANNEL_FAN_SPEED);
            case FAN_SPEED -> updateChannels(CHANNEL_FAN_SPEED, CHANNEL_FAN_SPEED_LEVEL);
            case FAN_DIRECTION -> updateChannels(CHANNEL_FAN_DIRECTION);
            case WHOOSH -> updateChannels(CHANNEL_FAN_WHOOSH);
            case ECO_MODE -> updateChannels(CHANNEL_FAN_ECO);
            case FAN_RPM -> updateChannels(CHANNEL_FAN_RPM);
            case FAN_OCCUPANCY -> updateChannels(CHANNEL_MOTION);
            case LIGHT_MODE -> updateChannels(CHANNEL_LIGHT_POWER, CHANNEL_LIGHT_AUTO, CHANNEL_LIGHT_LEVEL);
            case LIGHT_BRIGHTNESS -> updateChannels(CHANNEL_LIGHT_LEVEL);
            case LIGHT_COLOR_TEMPERATURE -> updateChannels(CHANNEL_LIGHT_COLOR_TEMPERATURE);
            case LIGHT_DIM_TO_WARM -> updateChannels(CHANNEL_LIGHT_DIM_TO_WARM);
            case LIGHT_TARGET -> updateChannels(CHANNEL_LIGHT_TARGET);
            case TEMPERATURE -> updateChannels(CHANNEL_TEMPERATURE);
            case HUMIDITY -> updateChannels(CHANNEL_HUMIDITY);
            case UVC -> updateChannels(CHANNEL_LIGHT_UVC);
            default -> logger.trace("Property {} of {} = {}", field, config.host, values.get(field));
        }
    }

    private void updateChannels(String... channelIds) {
        for (String channelId : channelIds) {
            if (getThing().getChannel(channelId) == null) {
                continue;
            }
            State state = stateFor(channelId);
            if (state != null) {
                updateState(channelId, state);
            }
        }
    }

    private @Nullable State stateFor(String channelId) {
        return switch (channelId) {
            case CHANNEL_FAN_POWER -> map(FAN_MODE, v -> OnOffType.from(v != MODE_OFF));
            case CHANNEL_FAN_AUTO -> map(FAN_MODE, v -> OnOffType.from(v == MODE_AUTO));
            case CHANNEL_FAN_SPEED -> fanSpeedState();
            case CHANNEL_FAN_SPEED_LEVEL -> map(FAN_SPEED, DecimalType::new);
            case CHANNEL_FAN_DIRECTION ->
                map(FAN_DIRECTION, v -> new StringType(v == 0 ? DIRECTION_FORWARD : DIRECTION_REVERSE));
            case CHANNEL_FAN_WHOOSH -> onOff(WHOOSH);
            case CHANNEL_FAN_ECO -> onOff(ECO_MODE);
            case CHANNEL_FAN_RPM -> map(FAN_RPM, v -> new QuantityType<>(v, Units.RPM));
            case CHANNEL_MOTION -> onOff(FAN_OCCUPANCY);
            case CHANNEL_LIGHT_POWER -> map(LIGHT_MODE, v -> OnOffType.from(v != MODE_OFF));
            case CHANNEL_LIGHT_AUTO -> map(LIGHT_MODE, v -> OnOffType.from(v == MODE_AUTO));
            case CHANNEL_LIGHT_LEVEL -> lightLevelState();
            case CHANNEL_LIGHT_COLOR_TEMPERATURE ->
                map(LIGHT_COLOR_TEMPERATURE, v -> new QuantityType<>(v, Units.KELVIN));
            case CHANNEL_LIGHT_DIM_TO_WARM -> onOff(LIGHT_DIM_TO_WARM);
            case CHANNEL_LIGHT_TARGET -> map(LIGHT_TARGET,
                    v -> v >= 0 && v < LIGHT_TARGETS.size() ? new StringType(LIGHT_TARGETS.get(v.intValue())) : null);
            case CHANNEL_LIGHT_UVC -> onOff(UVC);
            case CHANNEL_TEMPERATURE -> map(TEMPERATURE, v -> new QuantityType<>(v / 100.0, SIUnits.CELSIUS));
            case CHANNEL_HUMIDITY -> map(HUMIDITY, v -> new QuantityType<>(v / 100.0, Units.PERCENT));
            default -> null;
        };
    }

    private @Nullable State fanSpeedState() {
        Long mode = values.get(FAN_MODE);
        if (mode != null && mode == MODE_OFF) {
            return PercentType.ZERO;
        }
        // Property 45 is described as speed in percent elsewhere, but a Haiku H/I on firmware 3.3.7 reports 1 at
        // speed level 1, so the percentage is derived from the level instead.
        return map(FAN_SPEED, v -> new PercentType((int) Math.round(v * 100.0 / MAX_FAN_SPEED)));
    }

    /**
     * Rejects reports that cannot be represented, so they never replace the last valid value. Commands that adjust
     * the speed relative to the cached level rely on this.
     */
    private boolean isValid(Property property) {
        if (property.field() == FAN_SPEED && (property.value() < 0 || property.value() > MAX_FAN_SPEED)) {
            logger.debug("Ignoring invalid fan speed level {} from {}", property.value(), config.host);
            return false;
        }
        return true;
    }

    private @Nullable State lightLevelState() {
        Long mode = values.get(LIGHT_MODE);
        if (mode != null && mode == MODE_OFF) {
            return PercentType.ZERO;
        }
        return map(LIGHT_BRIGHTNESS, v -> new PercentType((int) Math.max(0, Math.min(100, v))));
    }

    private @Nullable State onOff(int field) {
        return map(field, v -> OnOffType.from(v != 0));
    }

    private @Nullable State map(int field, java.util.function.Function<Long, @Nullable State> mapper) {
        Long value = values.get(field);
        return value == null ? null : mapper.apply(value);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        String channelId = channelUID.getId();
        if (command instanceof RefreshType) {
            // The device pushes every change; answer from the last report instead of querying it per channel.
            updateChannels(channelId);
            return;
        }
        Connection current;
        synchronized (connectionLock) {
            current = connection;
        }
        if (current == null) {
            logger.debug("Ignoring command {} for {}: not connected", command, channelUID);
            return;
        }
        switch (channelId) {
            case CHANNEL_FAN_POWER -> {
                if (command instanceof OnOffType onOff) {
                    current.send(BafProtocol.writeProperty(FAN_MODE, onOff == OnOffType.ON ? MODE_ON : MODE_OFF));
                }
            }
            case CHANNEL_FAN_AUTO -> {
                if (command instanceof OnOffType onOff) {
                    current.send(BafProtocol.writeProperty(FAN_MODE, onOff == OnOffType.ON ? MODE_AUTO : MODE_OFF));
                }
            }
            case CHANNEL_FAN_SPEED -> handleFanSpeed(current, command);
            case CHANNEL_FAN_SPEED_LEVEL -> {
                if (command instanceof DecimalType level) {
                    setFanSpeedLevel(current, level.intValue());
                }
            }
            case CHANNEL_FAN_DIRECTION -> {
                if (command instanceof StringType direction) {
                    if (DIRECTION_FORWARD.equals(direction.toString())) {
                        current.send(BafProtocol.writeProperty(FAN_DIRECTION, 0));
                    } else if (DIRECTION_REVERSE.equals(direction.toString())) {
                        current.send(BafProtocol.writeProperty(FAN_DIRECTION, 1));
                    }
                }
            }
            case CHANNEL_FAN_WHOOSH -> sendSwitch(current, WHOOSH, command);
            case CHANNEL_FAN_ECO -> sendSwitch(current, ECO_MODE, command);
            case CHANNEL_LIGHT_POWER -> {
                if (command instanceof OnOffType onOff) {
                    current.send(BafProtocol.writeProperty(LIGHT_MODE, onOff == OnOffType.ON ? MODE_ON : MODE_OFF));
                }
            }
            case CHANNEL_LIGHT_AUTO -> {
                if (command instanceof OnOffType onOff) {
                    current.send(BafProtocol.writeProperty(LIGHT_MODE, onOff == OnOffType.ON ? MODE_AUTO : MODE_OFF));
                }
            }
            case CHANNEL_LIGHT_LEVEL -> handleLightLevel(current, command);
            case CHANNEL_LIGHT_COLOR_TEMPERATURE -> handleColorTemperature(current, command);
            case CHANNEL_LIGHT_DIM_TO_WARM -> sendSwitch(current, LIGHT_DIM_TO_WARM, command);
            case CHANNEL_LIGHT_TARGET -> {
                int index = LIGHT_TARGETS.indexOf(command.toString());
                if (index >= 0) {
                    current.send(BafProtocol.writeProperty(LIGHT_TARGET, index));
                }
            }
            case CHANNEL_LIGHT_UVC -> sendSwitch(current, UVC, command);
            default -> logger.debug("Channel {} does not accept commands", channelUID);
        }
    }

    private void sendSwitch(Connection target, int field, Command command) {
        if (command instanceof OnOffType onOff) {
            target.send(BafProtocol.writeProperty(field, onOff == OnOffType.ON ? 1 : 0));
        }
    }

    private void handleFanSpeed(Connection target, Command command) {
        if (command instanceof PercentType percent) {
            int value = percent.intValue();
            setFanSpeedLevel(target, value == 0 ? 0 : (int) Math.max(1, Math.round(value * MAX_FAN_SPEED / 100.0)));
        } else if (command instanceof OnOffType onOff) {
            target.send(BafProtocol.writeProperty(FAN_MODE, onOff == OnOffType.ON ? MODE_ON : MODE_OFF));
        } else if (command instanceof IncreaseDecreaseType direction) {
            long level = values.getOrDefault(FAN_SPEED, 0L);
            setFanSpeedLevel(target, (int) level + (direction == IncreaseDecreaseType.INCREASE ? 1 : -1));
        }
    }

    private void setFanSpeedLevel(Connection target, int requested) {
        if (requested <= 0) {
            target.send(BafProtocol.writeProperty(FAN_MODE, MODE_OFF));
            return;
        }
        // Set the speed before switching on, so the fan does not briefly resume at its previous speed.
        target.send(BafProtocol.writeProperty(FAN_SPEED, Math.min(requested, MAX_FAN_SPEED)));
        if (values.getOrDefault(FAN_MODE, (long) MODE_OFF) == MODE_OFF) {
            target.send(BafProtocol.writeProperty(FAN_MODE, MODE_ON));
        }
    }

    private void handleLightLevel(Connection target, Command command) {
        int level;
        if (command instanceof PercentType percent) {
            level = percent.intValue();
        } else if (command instanceof OnOffType onOff) {
            target.send(BafProtocol.writeProperty(LIGHT_MODE, onOff == OnOffType.ON ? MODE_ON : MODE_OFF));
            return;
        } else if (command instanceof IncreaseDecreaseType direction) {
            long current = values.getOrDefault(LIGHT_BRIGHTNESS, 0L);
            level = (int) Math.max(0, Math.min(100,
                    current + (direction == IncreaseDecreaseType.INCREASE ? BRIGHTNESS_STEP : -BRIGHTNESS_STEP)));
        } else {
            return;
        }
        if (level == 0) {
            target.send(BafProtocol.writeProperty(LIGHT_MODE, MODE_OFF));
            return;
        }
        target.send(BafProtocol.writeProperty(LIGHT_BRIGHTNESS, level));
        if (values.getOrDefault(LIGHT_MODE, (long) MODE_OFF) == MODE_OFF) {
            target.send(BafProtocol.writeProperty(LIGHT_MODE, MODE_ON));
        }
    }

    private void handleColorTemperature(Connection target, Command command) {
        Integer kelvin = null;
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> converted = quantity.toInvertibleUnit(Units.KELVIN);
            if (converted != null) {
                kelvin = converted.intValue();
            }
        } else if (command instanceof DecimalType decimal) {
            kelvin = decimal.intValue();
        }
        if (kelvin != null && kelvin > 0) {
            target.send(BafProtocol.writeProperty(LIGHT_COLOR_TEMPERATURE, kelvin));
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // nothing left to release
        }
    }

    /**
     * One TCP connection to the device and the thread reading from it.
     */
    private class Connection {
        private final Socket socket;
        private final OutputStream output;
        private final InputStream input;
        private volatile boolean closed;

        Connection(Socket socket) throws IOException {
            this.socket = socket;
            this.output = socket.getOutputStream();
            this.input = socket.getInputStream();
        }

        void start(String name) {
            // Reading blocks for the whole lifetime of the connection, so it gets its own thread rather than
            // occupying a thread of the shared scheduler.
            Thread reader = new Thread(this::read, "OH-binding-" + name);
            reader.setDaemon(true);
            reader.start();
        }

        /**
         * Reads until the connection is closed. However the loop ends, an open connection is released, so the
         * Thing cannot stay ONLINE with a socket and refresh job that nobody reads from.
         */
        private void read() {
            FrameDecoder decoder = new FrameDecoder();
            byte[] buffer = new byte[2048];
            String reason = null;
            try {
                while (!closed) {
                    int length = input.read(buffer);
                    if (length < 0) {
                        throw new EOFException("Connection closed by device");
                    }
                    for (byte[] frame : decoder.feed(buffer, length)) {
                        handleFrame(this, frame);
                    }
                }
            } catch (SocketTimeoutException e) {
                reason = "No data received from device";
            } catch (IOException e) {
                reason = e.getMessage();
            } catch (RuntimeException e) {
                logger.warn("Unexpected error while processing data from {}", config.host, e);
                reason = e.getMessage();
            } finally {
                if (!closed) {
                    handleConnectionFailure(this, reason);
                }
            }
        }

        void send(byte[] message) {
            if (closed) {
                return;
            }
            byte[] framed = BafProtocol.frame(message);
            try {
                synchronized (output) {
                    output.write(framed);
                    output.flush();
                }
            } catch (IOException e) {
                handleConnectionFailure(this, e.getMessage());
            }
        }

        void close() {
            closed = true;
            closeQuietly(socket);
        }
    }
}
