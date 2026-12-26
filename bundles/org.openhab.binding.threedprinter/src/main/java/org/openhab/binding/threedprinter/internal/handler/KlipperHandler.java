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
package org.openhab.binding.threedprinter.internal.handler;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.openhab.binding.threedprinter.internal.ThreedprinterBindingConstants.*;
import static org.openhab.binding.threedprinter.internal.api.dto.MoonrakerJson.*;

import java.text.MessageFormat;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.websocket.client.WebSocketClient;
import org.openhab.binding.threedprinter.internal.action.PrinterActions;
import org.openhab.binding.threedprinter.internal.api.AuthenticationService;
import org.openhab.binding.threedprinter.internal.api.MoonrakerApi;
import org.openhab.binding.threedprinter.internal.api.MoonrakerRestClient;
import org.openhab.binding.threedprinter.internal.api.MoonrakerRestClient.Failure;
import org.openhab.binding.threedprinter.internal.api.MoonrakerWebSocketClient;
import org.openhab.binding.threedprinter.internal.api.MoonrakerWebSocketClient.Event;
import org.openhab.binding.threedprinter.internal.api.MoonrakerWebSocketClient.Status;
import org.openhab.binding.threedprinter.internal.channel.ChannelDiscovery;
import org.openhab.binding.threedprinter.internal.channel.ChannelDiscovery.Component;
import org.openhab.binding.threedprinter.internal.channel.ChannelDiscovery.Discovery;
import org.openhab.binding.threedprinter.internal.channel.ChannelDiscovery.Kind;
import org.openhab.binding.threedprinter.internal.channel.ChannelStates;
import org.openhab.binding.threedprinter.internal.channel.ChannelStates.DynamicChannel;
import org.openhab.binding.threedprinter.internal.channel.DerivedChannelCalculator;
import org.openhab.binding.threedprinter.internal.channel.DerivedChannelCalculator.PrintEstimate;
import org.openhab.binding.threedprinter.internal.channel.PrinterState;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.Groups;
import org.openhab.binding.threedprinter.internal.config.KlipperConfiguration.InvalidConfiguration;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.i18n.LocaleProvider;
import org.openhab.core.i18n.TranslationProvider;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.ThingHandlerService;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelGroupTypeUID;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

/**
 * Coordinates one Moonraker Thing, its REST polling, subscription and command lifecycle.
 *
 * @author Scott Hanson - Initial Klipper support
 * @author Martin Grześlowski - Moonraker WebSocket support and extended Klipper integration
 */
@NonNullByDefault
public final class KlipperHandler extends BaseThingHandler {
    private static final ExecutorService COMMAND_EXECUTOR = ThreadPoolManager.getPool("threedprinterKlipperCommands");
    private static final List<String> STATIC_GROUPS = List.of("print", "file", "toolhead", "printer", "server");
    private static final String PROPERTY_CAMERA_ENABLED = "cameraEnabled";
    private static final long SNAPMAKER_CAMERA_WAKE_INTERVAL_SECONDS = 30;

    private final Object communicationLock = new Object();
    private final Logger logger = LoggerFactory.getLogger(KlipperHandler.class);
    private final HttpClient http;
    private final WebSocketClient webSockets;
    private final Clock clock;
    private final TranslationProvider i18n;
    private final LocaleProvider localeProvider;
    private final DerivedChannelCalculator calculator;
    private final ChannelDiscovery discovery = new ChannelDiscovery();
    private @Nullable Connection active;

    public KlipperHandler(Thing thing, HttpClient http, WebSocketClient webSockets, Clock clock,
            TranslationProvider i18n, LocaleProvider localeProvider) {
        super(thing);
        this.http = http;
        this.webSockets = webSockets;
        this.clock = clock;
        this.i18n = i18n;
        this.localeProvider = localeProvider;
        calculator = new DerivedChannelCalculator(clock);
    }

    public String formatActionResult(String action, Object... arguments) {
        var locale = localeProvider.getLocale();
        String key = "action." + action + ".result";
        String pattern = i18n.getText(FrameworkUtil.getBundle(KlipperHandler.class), key, null, locale);
        if (pattern != null) {
            try {
                return new MessageFormat(pattern, locale).format(arguments);
            } catch (IllegalArgumentException e) {
                logger.debug("Invalid Moonraker action translation for {}", key, e);
            }
        }
        String fallback = i18n.getText(FrameworkUtil.getBundle(KlipperHandler.class), "action.result.accepted", null,
                locale);
        return fallback != null ? fallback : "Moonraker action accepted.";
    }

    @Override
    public Collection<Class<? extends ThingHandlerService>> getServices() {
        return List.of(PrinterActions.class);
    }

    @Override
    public void initialize() {
        synchronized (communicationLock) {
            try {
                internalInitialize();
            } catch (Exception e) {
                logger.debug("Unexpected error initializing Moonraker Thing {}", getThing().getUID(), e);
                try {
                    dispose();
                } catch (Exception cleanupError) {
                    logger.debug("Could not clean up Moonraker Thing {} after initialization failed",
                            getThing().getUID(), cleanupError);
                }
                updateStatus(ThingStatus.OFFLINE, "@text/offline.initialization");
            }
        }
    }

    private void internalInitialize() {
        dispose();
        Groups configuration;
        try {
            configuration = getConfigAs(KlipperConfiguration.class).validate();
        } catch (InvalidConfiguration e) {
            logger.debug("Invalid Moonraker configuration for {}", getThing().getUID(), e);
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, e.getMessage());
            return;
        } catch (IllegalArgumentException e) {
            logger.debug("Could not read Moonraker configuration for {}", getThing().getUID(), e);
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.configuration");
            return;
        }
        MoonrakerRestClient rest = new MoonrakerRestClient(http, configuration.connection());
        AuthenticationService authentication = new AuthenticationService(rest, configuration.authentication(), clock);
        Connection connection = new Connection(configuration, rest, new MoonrakerApi(rest, authentication));
        connection.channelIds = channelIds(getThing().getChannels());
        connection.cameraEnabled = !"false".equals(getThing().getProperties().get(PROPERTY_CAMERA_ENABLED));
        active = connection;
        addStaticChannels(connection);
        updateStatus(ThingStatus.UNKNOWN, "@text/status.connecting");
        publishState(connection, CHANNEL_CAMERA_ENABLED, OnOffType.from(connection.cameraEnabled));
        if (!connection.cameraEnabled) {
            publishState(connection, CHANNEL_CAMERA_SNAPSHOT, UnDefType.UNDEF);
        }
        schedulePoll(connection, 0);
        scheduleCameraSnapshot(connection, 0);
    }

    @Override
    public void dispose() {
        synchronized (communicationLock) {
            Connection connection = active;
            active = null;
            if (connection != null) {
                discardCommands(connection);
                cancel(connection.poll);
                cancel(connection.reconnect);
                cancel(connection.metadata);
                cancelCameraSnapshot(connection);
                closeSocket(connection);
                connection.rest.close();
            }
        }
    }

    public boolean refresh() {
        synchronized (communicationLock) {
            Connection connection = active;
            if (connection == null) {
                return false;
            }
            if (connection.polling) {
                connection.refreshRequested = true;
            } else {
                schedulePoll(connection, 0);
            }
            return true;
        }
    }

    private void schedulePoll(Connection connection, long seconds) {
        cancel(connection.poll);
        connection.poll = scheduler.schedule(() -> poll(connection), seconds, SECONDS);
    }

    private void poll(Connection connection) {
        long epoch;
        Discovery known;
        PrinterState baseline;
        synchronized (communicationLock) {
            if (!connection.equals(active) || connection.polling) {
                return;
            }
            connection.polling = true;
            connection.poll = null;
            epoch = connection.klippyEpoch;
            known = connection.discovery;
            baseline = connection.state;
        }

        long next = connection.config.synchronization().refreshInterval().toSeconds();
        try {
            JsonObject server = connection.api.serverInfo();
            boolean ready = Boolean.TRUE.equals(bool(server, "klippy_connected"))
                    && "ready".equals(string(server, "klippy_state"));
            JsonObject printer = Boolean.TRUE.equals(bool(server, "klippy_connected"))
                    ? optional(connection.api::printerInfo)
                    : new JsonObject();
            Discovery found = known;
            JsonObject snapshot = new JsonObject();
            JsonObject settings = connection.settings;
            boolean rediscovered = false;
            boolean restarted = false;
            if (ready) {
                try {
                    Double previousPid = number(baseline.printer(), "process_id");
                    Double currentPid = number(printer, "process_id");
                    restarted = previousPid != null && currentPid != null && !previousPid.equals(currentPid);
                    if (!connection.rediscover && !restarted) {
                        snapshot = query(connection, found);
                        Double timestamp = number(snapshot, "eventtime");
                        // The query started after the baseline was observed. A lower time here is not an
                        // older response overtaken by a WebSocket notification while the request was in flight.
                        restarted = timestamp != null && timestamp < baseline.eventTime();
                    }
                    if (connection.rediscover || restarted) {
                        Set<String> names = connection.api.objects();
                        found = discovery.discover(names);
                        snapshot = query(connection, found);
                        settings = new JsonObject();
                        rediscovered = true;
                    }
                    if (found.hasSettings() && settings.isEmpty()) {
                        settings = readSettings(connection, found);
                    }
                } catch (Failure e) {
                    JsonObject current = connection.api.serverInfo();
                    if (Boolean.TRUE.equals(bool(current, "klippy_connected"))
                            && "ready".equals(string(current, "klippy_state"))) {
                        throw e;
                    }
                    server = current;
                    printer = new JsonObject();
                    ready = false;
                }
            }
            JsonObject system = optional(connection.api::processStats);
            JsonObject disk = object(optional(connection.api::directoryInfo).get("disk_usage"));
            acceptPoll(connection, epoch, ready, server, printer, system, disk, found, snapshot, settings, rediscovered,
                    restarted);
        } catch (Failure failure) {
            next = pollFailed(connection, epoch, failure);
        } finally {
            synchronized (communicationLock) {
                if (connection.equals(active)) {
                    connection.polling = false;
                    boolean immediate = connection.refreshRequested;
                    connection.refreshRequested = false;
                    schedulePoll(connection, immediate ? 0 : next);
                }
            }
        }
    }

    private static JsonObject query(Connection connection, Discovery found) {
        return found.objects().isEmpty() ? new JsonObject() : connection.api.query(found.objects());
    }

    private JsonObject readSettings(Connection connection, Discovery found) {
        JsonObject response = optional(() -> connection.api.query(Map.of("configfile", "settings")));
        var settings = object(at(response, "status", "configfile", "settings"));
        JsonObject limits = new JsonObject();
        if (settings.isEmpty()) {
            return limits;
        }
        JsonObject printer = object(settings.get("printer"));
        if (settings.has("printer")) {
            JsonObject motion = new JsonObject();
            copyNumber(printer, motion, "max_z_velocity");
            limits.add("printer", motion);
        }
        found.components().stream() //
                .filter(component -> component.kind() == Kind.HEATER) //
                .forEachOrdered(component -> {
                    JsonObject heater = object(settings.get(component.object().toLowerCase(Locale.ROOT)));
                    JsonObject heaterLimits = new JsonObject();
                    copyNumber(heater, heaterLimits, "min_temp");
                    copyNumber(heater, heaterLimits, "max_temp");
                    limits.add(component.object(), heaterLimits);
                });
        return limits;
    }

    private static void copyNumber(JsonObject source, JsonObject destination, String key) {
        Double value = number(source, key);
        if (value != null) {
            destination.addProperty(key, value);
        }
    }

    private void acceptPoll(Connection connection, long epoch, boolean ready, JsonObject server, JsonObject printer,
            JsonObject system, JsonObject disk, Discovery found, JsonObject snapshot, JsonObject settings,
            boolean rediscovered, boolean restarted) {
        synchronized (communicationLock) {
            if (!connection.equals(active) || epoch != connection.klippyEpoch) {
                return;
            }

            if (ready) {
                if (restarted) {
                    invalidatePrinter(connection);
                    closeSocket(connection);
                }
                connection.settings = settings;
                if (!connection.discovery.equals(found)) {
                    connection.discovery = found;
                    reconcileChannels(connection, found.components());
                    closeSocket(connection);
                }
                connection.rediscover = false;
                Double timestamp = number(snapshot, "eventtime");
                if (timestamp != null && snapshot.get("status") instanceof JsonObject status) {
                    connection.state = connection.state.replaceSnapshot(status, timestamp, clock.instant());
                }
            } else if (connection.state.ready()) {
                invalidatePrinter(connection);
            }

            connection.state = connection.state.withServer(server, printer, system, disk, clock.instant());
            connection.pollDelay = connection.config.synchronization().reconnectInterval().toSeconds();
            updateProperties(connection, rediscovered && ready);
            if (ready) {
                updateStatus(ThingStatus.ONLINE);
            } else {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.comm-error-klippy-not-ready");
            }
            publish(connection);
            if (ready) {
                scheduleSocket(connection, 0);
            }
        }
    }

    private JsonObject optional(Supplier<JsonObject> request) {
        try {
            return request.get();
        } catch (Failure e) {
            logger.debug("Optional Moonraker data unavailable", e);
            return new JsonObject();
        }
    }

    private long pollFailed(Connection connection, long epoch, Failure failure) {
        synchronized (communicationLock) {
            long delay = connection.pollDelay;
            if (connection.equals(active) && epoch == connection.klippyEpoch) {
                connection.pollDelay = backoff(connection, delay);
                discardCommands(connection);
                closeSocket(connection);
                connection.state = connection.state.clearAll();
                connection.settings = new JsonObject();
                connection.estimate = null;
                connection.metadataJob = Long.MIN_VALUE;
                connection.rediscover = true;
                boolean authentication = failure.status() == 401 || failure.status() == 403;
                updateStatus(
                        authentication ? ThingStatusDetail.CONFIGURATION_ERROR : ThingStatusDetail.COMMUNICATION_ERROR,
                        authentication ? "@text/offline.authentication" : "@text/offline.communication");
                publish(connection);
            }
            return delay;
        }
    }

    private void addStaticChannels(Connection connection) {
        var callback = getCallback();
        if (callback == null) {
            return;
        }
        Thing thing = getThing();
        List<Channel> channels = new ArrayList<>(thing.getChannels());
        for (String id : List.of(CHANNEL_CAMERA_SNAPSHOT, CHANNEL_CAMERA_ENABLED)) {
            if (thing.getChannel(id) == null) {
                ChannelUID uid = new ChannelUID(thing.getUID(), id);
                channels.add(callback.createChannelBuilder(uid, new ChannelTypeUID(BINDING_ID, id)).build());
            }
        }
        for (String group : STATIC_GROUPS) {
            var groupUID = new ChannelGroupUID(thing.getUID(), group);
            var type = new ChannelGroupTypeUID(BINDING_ID, group);
            for (ChannelBuilder builder : callback.createChannelBuilders(groupUID, type)) {
                Channel channel = builder.build();
                if (thing.getChannel(channel.getUID()) == null) {
                    channels.add(channel);
                }
            }
        }
        if (channels.size() != thing.getChannels().size()) {
            connection.channelIds = channelIds(channels);
            updateThing(editThing().withChannels(channels).build());
        }
    }

    private void reconcileChannels(Connection connection, List<Component> components) {
        addStaticChannels(connection);
        List<Channel> channels = new ArrayList<>();
        Map<String, Channel> existing = new HashMap<>();
        for (Channel channel : getThing().getChannels()) {
            ChannelUID uid = channel.getUID();
            String group = uid.getGroupId();
            if (group == null ? !ChannelStates.isExtraToolChannel(uid.getId()) : STATIC_GROUPS.contains(group)) {
                channels.add(channel);
            } else {
                existing.put(uid.getId(), channel);
            }
        }
        components.stream() //
                .flatMap(component -> ChannelStates.dynamicChannels(component).stream() //
                        .map(definition -> dynamicChannel(component, definition, existing.get(definition.id())))) //
                .forEachOrdered(channels::add);
        connection.channelIds = channelIds(channels);
        connection.published.keySet().retainAll(connection.channelIds);
        if (!channels.equals(getThing().getChannels())) {
            updateThing(editThing().withChannels(channels).build());
        }
    }

    private Channel dynamicChannel(Component component, DynamicChannel definition, @Nullable Channel previous) {
        ChannelTypeUID type = new ChannelTypeUID(BINDING_ID, definition.type());
        String label = definition.type().startsWith("heater-") ? heaterChannelLabel(component, definition.type())
                : null;
        if (previous != null && type.equals(previous.getChannelTypeUID())) {
            return label == null || label.equals(previous.getLabel()) ? previous
                    : ChannelBuilder.create(previous).withLabel(label).build();
        }
        ChannelUID uid = new ChannelUID(getThing().getUID(), definition.id());
        ChannelBuilder builder = ChannelBuilder.create(uid, definition.itemType()).withType(type);
        if (label != null) {
            builder.withLabel(label);
        } else if (ChannelStates.isExtraToolChannel(definition.id())) {
            int separator = definition.id().lastIndexOf('-');
            String tool = definition.id().substring(separator + 1);
            String suffix = CHANNEL_NOZZLE_TEMPERATURE_SETPOINT.equals(definition.type()) ? " Setpoint"
                    : " Temperature";
            builder.withLabel("Nozzle " + tool + suffix);
        }
        return builder.build();
    }

    private @Nullable String heaterChannelLabel(Component component, String type) {
        var bundle = FrameworkUtil.getBundle(KlipperHandler.class);
        var locale = localeProvider.getLocale();
        String measurement = Objects.requireNonNullElse(
                i18n.getText(bundle, "channel-type." + BINDING_ID + "." + type + ".label", null, locale),
                type.substring("heater-".length()));
        String object = component.object();
        if ("heater_bed".equals(object)) {
            return i18n.getText(bundle, "channel.dynamic.heater.bed", "Bed {0}", locale, measurement);
        }
        if (object.startsWith("extruder")) {
            String index = "extruder".equals(object) ? "0" : object.substring("extruder".length());
            return i18n.getText(bundle, "channel.dynamic.heater.extruder", "Extruder {0} {1}", locale, index,
                    measurement);
        }
        String name = object.substring(object.indexOf(' ') + 1);
        return i18n.getText(bundle, "channel.dynamic.heater.named", "Heater {0} {1}", locale, name, measurement);
    }

    private static Set<String> channelIds(Collection<Channel> channels) {
        return channels.stream() //
                .map(Channel::getUID) //
                .map(ChannelUID::getId) //
                .collect(Collectors.toSet());
    }

    private void updateProperties(Connection connection, boolean rediscovered) {
        Map<String, String> properties = new HashMap<>(getThing().getProperties());
        Map<String, String> updated = new HashMap<>(properties);
        put(updated, "hostname", string(connection.state.printer(), "hostname"));
        put(updated, "klipperVersion", string(connection.state.printer(), "software_version"));
        put(updated, "moonrakerVersion", string(connection.state.server(), "moonraker_version"));
        if (rediscovered) {
            Set<String> retained = connection.discovery.microcontrollers().stream() //
                    .map(mcu -> mcu.replace(' ', '.')) //
                    .flatMap(key -> Stream.of(key + ".version", key + ".build")) //
                    .collect(Collectors.toSet());
            updated.keySet()
                    .removeIf(key -> key.matches("mcu(?:\\..+)?\\.(?:version|build)") && !retained.contains(key));
        }
        for (String mcu : connection.discovery.microcontrollers()) {
            JsonObject values = connection.state.component(mcu);
            String key = mcu.replace(' ', '.');
            put(updated, key + ".version", string(values, "mcu_version"));
            put(updated, key + ".build", string(values, "mcu_build_versions"));
        }
        if (!updated.keySet().containsAll(properties.keySet())) {
            updateThing(editThing().withProperties(updated).build());
        } else if (!updated.equals(properties)) {
            updateProperties(updated);
        }
    }

    private static void put(Map<String, String> properties, String key, @Nullable String value) {
        if (value != null && !value.isBlank()) {
            properties.put(key, value);
        }
    }

    private void scheduleSocket(Connection connection, long delay) {
        if (connection.socket == null && connection.reconnect == null && connection.state.ready()) {
            connection.reconnect = scheduler.schedule(() -> connectSocket(connection), delay, SECONDS);
        }
    }

    private void connectSocket(Connection connection) {
        MoonrakerWebSocketClient socket;
        JsonObject objects;
        long generation;
        synchronized (communicationLock) {
            if (!connection.equals(active) || !connection.state.ready() || connection.socket != null) {
                connection.reconnect = null;
                return;
            }
            connection.reconnect = null;
            generation = ++connection.socketGeneration;
            socket = new MoonrakerWebSocketClient(event -> socketEvent(connection, generation, event));
            connection.socket = socket;
            objects = connection.discovery.subscription();
        }
        socket.subscriptionResult().thenRun(() -> socketSubscribed(connection, generation));
        try {
            var headers = connection.api.webSocketHeaders();
            synchronized (communicationLock) {
                if (!connection.equals(active) || connection.socketGeneration != generation) {
                    socket.close();
                    return;
                }
            }
            socket.connect(webSockets, connection.config.connection().webSocketUrl(), headers,
                    connection.config.connection().timeout(), objects);
        } catch (Failure e) {
            logger.debug("Moonraker WebSocket unavailable", e);
            socket.close();
        }
    }

    private void socketSubscribed(Connection connection, long generation) {
        synchronized (communicationLock) {
            if (connection.equals(active) && generation == connection.socketGeneration) {
                connection.socketConnected = true;
                connection.nextCameraWake = Instant.MIN;
                connection.socketDelay = connection.config.synchronization().reconnectInterval().toSeconds();
                publish(connection);
            }
        }
    }

    private void socketEvent(Connection connection, long generation, Event event) {
        synchronized (communicationLock) {
            if (!connection.equals(active) || generation != connection.socketGeneration) {
                return;
            }
            switch (event) {
                case Status status -> {
                    if (connection.state.ready()) {
                        if (status.snapshot()) {
                            connection.state = connection.state.replaceSnapshot(status.status(), status.eventTime(),
                                    clock.instant());
                            publish(connection);
                        } else if (status.eventTime() >= connection.state.eventTime()) {
                            connection.state = connection.state.merge(status.status(), status.eventTime(),
                                    clock.instant());
                            publish(connection, status.status().keySet());
                        }
                    }
                }
                case MoonrakerWebSocketClient.Lifecycle lifecycle -> {
                    switch (lifecycle) {
                        case SOCKET_CLOSED -> {
                            connection.socket = null;
                            boolean wasSubscribed = connection.socketConnected;
                            connection.socketConnected = false;
                            long delay = connection.socketDelay;
                            connection.socketDelay = backoff(connection, delay);
                            scheduleSocket(connection, delay);
                            if (wasSubscribed) {
                                refresh();
                            }
                        }
                        case KLIPPY_READY -> {
                            invalidatePrinter(connection);
                            closeSocket(connection);
                            refresh();
                        }
                        case KLIPPY_DISCONNECTED, KLIPPY_SHUTDOWN -> {
                            invalidatePrinter(connection);
                            JsonObject server = connection.state.server();
                            boolean shutdown = lifecycle == MoonrakerWebSocketClient.Lifecycle.KLIPPY_SHUTDOWN;
                            server.addProperty("klippy_connected", shutdown);
                            server.addProperty("klippy_state", shutdown ? "shutdown" : "disconnected");
                            connection.state = connection.state.withServer(server, new JsonObject(),
                                    connection.state.system(), connection.state.disk(), clock.instant());
                            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                                    "@text/offline.comm-error-klippy-not-ready");
                            refresh();
                        }
                    }
                    publish(connection);
                }
            }
        }
    }

    private void invalidatePrinter(Connection connection) {
        connection.klippyEpoch++;
        discardCommands(connection);
        connection.state = connection.state.clearPrinter();
        connection.settings = new JsonObject();
        connection.estimate = null;
        connection.metadataJob = Long.MIN_VALUE;
        connection.rediscover = true;
    }

    private static long backoff(Connection connection, long delay) {
        return Math.min(delay * 2, connection.config.synchronization().reconnectMaxInterval().toSeconds());
    }

    private static void closeSocket(Connection connection) {
        cancel(connection.reconnect);
        connection.reconnect = null;
        connection.socketGeneration++;
        MoonrakerWebSocketClient socket = connection.socket;
        connection.socket = null;
        connection.socketConnected = false;
        if (socket != null) {
            socket.close();
        }
    }

    private void publish(Connection connection) {
        publish(connection, null);
    }

    private void publish(Connection connection, @Nullable Set<String> changedObjects) {
        PrintEstimate estimate = connection.estimate;
        if (estimate == null || changedObjects == null || changedObjects.contains("print_stats")
                || changedObjects.contains("virtual_sdcard")) {
            estimate = calculator.print(connection.state, estimate);
            connection.estimate = estimate;
        }
        Map<String, State> values = ChannelStates.values(connection.state, estimate, calculator,
                connection.discovery.components(), connection.socketConnected, changedObjects);
        values.forEach((id, value) -> publishState(connection, id, value));

        String filename = connection.state.filename();
        long job = connection.state.job();
        RawType preview = connection.preview;
        publishState(connection, CHANNEL_JOB_PREVIEW,
                preview != null && connection.previewJob == job ? preview : UnDefType.UNDEF);
        if (filename != null && !filename.isBlank() && connection.metadata == null && connection.metadataJob != job
                && (connection.metadataAttemptJob != job
                        || !clock.instant().isBefore(connection.nextMetadataAttempt))) {
            connection.metadata = scheduler.schedule(() -> fetchMetadata(connection, job, filename), 0, SECONDS);
        }
    }

    private void publishState(Connection connection, String id, State value) {
        if (connection.channelIds.contains(id) && !value.equals(connection.published.get(id))) {
            connection.published.put(id, value);
            updateState(id, value);
        }
    }

    private void fetchMetadata(Connection connection, long job, String filename) {
        JsonObject metadata = new JsonObject();
        boolean metaAvailable = false;
        boolean previewAvailable = false;
        RawType preview = null;
        try {
            metadata = connection.api.metadata(filename);
            metaAvailable = true;
            byte @Nullable [] image = connection.api.thumbnail(filename, metadata);
            if (image != null && image.length > 0) {
                preview = new RawType(image, "image/png");
            }
            previewAvailable = true;
        } catch (Failure failure) {
            logger.debug("Moonraker file metadata or preview unavailable", failure);
        }
        synchronized (communicationLock) {
            if (!connection.equals(active)) {
                return;
            }
            connection.metadata = null;
            connection.metadataAttemptJob = job;
            connection.nextMetadataAttempt = clock.instant()
                    .plus(connection.config.synchronization().refreshInterval());
            if (metaAvailable && job == connection.state.job() && filename.equals(connection.state.filename())) {
                if (previewAvailable) {
                    connection.metadataJob = job;
                }
                connection.preview = preview;
                connection.previewJob = job;
                connection.state = connection.state.withMetadata(metadata, job);
                publish(connection);
            }
        }
    }

    private void scheduleCameraSnapshot(Connection connection, long delayMillis) {
        if (connection.cameraEnabled && connection.cameraSnapshot == null && isLinked(CHANNEL_CAMERA_SNAPSHOT)) {
            long generation = connection.cameraGeneration;
            connection.cameraSnapshot = scheduler.schedule(() -> fetchCameraSnapshot(connection, generation),
                    delayMillis, MILLISECONDS);
        }
    }

    private void refreshCameraSnapshot(Connection connection) {
        ScheduledFuture<?> pending = connection.cameraSnapshot;
        if (pending != null && pending.getDelay(NANOSECONDS) > 0) {
            cancelCameraSnapshot(connection);
        }
        scheduleCameraSnapshot(connection, 0);
    }

    private static void cancelCameraSnapshot(Connection connection) {
        connection.cameraGeneration++;
        ScheduledFuture<?> pending = connection.cameraSnapshot;
        connection.cameraSnapshot = null;
        if (pending != null) {
            pending.cancel(true);
        }
    }

    private void setCameraEnabled(Connection connection, boolean enabled) {
        if (connection.cameraEnabled != enabled) {
            connection.cameraEnabled = enabled;
            connection.nextCameraWake = Instant.MIN;
            if (!enabled) {
                cancelCameraSnapshot(connection);
            }
            updateProperty(PROPERTY_CAMERA_ENABLED, Boolean.toString(enabled));
        }
        if (enabled) {
            scheduleCameraSnapshot(connection, 0);
        } else {
            publishState(connection, CHANNEL_CAMERA_SNAPSHOT, UnDefType.UNDEF);
        }
        OnOffType state = OnOffType.from(enabled);
        // A linked Item can lose its state while the camera setting stays the same.
        connection.published.put(CHANNEL_CAMERA_ENABLED, state);
        updateState(CHANNEL_CAMERA_ENABLED, state);
    }

    private void fetchCameraSnapshot(Connection connection, long generation) {
        synchronized (communicationLock) {
            if (!connection.equals(active) || generation != connection.cameraGeneration) {
                return;
            }
        }
        State state = UnDefType.UNDEF;
        try {
            var snapshot = connection.api.cameraSnapshot(connection.config.camera().snapshotUrl(),
                    () -> wakeSnapmakerCamera(connection, generation));
            if (snapshot != null) {
                state = new RawType(snapshot.data(), snapshot.mediaType());
            }
        } catch (Failure e) {
            logger.debug("Klipper camera snapshot unavailable", e);
        } finally {
            synchronized (communicationLock) {
                if (connection.equals(active) && generation == connection.cameraGeneration) {
                    connection.cameraSnapshot = null;
                    publishState(connection, CHANNEL_CAMERA_SNAPSHOT, state);
                    scheduleCameraSnapshot(connection, connection.config.camera().refreshInterval().toMillis());
                }
            }
        }
    }

    private void wakeSnapmakerCamera(Connection connection, long generation) {
        synchronized (communicationLock) {
            MoonrakerWebSocketClient socket = connection.socket;
            Instant now = clock.instant();
            if (connection.equals(active) && generation == connection.cameraGeneration && connection.socketConnected
                    && socket != null && !now.isBefore(connection.nextCameraWake) && socket.wakeSnapmakerCamera()) {
                connection.nextCameraWake = now.plusSeconds(SNAPMAKER_CAMERA_WAKE_INTERVAL_SECONDS);
            }
        }
    }

    private static void cancel(@Nullable ScheduledFuture<?> future) {
        if (future != null) {
            future.cancel(false);
        }
    }

    @Override
    public void channelLinked(ChannelUID uid) {
        synchronized (communicationLock) {
            Connection connection = active;
            if (connection != null) {
                State state = connection.published.get(uid.getId());
                if (state != null) {
                    updateState(uid, state);
                }
                if (CHANNEL_CAMERA_SNAPSHOT.equals(uid.getId())) {
                    scheduleCameraSnapshot(connection, 0);
                }
            }
        }
    }

    @Override
    public void channelUnlinked(ChannelUID uid) {
        if (CHANNEL_CAMERA_SNAPSHOT.equals(uid.getId())) {
            synchronized (communicationLock) {
                Connection connection = active;
                if (connection != null && !isLinked(uid)) {
                    cancelCameraSnapshot(connection);
                }
            }
        }
    }

    @Override
    public void handleCommand(ChannelUID uid, Command command) {
        if (CHANNEL_CAMERA_ENABLED.equals(uid.getId()) && command instanceof OnOffType enabled) {
            synchronized (communicationLock) {
                Connection connection = active;
                if (connection != null) {
                    setCameraEnabled(connection, enabled == OnOffType.ON);
                }
            }
            return;
        }
        if (command == RefreshType.REFRESH) {
            synchronized (communicationLock) {
                Connection connection = active;
                if (connection != null) {
                    State current = connection.published.get(uid.getId());
                    if (current != null) {
                        updateState(uid, current);
                    }
                    if (CHANNEL_CAMERA_SNAPSHOT.equals(uid.getId())) {
                        refreshCameraSnapshot(connection);
                    } else if (!CHANNEL_CAMERA_ENABLED.equals(uid.getId())) {
                        refresh();
                    }
                }
            }
            return;
        }
        submit(connection -> channelCommand(connection, uid, command)).whenComplete((result, error) -> {
            if (error != null) {
                logger.debug("Moonraker command for {} rejected or failed", uid, error);
            }
        });
    }

    private void channelCommand(Connection connection, ChannelUID uid, Command command) {
        switch (uid.getId()) {
            case "print#control" -> {
                if (command instanceof StringType value) {
                    connection.commands.printControl(value.toString());
                }
            }
            case "print#paused", CHANNEL_PAUSE_RESUME -> {
                if (command instanceof OnOffType pause) {
                    connection.commands.printControl(pause == OnOffType.ON ? "PAUSE" : "RESUME");
                }
            }
            case CHANNEL_CANCEL -> {
                if (command == OnOffType.ON) {
                    try {
                        connection.commands.printControl("CANCEL");
                    } finally {
                        synchronized (communicationLock) {
                            if (connection.equals(active)) {
                                updateState(CHANNEL_CANCEL, OnOffType.OFF);
                            }
                        }
                    }
                }
            }
            case CHANNEL_FAN_SPEED -> connection.commands.setFan("fan", commandNumber(command, "%"));
            case "toolhead#speedFactor", CHANNEL_PRINT_SPEED ->
                connection.commands.setSpeedFactor(commandNumber(command, "%"));
            case "toolhead#extrusionFactor" -> connection.commands.setExtrusionFactor(commandNumber(command, "%"));
            default -> {
                String group = uid.getGroupId();
                if (group == null) {
                    for (Component component : connection.discovery.components()) {
                        if (ChannelStates.matchesLegacySetpoint(component, uid.getId())) {
                            connection.commands.setHeater(component.object(), commandNumber(command, "°C"),
                                    connection.settings);
                            break;
                        }
                    }
                    return;
                }
                Component component = connection.discovery.components().stream() //
                        .filter(Component::controllable) //
                        .filter(candidate -> group.equals(candidate.group())) //
                        .findFirst() //
                        .orElse(null);
                if (component == null) {
                    return;
                }
                String id = uid.getIdWithoutGroup();
                if ("targetTemperature".equals(id) && component.kind() == Kind.HEATER) {
                    connection.commands.setHeater(component.object(), commandNumber(command, "°C"),
                            connection.settings);
                } else if ("speed".equals(id) && component.kind() == Kind.FAN) {
                    double value = command instanceof OnOffType on ? (on == OnOffType.ON ? 100 : 0)
                            : commandNumber(command, "%");
                    connection.commands.setFan(component.object(), value);
                }
            }
        }
    }

    private static double commandNumber(Command command, String unit) {
        if (command instanceof QuantityType<?> quantity) {
            QuantityType<?> converted = quantity.toUnit(unit);
            if (converted != null) {
                return converted.doubleValue();
            }
        } else if (command instanceof DecimalType number) {
            return number.doubleValue();
        }
        throw new IllegalArgumentException("Invalid numerical channel command");
    }

    public void startPrint(String filename) {
        execute(connection -> connection.commands.startPrint(filename));
    }

    public void printControl(String command) {
        execute(connection -> connection.commands.printControl(command));
    }

    public void home(@Nullable String axis) {
        execute(connection -> connection.commands.home(axis));
    }

    public void move(String axis, double distance, double speed, boolean relative) {
        execute(connection -> connection.commands.move(axis, distance, speed, relative, connection.settings));
    }

    public void setHeater(String name, double temperature) {
        execute(connection -> {
            if (connection.discovery.components().stream()
                    .noneMatch(c -> c.kind() == Kind.HEATER && name.equals(c.object()))) {
                throw new IllegalArgumentException("Heater is unavailable");
            }
            connection.commands.setHeater(name, temperature, connection.settings);
        });
    }

    public void turnOffHeaters() {
        execute(connection -> connection.commands.turnOffHeaters());
    }

    public void setFan(String name, double percentage) {
        execute(connection -> {
            if (connection.discovery.components().stream()
                    .noneMatch(c -> c.kind() == Kind.FAN && c.controllable() && name.equals(c.object()))) {
                throw new IllegalArgumentException("Fan is unavailable");
            }
            connection.commands.setFan(name, percentage);
        });
    }

    public void setSpeedFactor(double percentage) {
        execute(connection -> connection.commands.setSpeedFactor(percentage));
    }

    public void setExtrusionFactor(double percentage) {
        execute(connection -> connection.commands.setExtrusionFactor(percentage));
    }

    private void execute(Consumer<Connection> action) {
        try {
            submit(action).join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            throw e;
        }
    }

    private CompletableFuture<@Nullable Void> submit(Consumer<Connection> action) {
        synchronized (communicationLock) {
            Connection connection = active;
            if (connection == null || !connection.state.ready()) {
                return CompletableFuture.failedFuture(new IllegalStateException("Moonraker printer is unavailable"));
            }
            if (connection.pendingCommands.size() >= connection.config.commands().maxPendingCommands()) {
                return CompletableFuture.failedFuture(new IllegalStateException("Moonraker command queue is full"));
            }
            CompletableFuture<@Nullable Void> result = new CompletableFuture<>();
            connection.pendingCommands.addLast(new PendingCommand(action, result));
            if (!connection.runningCommands) {
                connection.runningCommands = true;
                COMMAND_EXECUTOR.execute(() -> drainCommands(connection));
            }
            return result;
        }
    }

    private void drainCommands(Connection connection) {
        while (true) {
            PendingCommand pending;
            synchronized (communicationLock) {
                if (connection.pendingCommands.isEmpty()) {
                    connection.runningCommands = false;
                    return;
                }
                pending = connection.pendingCommands.removeFirst();
            }
            try {
                pending.action().accept(connection);
                synchronized (communicationLock) {
                    if (connection.equals(active) && !connection.socketConnected) {
                        refresh();
                    }
                }
                pending.result().complete(null);
            } catch (RuntimeException e) {
                pending.result().completeExceptionally(e);
            }
        }
    }

    private static void discardCommands(Connection connection) {
        while (!connection.pendingCommands.isEmpty()) {
            PendingCommand pending = connection.pendingCommands.removeFirst();
            pending.result().completeExceptionally(new IllegalStateException("Moonraker connection changed"));
        }
    }

    private record PendingCommand(Consumer<Connection> action, CompletableFuture<@Nullable Void> result) {
    }

    private static final class Connection {
        final Groups config;
        final MoonrakerRestClient rest;
        final MoonrakerApi api;
        final PrinterCommands commands;
        final ArrayDeque<PendingCommand> pendingCommands = new ArrayDeque<>();
        boolean runningCommands;
        volatile JsonObject settings = new JsonObject();
        final Map<String, State> published = new HashMap<>();
        Set<String> channelIds = Set.of();
        // Guarded by the handler's communicationLock.
        PrinterState state = new PrinterState();
        volatile Discovery discovery = new Discovery(List.of(), Map.of(), Set.of(), false);
        volatile boolean rediscover = true;
        @Nullable
        PrintEstimate estimate;
        @Nullable
        MoonrakerWebSocketClient socket;
        @Nullable
        ScheduledFuture<?> poll;
        @Nullable
        ScheduledFuture<?> reconnect;
        @Nullable
        ScheduledFuture<?> metadata;
        long metadataJob = Long.MIN_VALUE;
        long previewJob = Long.MIN_VALUE;
        @Nullable
        RawType preview;
        @Nullable
        ScheduledFuture<?> cameraSnapshot;
        long cameraGeneration;
        Instant nextCameraWake = Instant.MIN;
        boolean cameraEnabled;
        long metadataAttemptJob = Long.MIN_VALUE;
        Instant nextMetadataAttempt = Instant.MIN;
        long klippyEpoch;
        long socketGeneration;
        long pollDelay;
        long socketDelay;
        boolean polling;
        boolean refreshRequested;
        boolean socketConnected;

        Connection(Groups config, MoonrakerRestClient rest, MoonrakerApi api) {
            this.config = config;
            this.rest = rest;
            this.api = api;
            commands = new PrinterCommands(api);
            pollDelay = config.synchronization().reconnectInterval().toSeconds();
            socketDelay = pollDelay;
        }
    }
}
