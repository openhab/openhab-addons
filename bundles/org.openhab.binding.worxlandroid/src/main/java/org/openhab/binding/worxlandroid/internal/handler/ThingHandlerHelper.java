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
package org.openhab.binding.worxlandroid.internal.handler;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.Set;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

/**
 * {@link ThingHandlerHelper} provides utility function for thing handlers
 *
 * @author Gaël L'hopital - Initial contribution
 */
@NonNullByDefault
public interface ThingHandlerHelper {
    public boolean isLinked(ChannelUID channelUID);

    public Thing getThing();

    public void updateState(ChannelUID channelUID, State state);

    void updateStatus(ThingStatusDetail statusDetail, @Nullable String description);

    default @Nullable <T extends BridgeHandler> T findBridgeHandler(@Nullable Bridge bridge, Class<T> clazz) {
        if (bridge != null && bridge.getHandler() instanceof BridgeHandler bridgeHandler
                && bridgeHandler.getClass() == clazz) {
            return clazz.cast(bridgeHandler);
        }
        return null;
    }

    default @Nullable <T extends BridgeHandler> T getBridgeHandler(@Nullable Bridge bridge, Class<T> clazz) {
        if (bridge != null && bridge.getStatus() == ThingStatus.ONLINE) {
            @Nullable
            T handler = findBridgeHandler(bridge, clazz);
            if (handler != null) {
                return handler;
            }
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/incorrect-bridge");
        } else {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE, "");
        }
        return null;
    }

    public default boolean isOnline() {
        return getThing().getStatus() == ThingStatus.ONLINE;
    }

    public default ChannelGroupUID getGroupUID(String group) {
        return new ChannelGroupUID(getThing().getUID(), group);
    }

    public default ChannelUID getChannelUID(String group, String channelId) {
        return new ChannelUID(getThing().getUID(), group, channelId);
    }

    public default Set<ChannelUID> getChannelUIDs(String groupName, Set<String> channelIds) {
        Set<ChannelUID> result = new HashSet<>();
        ChannelGroupUID groupUID = getGroupUID(groupName);
        channelIds.forEach(id -> result.add(new ChannelUID(groupUID, id)));
        return result;
    }

    public default void updateIfActive(String group, String channelId, State state) {
        ChannelUID id = getChannelUID(group, channelId);
        if (isLinked(id)) {
            updateState(id, state);
        }
    }

    public default void updateChannelOnOff(String group, String channelId, boolean value) {
        updateIfActive(group, channelId, OnOffType.from(value));
    }

    public default void updateChannelDateTime(String group, String channelId, Instant timestamp) {
        updateIfActive(group, channelId, new DateTimeType(timestamp));
    }

    public default void updateChannelDateTime(String group, String channelId, @Nullable ZonedDateTime timestamp) {
        updateIfActive(group, channelId, timestamp == null ? UnDefType.NULL : new DateTimeType(timestamp));
    }

    public default void updateChannelString(String group, String channelId, @Nullable String value) {
        updateIfActive(group, channelId, value == null || value.isEmpty() ? UnDefType.NULL : new StringType(value));
    }

    public default void updateChannelEnum(String group, String channelId, Enum<?> value) {
        String name = value.name();
        updateChannelString(group, channelId, "UNKNOWN".equals(name) ? null : name);
    }

    public default void updateChannelDecimal(String group, String channelId, @Nullable Number value) {
        updateIfActive(group, channelId, value == null || value.equals(-1) ? UnDefType.NULL : new DecimalType(value));
    }

    public default void updateChannelQuantity(String group, String channelId, @Nullable QuantityType<?> quantity) {
        updateIfActive(group, channelId, quantity != null ? quantity : UnDefType.NULL);
    }

    public default void updateChannelQuantity(String group, String channelId, @Nullable Number d, Unit<?> unit) {
        if (d == null) {
            updateIfActive(group, channelId, UnDefType.NULL);
        } else {
            updateChannelQuantity(group, channelId, new QuantityType<>(d, unit));
        }
    }
}
