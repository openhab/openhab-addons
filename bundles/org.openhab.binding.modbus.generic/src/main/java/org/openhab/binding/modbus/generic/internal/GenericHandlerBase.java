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

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.modbus.handler.BaseModbusThingHandler;
import org.openhab.core.io.transport.modbus.AsyncModbusReadResult;
import org.openhab.core.io.transport.modbus.ModbusReadRequestBlueprint;
import org.openhab.core.library.CoreItemFactory;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * State and helpers that the polling, writing and lifecycle parts of {@link GenericDeviceHandler} share.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
abstract class GenericHandlerBase extends BaseModbusThingHandler {

    /** Collects several link changes, e.g. while a file is loaded, into one re-plan. */
    static final long REPLAN_DELAY_MS = 2000;
    /** Spreads the first requests of the blocks a little. */
    static final long POLL_OFFSET_MS = 50;

    static final Set<String> ITEM_TYPES = Set.of(CoreItemFactory.NUMBER, CoreItemFactory.SWITCH,
            CoreItemFactory.CONTACT, CoreItemFactory.DIMMER, CoreItemFactory.ROLLERSHUTTER, CoreItemFactory.STRING);

    final Logger logger = LoggerFactory.getLogger(getClass());

    final Object planLock = new Object();
    /** Current plan; null while the handler is not initialized. */
    volatile @Nullable Plan plan;
    boolean active;
    volatile DeviceConfig config = new DeviceConfig();
    volatile int slaveId;
    volatile BlockPlanner.Mode blockMode = BlockPlanner.Mode.AUTO;
    @Nullable
    ScheduledFuture<?> replanJob;
    volatile WriteQueue writeQueue = new WriteQueue();

    /** Why channels without channel type cannot be used, by channel id. */
    final Map<String, String> declarationErrors = new ConcurrentHashMap<>();
    final Map<String, State> lastState = new ConcurrentHashMap<>();
    final Map<String, Long> lastStateTime = new ConcurrentHashMap<>();

    final GenericStateDescriptionProvider stateDescriptions;

    GenericHandlerBase(Thing thing, GenericStateDescriptionProvider stateDescriptions) {
        super(thing);
        this.stateDescriptions = stateDescriptions;
    }

    static void cancel(@Nullable Future<?> future) {
        if (future != null) {
            future.cancel(false);
        }
    }

    State decodeOrUndef(ChannelInfo ci, int blockStart, AsyncModbusReadResult result) {
        try {
            return ChannelValues.decode(ci, blockStart, result);
        } catch (IllegalArgumentException | ArithmeticException | IndexOutOfBoundsException e) {
            logger.debug("{}: cannot decode value: {}", ci.uid(), e.getMessage());
            return UnDefType.UNDEF;
        }
    }

    /** Posts a state unless it equals the last one and was posted a short time ago. */
    void publish(ChannelUID uid, State state) {
        String id = uid.getId();
        long now = System.currentTimeMillis();
        Long time = lastStateTime.get(id);
        if (state.equals(lastState.get(id)) && time != null
                && now - time < ChannelInfo.millis(config.updateUnchangedInterval)) {
            return;
        }
        lastState.put(id, state);
        lastStateTime.put(id, now);
        updateState(uid, state);
    }

    /**
     * Refers to a translated text with one argument. Core removes brackets and quotes from the arguments and splits
     * them at every comma, without any escaping, so these characters are replaced here.
     */
    static String text(String key, @Nullable String argument) {
        String safe = String.valueOf(argument).replace('"', '\'').replace('[', '(').replace(']', ')')
                .replaceAll("\\s*,\\s*", "/");
        return "@text/" + key + " [\"" + safe + "\"]";
    }

    /** Re-planning reuses a channel only if its declaration is unchanged within the same initialization. */
    @Nullable
    Plan planOf(ChannelInfo ci) {
        Plan current = plan;
        return current != null && ci.equals(current.channels.get(ci.uid().getId())) ? current : null;
    }

    /** Posts the last known value again, and once more after the next poll in case it is outdated. */
    void repeatState(ChannelUID uid) {
        State state = lastState.get(uid.getId());
        if (state != null) {
            updateState(uid, state);
            lastStateTime.remove(uid.getId());
        }
    }

    int writeTries() {
        return Objects.requireNonNullElse(config.writeMaxTries, config.maxTries);
    }

    ModbusReadRequestBlueprint readRequest(ChannelInfo ci) {
        return new ModbusReadRequestBlueprint(slaveId, ChannelInfo.functionCode(ci.inputType()), ci.start(),
                ci.length(), config.maxTries);
    }
}
