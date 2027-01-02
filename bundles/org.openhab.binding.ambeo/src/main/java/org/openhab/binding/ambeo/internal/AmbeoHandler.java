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
package org.openhab.binding.ambeo.internal;

import static org.openhab.binding.ambeo.internal.AmbeoBindingConstants.*;
import static org.openhab.binding.ambeo.internal.api.AmbeoApiConstants.PLAYER_STATE_PLAYING;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.ambeo.internal.api.AmbeoApiClient;
import org.openhab.binding.ambeo.internal.api.AmbeoApiException;
import org.openhab.binding.ambeo.internal.api.AmbeoConnectionException;
import org.openhab.binding.ambeo.internal.api.AmbeoEvent;
import org.openhab.binding.ambeo.internal.api.AmbeoEventQueue;
import org.openhab.binding.ambeo.internal.api.AmbeoModel;
import org.openhab.binding.ambeo.internal.api.AmbeoSource;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.NextPreviousType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.PlayPauseType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.CommandOption;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.StateOption;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;

/**
 * The {@link AmbeoHandler} controls an AMBEO soundbar through its local HTTP API.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public class AmbeoHandler extends BaseThingHandler {

    private static final int MIN_REFRESH_INTERVAL_SECONDS = 5;

    private final Logger logger = LoggerFactory.getLogger(AmbeoHandler.class);

    private final HttpClient httpClient;
    private final AmbeoStateDescriptionProvider stateDescriptionProvider;
    private final AmbeoCommandDescriptionProvider commandDescriptionProvider;

    private volatile @Nullable AmbeoApiClient client;
    /** Set once the model and inputs of the soundbar were read; reset to reconnect after a failure. */
    private volatile @Nullable Connection connection;
    private @Nullable ScheduledFuture<?> pollingJob;
    /**
     * Makes checking that an update is still valid and publishing it one step, so that neither {@link #dispose()} nor a
     * newer event can come in between. Also guards {@link #eventQueue}. Must not be held during requests.
     */
    private final Object lifecycleLock = new Object();
    private @Nullable AmbeoEventQueue eventQueue;
    /** Number of events received by channel ID, which shows whether an event overtook a state being read. */
    private final Map<String, Integer> eventCounts = new ConcurrentHashMap<>();

    private record Connection(AmbeoApiClient client, AmbeoModel model, List<AmbeoSource> sources) {
    }

    public AmbeoHandler(Thing thing, HttpClient httpClient, AmbeoStateDescriptionProvider stateDescriptionProvider,
            AmbeoCommandDescriptionProvider commandDescriptionProvider) {
        super(thing);
        this.httpClient = httpClient;
        this.stateDescriptionProvider = stateDescriptionProvider;
        this.commandDescriptionProvider = commandDescriptionProvider;
    }

    @Override
    public void initialize() {
        AmbeoConfiguration config = getConfigAs(AmbeoConfiguration.class);
        String hostname = config.hostname.trim();
        if (hostname.isEmpty()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.missing-hostname");
            return;
        }

        try {
            client = new AmbeoApiClient(httpClient, hostname, config.port);
        } catch (IllegalArgumentException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.invalid-hostname");
            return;
        }
        connection = null;
        updateStatus(ThingStatus.UNKNOWN);
        pollingJob = scheduler.scheduleWithFixedDelay(this::poll, 0,
                Math.max(MIN_REFRESH_INTERVAL_SECONDS, config.refreshInterval), TimeUnit.SECONDS);
    }

    @Override
    public void dispose() {
        ScheduledFuture<?> job = pollingJob;
        if (job != null) {
            job.cancel(true);
            pollingJob = null;
        }
        AmbeoEventQueue queue;
        synchronized (lifecycleLock) {
            client = null;
            connection = null;
            queue = eventQueue;
            eventQueue = null;
            ChannelUID sourceChannelUID = new ChannelUID(getThing().getUID(), CHANNEL_SOURCE);
            stateDescriptionProvider.removeStateOptions(sourceChannelUID);
            commandDescriptionProvider.removeCommandOptions(sourceChannelUID);
        }
        if (queue != null) {
            queue.stop();
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        Connection current = connection;
        if (current == null) {
            logger.debug("Ignoring command {} for {}, soundbar is not connected", command, channelUID);
            return;
        }
        String channelId = channelUID.getId();
        try {
            if (command instanceof RefreshType) {
                Integer eventCount = eventCounts.get(channelId);
                State state = readState(current, channelId);
                synchronized (lifecycleLock) {
                    if (current.equals(connection)) {
                        updateReadState(channelId, state, eventCount);
                    }
                }
                return;
            }
            AmbeoApiClient api = current.client();
            AmbeoModel model = current.model();
            switch (channelId) {
                case CHANNEL_POWER -> {
                    if (command instanceof OnOffType && model.supportsStandby()) {
                        if (command == OnOffType.ON) {
                            api.wake(model);
                        } else {
                            api.standby(model);
                        }
                    }
                }
                case CHANNEL_VOLUME -> {
                    if (command instanceof PercentType percent) {
                        api.setVolume(percent.intValue());
                    } else if (command instanceof IncreaseDecreaseType direction) {
                        int step = direction == IncreaseDecreaseType.INCREASE ? model.getVolumeStep()
                                : -model.getVolumeStep();
                        api.setVolume(clampVolume(api.getVolume() + step));
                    }
                }
                case CHANNEL_MUTE -> {
                    if (command instanceof OnOffType) {
                        api.setMuted(command == OnOffType.ON);
                    }
                }
                case CHANNEL_SOURCE -> {
                    if (command instanceof StringType) {
                        api.selectSource(model, findSource(current, command.toFullString()));
                    }
                }
                case CHANNEL_CONTROL -> {
                    if (command == PlayPauseType.PLAY) {
                        api.play(model);
                    } else if (command == PlayPauseType.PAUSE) {
                        api.pause(model);
                    } else if (command == NextPreviousType.NEXT) {
                        api.next();
                    } else if (command == NextPreviousType.PREVIOUS) {
                        api.previous();
                    }
                }
                default -> logger.debug("Ignoring command {} for unknown channel {}", command, channelUID);
            }
        } catch (IllegalArgumentException e) {
            logger.debug("Cannot handle command {} for {}: {}", command, channelUID, e.getMessage());
        } catch (AmbeoApiException e) {
            handleCommunicationError(current, e);
        }
    }

    private void poll() {
        AmbeoApiClient api = client;
        if (api == null) {
            return;
        }
        try {
            Connection current = connection;
            // A poll that was still running during dispose() may have stored a connection of the previous client.
            if (current == null || !api.equals(current.client())) {
                current = connect(api);
                if (current == null) {
                    return;
                }
            }
            Map<String, Integer> eventCountsBefore = Map.copyOf(eventCounts);
            Map<String, State> states = new HashMap<>();
            for (Channel channel : getThing().getChannels()) {
                String channelId = channel.getUID().getId();
                states.put(channelId, readState(current, channelId));
            }
            synchronized (lifecycleLock) {
                if (!api.equals(client)) {
                    return;
                }
                connection = current;
                updateStatus(ThingStatus.ONLINE);
                states.forEach(
                        (channelId, state) -> updateReadState(channelId, state, eventCountsBefore.get(channelId)));
            }
            startEventQueue(api, current.model());
        } catch (AmbeoApiException e) {
            synchronized (lifecycleLock) {
                if (api.equals(client)) {
                    connection = null;
                    setCommunicationError(e);
                }
            }
        } catch (RuntimeException e) {
            // An exception leaving this method would end the polling.
            logger.warn("Unexpected error while polling the soundbar", e);
            synchronized (lifecycleLock) {
                if (api.equals(client)) {
                    connection = null;
                    updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "@text/offline.unexpected-error");
                }
            }
        }
    }

    /**
     * Updates a channel with a state read from the soundbar, unless an event delivered a newer state meanwhile. The
     * caller must hold {@link #lifecycleLock}.
     *
     * @param eventCountBefore the number of events of the channel before its state was read
     */
    private void updateReadState(String channelId, State state, @Nullable Integer eventCountBefore) {
        if (Objects.equals(eventCountBefore, eventCounts.get(channelId))) {
            updateState(channelId, state);
        }
    }

    /**
     * Reads the model, properties and inputs of the soundbar.
     *
     * @return the connection, or <code>null</code> if the model is not supported or the handler was disposed meanwhile
     */
    private @Nullable Connection connect(AmbeoApiClient api) throws AmbeoApiException {
        String productName = api.getProductName();
        Optional<AmbeoModel> supportedModel = AmbeoModel.fromProductName(productName);
        if (supportedModel.isEmpty()) {
            JsonArray arguments = new JsonArray();
            arguments.add(productName);
            synchronized (lifecycleLock) {
                if (api.equals(client)) {
                    updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.unsupported-model " + arguments);
                }
            }
            return null;
        }
        AmbeoModel model = supportedModel.get();
        List<AmbeoSource> sources = api.getSources(model);

        Map<String, String> properties = editProperties();
        properties.put(Thing.PROPERTY_VENDOR, VENDOR);
        properties.put(Thing.PROPERTY_MODEL_ID, model.getProductName());
        properties.put(Thing.PROPERTY_SERIAL_NUMBER, api.getSerialNumber());
        properties.put(Thing.PROPERTY_FIRMWARE_VERSION, api.getFirmwareVersion());
        properties.put(PROPERTY_DEVICE_NAME, api.getDeviceName());

        List<StateOption> stateOptions = sources.stream().map(source -> new StateOption(source.id(), source.label()))
                .toList();
        List<CommandOption> commandOptions = sources.stream().filter(AmbeoSource::selectable)
                .map(source -> new CommandOption(source.id(), source.label())).toList();
        synchronized (lifecycleLock) {
            if (!api.equals(client)) {
                return null;
            }
            updateProperties(properties);
            ChannelUID sourceChannelUID = new ChannelUID(getThing().getUID(), CHANNEL_SOURCE);
            stateDescriptionProvider.setStateOptions(sourceChannelUID, stateOptions);
            commandDescriptionProvider.setCommandOptions(sourceChannelUID, commandOptions);
            if (!model.supportsStandby() && getThing().getChannel(CHANNEL_POWER) != null) {
                updateThing(editThing().withoutChannel(new ChannelUID(getThing().getUID(), CHANNEL_POWER)).build());
            }
        }
        return new Connection(api, model, sources);
    }

    private State readState(Connection current, String channelId) throws AmbeoApiException {
        AmbeoApiClient api = current.client();
        return switch (channelId) {
            case CHANNEL_POWER -> OnOffType.from(!api.isInStandby());
            case CHANNEL_VOLUME -> new PercentType(clampVolume(api.getVolume()));
            case CHANNEL_MUTE -> OnOffType.from(api.isMuted());
            case CHANNEL_SOURCE -> new StringType(api.getCurrentSource(current.model()));
            case CHANNEL_CONTROL -> toPlayPauseState(api.getPlayerState());
            default -> UnDefType.UNDEF;
        };
    }

    /**
     * Limits a volume to the range of a percentage.
     */
    private static int clampVolume(int volume) {
        return Math.clamp(volume, 0, 100);
    }

    private static State toPlayPauseState(@Nullable String playerState) {
        if (playerState == null) {
            return UnDefType.UNDEF;
        }
        return PLAYER_STATE_PLAYING.equals(playerState) ? PlayPauseType.PLAY : PlayPauseType.PAUSE;
    }

    /**
     * Starts receiving pushed state changes, unless a queue for the model is already running. The queue recovers
     * from communication failures by itself, so it keeps running while polling reconnects.
     */
    private void startEventQueue(AmbeoApiClient api, AmbeoModel model) {
        AmbeoEventQueue replaced;
        AmbeoEventQueue started;
        synchronized (lifecycleLock) {
            AmbeoEventQueue running = eventQueue;
            if (!api.equals(client) || (running != null && running.getModel().equals(model))) {
                return;
            }
            replaced = running;
            started = new AmbeoEventQueue(api, model, scheduler, event -> handleEvent(api, event));
            eventQueue = started;
        }
        if (replaced != null) {
            replaced.stop();
        }
        started.start();
    }

    private void handleEvent(AmbeoApiClient source, AmbeoEvent event) {
        synchronized (lifecycleLock) {
            // An event may still be delivered while the handler is disposed or initialized with another configuration.
            if (!source.equals(client)) {
                return;
            }
            switch (event) {
                case AmbeoEvent.Volume volume ->
                    updateEventState(CHANNEL_VOLUME, new PercentType(clampVolume(volume.volume())));
                case AmbeoEvent.Mute mute -> updateEventState(CHANNEL_MUTE, OnOffType.from(mute.muted()));
                case AmbeoEvent.PlayerState player ->
                    updateEventState(CHANNEL_CONTROL, toPlayPauseState(player.state()));
                case AmbeoEvent.Standby standby -> {
                    if (getThing().getChannel(CHANNEL_POWER) != null) {
                        updateEventState(CHANNEL_POWER, OnOffType.from(!standby.standby()));
                    }
                }
                case AmbeoEvent.Source input -> updateEventState(CHANNEL_SOURCE, new StringType(input.sourceId()));
            }
        }
    }

    /**
     * Updates a channel with a pushed state and counts the event. The caller must hold {@link #lifecycleLock}.
     */
    private void updateEventState(String channelId, State state) {
        eventCounts.merge(channelId, 1, Integer::sum);
        updateState(channelId, state);
    }

    /**
     * Returns the known source with the given ID, or an ad hoc selectable source for an input that was not listed by
     * the device, so that inputs connected after the thing went online can still be selected.
     */
    private static AmbeoSource findSource(Connection current, String id) {
        for (AmbeoSource source : current.sources()) {
            if (source.id().equals(id)) {
                return source;
            }
        }
        return new AmbeoSource(id, id, null, true);
    }

    private void handleCommunicationError(Connection failed, AmbeoApiException e) {
        synchronized (lifecycleLock) {
            if (failed.equals(connection)) {
                connection = null;
                setCommunicationError(e);
            }
        }
    }

    private void setCommunicationError(AmbeoApiException e) {
        logger.debug("Communication with the soundbar failed: {}", e.getMessage());
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                e instanceof AmbeoConnectionException ? "@text/offline.communication-error"
                        : "@text/offline.invalid-response");
    }
}
