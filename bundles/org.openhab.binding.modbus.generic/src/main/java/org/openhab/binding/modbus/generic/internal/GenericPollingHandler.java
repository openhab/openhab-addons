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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.modbus.generic.internal.BlockPlanner.Block;
import org.openhab.binding.modbus.generic.internal.BlockPlanner.Spec;
import org.openhab.binding.modbus.generic.internal.ChannelInfo.WriteMode;
import org.openhab.core.io.transport.modbus.AsyncModbusFailure;
import org.openhab.core.io.transport.modbus.AsyncModbusReadResult;
import org.openhab.core.io.transport.modbus.ModbusReadRequestBlueprint;
import org.openhab.core.io.transport.modbus.PollTask;
import org.openhab.core.io.transport.modbus.exception.ModbusSlaveErrorResponseException;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.types.UnDefType;

/**
 * Reading part of {@link GenericDeviceHandler}: plans the read requests from the linked channels with
 * {@link BlockPlanner}, registers one poll per block, decodes the results and derives the Thing status.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
abstract class GenericPollingHandler extends GenericHandlerBase {

    GenericPollingHandler(Thing thing, GenericStateDescriptionProvider stateDescriptions) {
        super(thing, stateDescriptions);
    }

    void scheduleReplan(long delayMs) {
        synchronized (planLock) {
            if (!active) {
                return;
            }
            cancel(replanJob);
            replanJob = scheduler.schedule(this::replan, delayMs, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Resolves all channels, plans the blocks for the linked ones and registers one poll per block. Polls of blocks
     * that did not change go on, because saving an items file reports every link as new. Invalid channels are skipped
     * and reported in the Thing status.
     */
    void replan() {
        DeviceConfig cfg = config;
        Plan newPlan;
        List<Block> blocks;
        synchronized (planLock) {
            if (!active) {
                return;
            }
            Plan old = plan;
            Map<String, ChannelInfo> channels = new HashMap<>();
            List<String> errors = new ArrayList<>();
            for (Channel ch : thing.getChannels()) {
                String id = ch.getUID().getId();
                String declarationError = declarationErrors.get(id);
                if (declarationError != null) {
                    errors.add(id + ": " + declarationError);
                    continue;
                }
                try {
                    channels.put(id, ChannelInfo.resolve(ch, cfg, old == null ? null : old.channels.get(id)));
                } catch (IllegalArgumentException e) {
                    errors.add(id + ": " + e.getMessage());
                }
            }
            Set<String> wanted = channels.values().stream().map(ChannelInfo::uid).filter(this::isLinked)
                    .map(ChannelUID::getId).collect(Collectors.toSet());
            List<Spec> specs = channels.values().stream()
                    .filter(ci -> ci.intervalMs() > 0 && wanted.contains(ci.uid().getId()))
                    .map(ci -> new Spec(ci.uid().getId(), ci.inputType(), ci.start(), ci.length(), ci.intervalMs(),
                            ci.cfg().block))
                    .toList();
            blocks = BlockPlanner.plan(specs, blockMode, cfg.maxBlockRegisters, cfg.maxGap);
            newPlan = new Plan(Map.copyOf(channels), !wanted.isEmpty(), List.copyOf(errors));
            if (old != null) {
                old.channels.forEach((id, previous) -> {
                    if (!previous.equals(channels.get(id))) {
                        lastState.remove(id);
                        lastStateTime.remove(id);
                    }
                });
            }
            Map<List<Spec>, BlockState> obsolete = old != null ? new HashMap<>(old.blocks) : new HashMap<>();
            List<BlockState> added = new ArrayList<>();
            for (Block b : blocks) {
                BlockState bs = obsolete.remove(b.specs());
                if (bs == null) {
                    bs = new BlockState(b);
                    added.add(bs);
                } else if (!b.name().equals(bs.block.name())) {
                    bs.block = b;
                }
                newPlan.blocks.put(b.specs(), bs);
            }
            // results of the obsolete polls are ignored from here on, and those of the new ones find their block
            plan = newPlan;
            for (BlockState bs : obsolete.values()) {
                PollTask task = bs.task;
                if (task != null) {
                    unregisterRegularPoll(task);
                }
            }
            // without a delay, core can run a poll before it is registered and then drops it
            long offset = POLL_OFFSET_MS;
            for (BlockState bs : added) {
                Block b = bs.block;
                bs.task = registerRegularPoll(blockRequest(b), b.intervalMs(), offset, r -> onRead(bs, r),
                        f -> onFailure(bs, f));
                offset += POLL_OFFSET_MS;
            }
        }
        if (!newPlan.configErrors.isEmpty()) {
            logger.debug("{}: ignoring invalid channels: {}", thing.getUID(), newPlan.configErrors);
        }
        logger.debug("{}: {} blocks: {}", thing.getUID(), blocks.size(), blocks);
        stateDescriptions.removeThing(thing.getUID());
        newPlan.channels.values()
                .forEach(ci -> stateDescriptions.set(ci.uid(), ChannelValues.stateDescription(ci.cfg())));
        // a new or edited item has no value yet, although the channel may be polled for a long time
        newPlan.channels.values().forEach(ci -> repeatState(ci.uid()));
        // channels that are not polled get their first value
        for (ChannelInfo ci : newPlan.channels.values()) {
            if (ci.intervalMs() == 0 && isLinked(ci.uid()) && !lastState.containsKey(ci.uid().getId())) {
                refresh(ci);
            }
        }
        updateProperty(PROPERTY_BLOCKS, blocks.stream().map(Block::toString).collect(Collectors.joining("; ")));
        updateProperty(PROPERTY_REQUESTS_PER_MINUTE,
                String.format(Locale.ROOT, "%.1f", blocks.stream().mapToDouble(b -> 60_000.0 / b.intervalMs()).sum()));
        updateOverallStatus(newPlan);
    }

    ModbusReadRequestBlueprint blockRequest(Block b) {
        return new ModbusReadRequestBlueprint(slaveId, ChannelInfo.functionCode(b.inputType()), b.start(), b.length(),
                config.maxTries);
    }

    /** Whether the plan was not replaced since a callback captured it. */
    boolean isCurrent(Plan p) {
        return p.equals(plan);
    }

    /** Returns the plan if it still contains the poll of a callback. */
    @Nullable
    Plan planOf(BlockState bs) {
        Plan p = plan;
        return p != null && bs.equals(p.blocks.get(bs.block.specs())) ? p : null;
    }

    void onRead(BlockState bs, AsyncModbusReadResult result) {
        synchronized (planLock) {
            Plan p = planOf(bs);
            if (p == null) {
                return;
            }
            Block b = bs.block;
            bs.success();
            for (Spec s : b.specs()) {
                ChannelInfo ci = p.channels.get(s.id());
                if (ci != null) {
                    publish(ci.uid(), decodeOrUndef(ci, b.start(), result));
                }
            }
            updateOverallStatus(p);
        }
    }

    /**
     * A block fails after {@link BlockState#FAILURES_BEFORE_FAILING} failures in a row, or at once if the device
     * answers "illegal data address". The channels of a failing block become UNDEF.
     */
    void onFailure(BlockState bs, AsyncModbusFailure<ModbusReadRequestBlueprint> failure) {
        synchronized (planLock) {
            Plan p = planOf(bs);
            if (p == null) {
                return;
            }
            Block b = bs.block;
            Exception cause = failure.getCause();
            bs.failure(cause instanceof ModbusSlaveErrorResponseException e
                    && e.getExceptionCode() == ModbusSlaveErrorResponseException.ILLEGAL_DATA_ACCESS);
            logger.debug("{}: reading {} failed: {}", thing.getUID(), b, cause.getMessage());
            if (bs.isFailing()) {
                undefine(p, bs);
            }
            updateOverallStatus(p);
        }
    }

    void undefine(Plan p, BlockState bs) {
        for (Spec s : bs.block.specs()) {
            ChannelInfo ci = p.channels.get(s.id());
            if (ci != null) {
                publish(ci.uid(), UnDefType.UNDEF);
            }
        }
    }

    /**
     * ONLINE if all blocks answer, OFFLINE if none does, ONLINE with a description if some fail. The status is kept
     * until the first block of the plan has answered or failed.
     */
    void updateOverallStatus(Plan p) {
        if (!isCurrent(p)) {
            return;
        }
        String configText = p.configErrors.isEmpty() ? null
                : text("status.invalid-channels", String.join("; ", p.configErrors));
        long failing = p.blocks.values().stream().filter(BlockState::isFailing).count();
        ThingStatusInfo current = thing.getStatusInfo();
        ThingStatus status = ThingStatus.ONLINE;
        ThingStatusDetail detail = ThingStatusDetail.NONE;
        String description;
        if (p.channels.isEmpty() && configText != null) {
            status = ThingStatus.OFFLINE;
            detail = ThingStatusDetail.CONFIGURATION_ERROR;
            description = configText;
        } else if (p.blocks.isEmpty()) {
            description = configText != null || p.linked ? configText : "@text/status.no-linked-channels";
        } else if (failing == 0) {
            if (p.blocks.values().stream().noneMatch(BlockState::hasAnswered)) {
                if (current.getStatus() == ThingStatus.OFFLINE) {
                    return;
                }
                status = current.getStatus();
            }
            description = configText;
        } else if (failing == p.blocks.size()) {
            status = ThingStatus.OFFLINE;
            detail = ThingStatusDetail.COMMUNICATION_ERROR;
            description = "@text/offline.no-answer";
        } else {
            description = "@text/status.blocks-failing [\"" + failing + "\", \"" + p.blocks.size() + "\"]";
        }
        if (current.getStatus() != status || current.getStatusDetail() != detail
                || !Objects.equals(current.getDescription(), description)) {
            if (detail == ThingStatusDetail.NONE) {
                updateStatus(status, description);
            } else {
                updateStatus(detail, description);
            }
        }
        boolean wasLost = current.getStatus() == ThingStatus.OFFLINE
                && current.getStatusDetail() == ThingStatusDetail.COMMUNICATION_ERROR;
        if (detail == ThingStatusDetail.COMMUNICATION_ERROR && !wasLost) {
            deviceLost(p);
        } else if (status == ThingStatus.ONLINE && wasLost) {
            deviceBack(p);
        }
    }

    /** The device stopped answering: all polled channels become UNDEF, also those of blocks that are read rarely. */
    void deviceLost(Plan p) {
        for (BlockState bs : p.blocks.values()) {
            bs.markStale();
            undefine(p, bs);
        }
    }

    /** The device answers again: reads the blocks at once that were not read since, instead of at their interval. */
    void deviceBack(Plan p) {
        for (BlockState bs : p.blocks.values()) {
            if (bs.isStale()) {
                submitOneTimePoll(blockRequest(bs.block), r -> onRead(bs, r), f -> onFailure(bs, f));
            }
        }
    }

    /** Reads one channel immediately and posts the result even if it did not change. */
    void refresh(ChannelInfo ci) {
        synchronized (planLock) {
            if (ci.writeMode() == WriteMode.ONLY || planOf(ci) == null) {
                return;
            }
            submitOneTimePoll(readRequest(ci), r -> withCurrentChannel(ci, p -> {
                lastStateTime.remove(ci.uid().getId());
                publish(ci.uid(), decodeOrUndef(ci, ci.start(), r));
            }), f -> withCurrentChannel(ci, p -> {
                logger.debug("{}: refresh failed: {}", ci.uid(), f.getCause().getMessage());
                // the polls decide this for all other channels
                if (ci.intervalMs() == 0) {
                    publish(ci.uid(), UnDefType.UNDEF);
                }
            }));
        }
    }

    void withCurrentChannel(ChannelInfo ci, Consumer<Plan> action) {
        synchronized (planLock) {
            Plan current = planOf(ci);
            if (current != null) {
                action.accept(current);
            }
        }
    }
}
