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
package org.openhab.binding.xsense.internal.handler;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.xsense.internal.api.XSenseDtoUtil;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;

/**
 * The {@link XSenseBridgeHandler} is the common base of the home and station handlers: startup and
 * bridge status handling, refresh, channel labels and updates, and forwarding of the inventory to
 * the child handlers.
 *
 * @author Markus Michels - Initial contribution
 */
@NonNullByDefault
public abstract class XSenseBridgeHandler extends BaseBridgeHandler {

    private final XSenseChannelState channelState = new XSenseChannelState();
    private final XSenseChannelLabeler labeler = new XSenseChannelLabeler();

    protected XSenseBridgeHandler(Bridge bridge) {
        super(bridge);
    }

    /**
     * Reads the thing configuration.
     *
     * @return the status text describing a configuration error, or null when the configuration is complete
     */
    protected abstract @Nullable String readConfiguration();

    /**
     * Requests an inventory refresh from the account handler.
     */
    public abstract void requestRefresh();

    @Override
    public void initialize() {
        String configurationError = readConfiguration();
        if (configurationError != null) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, configurationError);
            return;
        }
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getStatus() == ThingStatus.OFFLINE) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        requestRefresh();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            channelState.invalidate(channelUID.getId());
            requestRefresh();
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            // An incomplete inventory doesn't update this thing, so the outdated status is cleared here
            if (getThing().getStatusInfo().getStatusDetail() == ThingStatusDetail.BRIDGE_OFFLINE) {
                updateStatus(ThingStatus.UNKNOWN);
            }
            requestRefresh();
        } else {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    protected void applyChannelLabels(@Nullable String name) {
        List<Channel> channels = labeler.relabel(getThing(), name);
        if (channels != null) {
            updateThing(editThing().withChannels(channels).build());
        }
    }

    protected void updateChannel(String channelId, State state) {
        if (channelState.update(channelId, state)) {
            updateState(channelId, state);
        }
    }

    /**
     * Applies the inventory entries to the child handlers of the given type. A handler without an
     * entry receives null (removed), but only if every entry has an id: an incomplete response is no
     * proof that something has been removed.
     */
    static <H extends ThingHandler, E> void updateChildren(List<Thing> things, Class<H> handlerType, List<E> entries,
            Function<E, @Nullable String> entryId, Function<H, String> childId, BiConsumer<H, @Nullable E> update) {
        boolean complete = entries.stream().noneMatch(entry -> XSenseDtoUtil.isMissingId(entryId.apply(entry)));
        for (Thing thing : things) {
            ThingHandler handler = thing.getHandler();
            if (handlerType.isInstance(handler)) {
                H child = handlerType.cast(handler);
                String id = childId.apply(child);
                @Nullable
                E match = null;
                for (E entry : entries) {
                    if (id.equals(entryId.apply(entry))) {
                        match = entry;
                        break;
                    }
                }
                if (match != null || complete) {
                    update.accept(child, match);
                }
            }
        }
    }
}
