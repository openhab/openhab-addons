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
package org.openhab.binding.snapcast.internal.handler;

import static org.openhab.binding.snapcast.internal.SnapcastBindingConstants.*;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.snapcast.internal.SnapcastIdConfiguration;
import org.openhab.binding.snapcast.internal.SnapcastJson;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.IncreaseDecreaseType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.PercentType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

/**
 * The {@link SnapcastClientHandler} controls one Snapcast client (name, mute, volume, latency) and shows details
 * such as connection state, group, IP address and version.
 *
 * @author Michael Loercher - Initial contribution
 */
@NonNullByDefault
public class SnapcastClientHandler extends BaseThingHandler {

    private static final int VOLUME_STEP = 5;

    private final Logger logger = LoggerFactory.getLogger(SnapcastClientHandler.class);

    private String id = "";
    private volatile int lastPercent = 100;
    private volatile boolean lastMuted = false;

    public SnapcastClientHandler(Thing thing) {
        super(thing);
    }

    public String getId() {
        return id;
    }

    @Override
    public void initialize() {
        id = getConfigAs(SnapcastIdConfiguration.class).id;
        if (id.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.no-id");
            return;
        }
        Bridge bridge = getBridge();
        if (bridge == null) {
            updateStatus(ThingStatusDetail.BRIDGE_UNINITIALIZED);
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        if (bridge.getHandler() instanceof SnapcastServerHandler serverHandler) {
            serverHandler.scheduleRefresh();
        }
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        Bridge bridge = getBridge();
        if (!(bridge != null && bridge.getHandler() instanceof SnapcastServerHandler serverHandler)) {
            return;
        }
        if (command instanceof RefreshType) {
            serverHandler.scheduleRefresh();
            return;
        }
        JsonObject params = new JsonObject();
        params.addProperty("id", id);
        switch (channelUID.getId()) {
            case CHANNEL_CLIENT_NAME:
                params.addProperty("name", command.toString());
                serverHandler.sendRequest("Client.SetName", params);
                break;
            case CHANNEL_CLIENT_LATENCY:
                if (command instanceof DecimalType decimal) {
                    params.addProperty("latency", decimal.intValue());
                    serverHandler.sendRequest("Client.SetLatency", params);
                }
                break;
            case CHANNEL_CLIENT_MUTE:
                if (command instanceof OnOffType onOff) {
                    sendVolume(serverHandler, params, lastPercent, onOff == OnOffType.ON);
                }
                break;
            case CHANNEL_CLIENT_VOLUME:
                if (command instanceof PercentType percent) {
                    sendVolume(serverHandler, params, percent.intValue(), lastMuted);
                } else if (command instanceof OnOffType onOff) {
                    // ON = audible, OFF = muted
                    sendVolume(serverHandler, params, lastPercent, onOff == OnOffType.OFF);
                } else if (command instanceof IncreaseDecreaseType step) {
                    int delta = step == IncreaseDecreaseType.INCREASE ? VOLUME_STEP : -VOLUME_STEP;
                    sendVolume(serverHandler, params, Math.max(0, Math.min(100, lastPercent + delta)), lastMuted);
                }
                break;
            default:
                logger.debug("Channel {} is read-only or unknown", channelUID);
        }
    }

    private void sendVolume(SnapcastServerHandler serverHandler, JsonObject params, int percent, boolean muted) {
        JsonObject volume = new JsonObject();
        volume.addProperty("percent", percent);
        volume.addProperty("muted", muted);
        params.add("volume", volume);
        serverHandler.sendRequest("Client.SetVolume", params);
    }

    /**
     * Called by the bridge handler with the current client status, or null if the client is unknown to the server.
     */
    void update(@Nullable JsonObject client, @Nullable JsonObject group) {
        if (client == null) {
            updateStatus(ThingStatusDetail.GONE, "@text/offline.client-not-found");
            return;
        }
        updateStatus(ThingStatus.ONLINE);

        JsonObject config = SnapcastJson.object(client, "config");
        JsonObject volume = SnapcastJson.object(config, "volume");
        JsonObject host = SnapcastJson.object(client, "host");
        JsonObject snapclient = SnapcastJson.object(client, "snapclient");
        JsonObject lastSeen = SnapcastJson.object(client, "lastSeen");

        lastPercent = SnapcastJson.integer(volume, "percent", lastPercent);
        lastMuted = SnapcastJson.bool(volume, "muted", lastMuted);

        String name = SnapcastJson.string(config, "name", "");
        if (name.isEmpty()) {
            name = SnapcastJson.string(host, "name", "");
        }
        updateState(CHANNEL_CLIENT_NAME, new StringType(name));
        updateState(CHANNEL_CLIENT_CONNECTED, OnOffType.from(SnapcastJson.bool(client, "connected", false)));
        updateState(CHANNEL_CLIENT_MUTE, OnOffType.from(lastMuted));
        updateState(CHANNEL_CLIENT_VOLUME, new PercentType(Math.max(0, Math.min(100, lastPercent))));
        updateState(CHANNEL_CLIENT_LATENCY, new DecimalType(SnapcastJson.integer(config, "latency", 0)));
        updateState(CHANNEL_CLIENT_GROUP, new StringType(SnapcastJson.string(group, "id", "")));
        updateState(CHANNEL_CLIENT_IP, new StringType(SnapcastJson.string(host, "ip", "")));
        updateState(CHANNEL_CLIENT_VERSION, new StringType(SnapcastJson.string(snapclient, "version", "")));
        if (lastSeen != null) {
            updateState(CHANNEL_CLIENT_LAST_SEEN,
                    new DateTimeType(Instant.ofEpochSecond(SnapcastJson.integer(lastSeen, "sec", 0))));
        }

        updateState(CHANNEL_CLIENT_HOST_NAME, new StringType(SnapcastJson.string(host, "name", "")));
        updateState(CHANNEL_CLIENT_MAC, new StringType(SnapcastJson.string(host, "mac", "")));
        updateState(CHANNEL_CLIENT_OS, new StringType(SnapcastJson.string(host, "os", "")));
        updateState(CHANNEL_CLIENT_ARCH, new StringType(SnapcastJson.string(host, "arch", "")));
        updateState(CHANNEL_CLIENT_INSTANCE, new DecimalType(SnapcastJson.integer(config, "instance", 1)));
        updateState(CHANNEL_CLIENT_SNAPCLIENT_NAME, new StringType(SnapcastJson.string(snapclient, "name", "")));
        updateState(CHANNEL_CLIENT_PROTOCOL_VERSION,
                new DecimalType(SnapcastJson.integer(snapclient, "protocolVersion", 0)));

        Map<String, String> properties = new HashMap<>();
        properties.put(PROPERTY_HOST_NAME, SnapcastJson.string(host, "name", ""));
        properties.put(PROPERTY_MAC, SnapcastJson.string(host, "mac", ""));
        properties.put(PROPERTY_OS, SnapcastJson.string(host, "os", ""));
        properties.put(PROPERTY_ARCH, SnapcastJson.string(host, "arch", ""));
        updateProperties(properties);
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        super.bridgeStatusChanged(bridgeStatusInfo);
        Bridge bridge = getBridge();
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE && bridge != null
                && bridge.getHandler() instanceof SnapcastServerHandler server) {
            server.scheduleRefresh();
        }
    }
}
