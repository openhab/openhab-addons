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
package org.openhab.binding.modbus.generic.internal;

import static org.openhab.binding.modbus.generic.internal.GenericBindingConstants.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.modbus.generic.internal.ValueCodec.Swap;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.core.validation.ConfigValidationException;
import org.openhab.core.items.ItemUtil;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.util.UnitUtils;

/**
 * Handler of a {@code modbus:generic} Thing: one Thing per device, one channel per value. The read requests are
 * planned from the linked channels with {@link BlockPlanner}; connection handling, retries and timing come from the
 * bridge of the core Modbus binding.
 * <p>
 * This class holds the lifecycle and the channel declarations. Reading is in {@link GenericPollingHandler}, writing
 * in {@link GenericWritingHandler}, and the state they share in {@link GenericHandlerBase}.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
public class GenericDeviceHandler extends GenericWritingHandler {

    public GenericDeviceHandler(Thing thing, GenericStateDescriptionProvider stateDescriptions) {
        super(thing, stateDescriptions);
    }

    @Override
    public void modbusInitialize() {
        DeviceConfig cfg = getConfigAs(DeviceConfig.class);
        config = cfg;
        Integer slave = cfg.slave;
        try {
            slaveId = slave != null ? slave : getSlaveId();
        } catch (IllegalStateException e) {
            logger.debug("{}: no unit id: {}", thing.getUID(), e.getMessage());
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        try {
            blockMode = RegisterConfig.parseOption(BlockPlanner.Mode.class, "blocks", cfg.blocks);
            Swap.parse(cfg.swap);
        } catch (IllegalArgumentException e) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, text("offline.invalid-option", e.getMessage()));
            return;
        }
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getStatus() != ThingStatus.ONLINE) {
            // there is no connection to register the polls with; bridgeStatusChanged initializes again
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        applyItemTypes();
        updateStatus(ThingStatus.UNKNOWN);
        synchronized (planLock) {
            writeQueue = new WriteQueue();
            active = true;
        }
        replan();
    }

    /**
     * Gives number channels the item type of their unit, e.g. {@code Number:Power}. For a plain {@code Number} core
     * strips the unit of a command, so that 2.5 kW would arrive here as 2.5. Channels that a file declares with an item
     * type instead of a channel type get the matching channel type, so that the UI knows their parameters.
     */
    private void applyItemTypes() {
        declarationErrors.clear();
        List<Channel> channels = new ArrayList<>();
        for (Channel channel : thing.getChannels()) {
            try {
                channels.add(withItemType(channel.getChannelTypeUID() == null ? withChannelType(channel) : channel));
            } catch (IllegalArgumentException e) {
                declarationErrors.put(channel.getUID().getId(), String.valueOf(e.getMessage()));
                channels.add(channel);
            }
        }
        if (!channels.equals(thing.getChannels())) {
            updateThing(editThing().withChannels(channels).build());
        }
    }

    /**
     * Core has not checked the parameters of a channel without channel type, and it rejects an update of the Thing if
     * one of its channels is invalid. So this is done here for each channel.
     *
     * @throws IllegalArgumentException if the item type or a parameter is invalid
     */
    private Channel withChannelType(Channel channel) {
        String itemType = channel.getAcceptedItemType();
        String mainType = itemType != null ? ItemUtil.getMainItemType(itemType) : null;
        if (itemType == null || mainType == null || !ITEM_TYPES.contains(mainType)) {
            throw new IllegalArgumentException("unsupported item type " + itemType);
        }
        Configuration parameters = new Configuration(channel.getConfiguration());
        for (String text : List.of("nanValue", "block")) {
            if (parameters.get(text) instanceof BigDecimal number) {
                parameters.put(text, number.toPlainString());
            }
        }
        Channel typed = ChannelBuilder.create(channel).withConfiguration(parameters)
                .withType(new ChannelTypeUID(BINDING_ID, mainType.toLowerCase(Locale.ROOT))).build();
        ThingHandlerCallback callback = getCallback();
        if (callback != null) {
            try {
                callback.validateConfigurationParameters(typed, parameters.getProperties());
            } catch (ConfigValidationException e) {
                throw new IllegalArgumentException(e.getValidationMessages().toString(), e);
            }
        }
        if (itemType.contains(":") && !itemType.equals(numberItemType(typed))) {
            throw new IllegalArgumentException("unit does not match item type " + itemType);
        }
        return typed;
    }

    private static Channel withItemType(Channel channel) {
        ChannelTypeUID type = channel.getChannelTypeUID();
        if (type == null || !CHANNEL_TYPE_NUMBER.equals(type.getId())) {
            return channel;
        }
        String itemType = numberItemType(channel);
        return itemType.equals(channel.getAcceptedItemType()) ? channel
                : ChannelBuilder.create(channel).withAcceptedItemType(itemType).build();
    }

    private static String numberItemType(Channel channel) {
        String unitText = channel.getConfiguration().as(RegisterConfig.class).unit;
        Unit<?> unit = unitText != null ? UnitUtils.parseUnit(unitText.trim()) : null;
        String dimension = unit != null ? UnitUtils.getDimensionName(unit) : null;
        return dimension != null ? CoreItemFactory.NUMBER + ":" + dimension : CoreItemFactory.NUMBER;
    }

    /** The polls belong to the bridge's connection, so they are registered again when the bridge returns. */
    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            dispose();
            initialize();
        } else {
            // the bridge closes its connection without initializing the Thing again: stop polling and writing until
            // it is back, so that nothing sets the Thing ONLINE in the meantime
            Plan p = plan;
            if (p != null) {
                deviceLost(p);
            }
            dispose();
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    @Override
    public void dispose() {
        synchronized (planLock) {
            active = false;
            plan = null;
            cancel(replanJob);
            replanJob = null;
            writeQueue.close();
        }
        stateDescriptions.removeThing(thing.getUID());
        lastState.clear();
        lastStateTime.clear();
        try {
            // unregisters all polls registered through this handler
            super.dispose();
        } catch (IllegalStateException e) {
            logger.debug("{}: bridge already gone while disposing: {}", thing.getUID(), e.getMessage());
        }
    }

    @Override
    public void channelLinked(ChannelUID channelUID) {
        scheduleReplan(REPLAN_DELAY_MS);
    }

    @Override
    public void channelUnlinked(ChannelUID channelUID) {
        if (!isLinked(channelUID)) {
            lastState.remove(channelUID.getId());
            lastStateTime.remove(channelUID.getId());
        }
        scheduleReplan(REPLAN_DELAY_MS);
    }
}
