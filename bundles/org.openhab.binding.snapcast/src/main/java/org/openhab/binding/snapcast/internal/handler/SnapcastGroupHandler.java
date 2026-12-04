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

import javax.measure.quantity.Time;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.snapcast.internal.SnapcastIdConfiguration;
import org.openhab.binding.snapcast.internal.SnapcastJson;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * The {@link SnapcastGroupHandler} controls one Snapcast group (name, stream, mute).
 *
 * @author Michael Loercher - Initial contribution
 */
@NonNullByDefault
public class SnapcastGroupHandler extends BaseThingHandler {

    private final Logger logger = LoggerFactory.getLogger(SnapcastGroupHandler.class);

    private String id = "";

    public SnapcastGroupHandler(Thing thing) {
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
            case CHANNEL_GROUP_NAME:
                params.addProperty("name", command.toString());
                serverHandler.sendRequest("Group.SetName", params);
                break;
            case CHANNEL_GROUP_STREAM:
                params.addProperty("stream_id", command.toString());
                serverHandler.sendRequest("Group.SetStream", params);
                break;
            case CHANNEL_GROUP_MUTE:
                if (command instanceof OnOffType onOff) {
                    params.addProperty("mute", onOff == OnOffType.ON);
                    serverHandler.sendRequest("Group.SetMute", params);
                }
                break;
            default:
                logger.debug("Unknown channel {}", channelUID);
        }
    }

    /**
     * Called by the bridge handler with the current group status, or null if the group is not known to the server.
     * The stream is the stream the group is playing (including its metadata), if known.
     */
    void update(@Nullable JsonObject group, @Nullable JsonObject stream) {
        if (group == null) {
            updateStatus(ThingStatusDetail.GONE, "@text/offline.group-not-found");
            return;
        }
        updateStatus(ThingStatus.ONLINE);
        updateState(CHANNEL_GROUP_NAME, new StringType(SnapcastJson.string(group, "name", "")));
        updateState(CHANNEL_GROUP_STREAM, new StringType(SnapcastJson.string(group, "stream_id", "")));
        updateState(CHANNEL_GROUP_MUTE, OnOffType.from(SnapcastJson.bool(group, "muted", false)));

        int clients = 0;
        int connected = 0;
        for (JsonElement client : SnapcastJson.array(group, "clients")) {
            clients++;
            if (client.isJsonObject() && SnapcastJson.bool(client.getAsJsonObject(), "connected", false)) {
                connected++;
            }
        }
        updateState(CHANNEL_GROUP_CLIENTS, new DecimalType(clients));
        updateState(CHANNEL_GROUP_CLIENTS_CONNECTED, new DecimalType(connected));

        JsonObject properties = SnapcastJson.object(stream, "properties");
        JsonObject metadata = SnapcastJson.object(properties, "metadata");
        updateState(CHANNEL_GROUP_STREAM_STATUS, text(SnapcastJson.string(stream, "status", "")));
        updateState(CHANNEL_GROUP_PLAYBACK_STATUS, text(SnapcastJson.string(properties, "playbackStatus", "")));
        updateState(CHANNEL_GROUP_TITLE, text(SnapcastJson.text(metadata, "title")));
        updateState(CHANNEL_GROUP_ARTIST, text(SnapcastJson.text(metadata, "artist")));
        updateState(CHANNEL_GROUP_ALBUM, text(SnapcastJson.text(metadata, "album")));
        updateState(CHANNEL_GROUP_ALBUM_ARTIST, text(SnapcastJson.text(metadata, "albumArtist")));
        updateState(CHANNEL_GROUP_GENRE, text(SnapcastJson.text(metadata, "genre")));
        updateState(CHANNEL_GROUP_ART_URL, text(SnapcastJson.string(metadata, "artUrl", "")));
        updateState(CHANNEL_GROUP_DURATION, seconds(SnapcastJson.decimal(metadata, "duration")));
        updateState(CHANNEL_GROUP_POSITION, seconds(SnapcastJson.decimal(properties, "position")));
    }

    private static State text(String value) {
        return value.isEmpty() ? UnDefType.UNDEF : new StringType(value);
    }

    private static State seconds(@Nullable Double value) {
        return value == null ? UnDefType.UNDEF : new QuantityType<Time>(value, Units.SECOND);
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
