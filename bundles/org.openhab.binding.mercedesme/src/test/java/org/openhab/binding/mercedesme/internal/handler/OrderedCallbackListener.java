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
package org.openhab.binding.mercedesme.internal.handler;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.types.State;

/**
 * {@link OrderedCallbackListener} records every state update in order and can run a hook inside the update, for
 * example to block a delivery or to send the next command from it. It can also hand out a bridge for
 * {@code initialize()}.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
class OrderedCallbackListener extends ThingCallbackListener {

    record Update(String channel, State state) {
        @Override
        public String toString() {
            return channel + "=" + state;
        }
    }

    private final List<Update> updates = new ArrayList<>();
    private volatile @Nullable BiConsumer<String, State> hook;
    private volatile @Nullable Bridge bridge;

    @Override
    public void stateUpdated(ChannelUID channelUID, State state) {
        super.stateUpdated(channelUID, state);
        synchronized (updates) {
            updates.add(new Update(channelUID.getId(), state));
        }
        BiConsumer<String, State> localHook = hook;
        if (localHook != null) {
            localHook.accept(channelUID.getId(), state);
        }
    }

    void setHook(@Nullable BiConsumer<String, State> hook) {
        this.hook = hook;
    }

    @Override
    public @Nullable Bridge getBridge(ThingUID bridgeUID) {
        return bridge;
    }

    void setBridge(Bridge bridge) {
        this.bridge = bridge;
    }

    /** Snapshot of all updates in the order they were received. */
    List<Update> updates() {
        synchronized (updates) {
            return new ArrayList<>(updates);
        }
    }

    /** Snapshot of the updates of the given channel ids, as {@code id=state} texts. */
    List<String> updates(String... channelIds) {
        List<String> wanted = List.of(channelIds);
        List<String> result = new ArrayList<>();
        for (Update update : updates()) {
            if (wanted.contains(update.channel())) {
                result.add(update.toString());
            }
        }
        return result;
    }

    void clearUpdates() {
        synchronized (updates) {
            updates.clear();
        }
    }
}
