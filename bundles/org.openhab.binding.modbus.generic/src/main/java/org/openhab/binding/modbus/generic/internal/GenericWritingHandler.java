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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.NoSuchElementException;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.Supplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.modbus.generic.internal.ChannelInfo.WriteMode;
import org.openhab.binding.modbus.generic.internal.ValueCodec.BitField;
import org.openhab.core.io.transport.modbus.AsyncModbusReadResult;
import org.openhab.core.io.transport.modbus.ModbusReadRequestBlueprint;
import org.openhab.core.io.transport.modbus.ModbusRegisterArray;
import org.openhab.core.io.transport.modbus.ModbusWriteCoilRequestBlueprint;
import org.openhab.core.io.transport.modbus.ModbusWriteRegisterRequestBlueprint;
import org.openhab.core.io.transport.modbus.ModbusWriteRequestBlueprint;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.UpDownType;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;

/**
 * Writing part of {@link GenericDeviceHandler}: turns commands into write requests, including read-modify-write of
 * register parts, and sends them one after the other through the {@link WriteQueue}.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
abstract class GenericWritingHandler extends GenericPollingHandler {

    GenericWritingHandler(Thing thing, GenericStateDescriptionProvider stateDescriptions) {
        super(thing, stateDescriptions);
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        synchronized (planLock) {
            Plan p = plan;
            ChannelInfo ci = p != null ? p.channels.get(channelUID.getId()) : null;
            if (ci != null) {
                handleCommand(ci, command);
            }
        }
    }

    void handleCommand(ChannelInfo ci, Command command) {
        ChannelUID channelUID = ci.uid();
        if (command instanceof RefreshType) {
            refresh(ci);
            return;
        }
        // the item may show the command now, so the next poll has to post the value even if it did not change
        lastStateTime.remove(ci.uid().getId());
        if (ci.writeMode() == WriteMode.NEVER) {
            logger.debug("{}: channel is read-only, ignoring {}", channelUID, command);
            return;
        }
        if (!(command instanceof DecimalType || command instanceof QuantityType || command instanceof OnOffType
                || command instanceof UpDownType)) {
            // e.g. STOP of a rollershutter or INCREASE of a dimmer
            logger.debug("{}: unsupported command {}", channelUID, command);
            repeatState(ci.uid());
            return;
        }
        WriteQueue queue = writeQueue;
        try {
            BigDecimal raw = ChannelValues.toRaw(ci, command);
            BitField part = "holding".equals(ci.inputType()) ? ci.ownBits() : null;
            if (part != null) {
                // one read for both the comparison and the read-modify-write
                queue.add(fieldWrite(ci, queue, part, raw));
                return;
            }
            WriteQueue.Step next;
            Function<AsyncModbusReadResult, Boolean> holds;
            if ("coil".equals(ci.inputType())) {
                boolean value = raw.signum() != 0;
                ModbusWriteRequestBlueprint write = new ModbusWriteCoilRequestBlueprint(slaveId, ci.start(), value,
                        config.writeMultiple, writeTries());
                next = () -> submitWrite(ci, queue, write);
                holds = r -> r.getBits().orElseThrow().getBit(0) == value;
            } else {
                byte[] value = ValueCodec.encodeRaw(raw, ci.type());
                ModbusWriteRequestBlueprint write = registerWrite(ci, value);
                next = () -> submitWrite(ci, queue, write);
                holds = r -> Arrays.equals(ChannelValues.valueBytes(ci, ci.start(), r), value);
            }
            queue.add(ci.writeMode() == WriteMode.ON_CHANGE
                    ? () -> readThenWrite(ci, queue, readRequest(ci), r -> holds.apply(r) ? null : next, next)
                    : next);
        } catch (IllegalArgumentException | ArithmeticException e) {
            logger.warn("{}: cannot write {}: {}", channelUID, command, e.getMessage());
            repeatState(ci.uid());
        }
    }

    /** Reads the registers just before updating the selected bits, even for write-only channels. */
    WriteQueue.Step fieldWrite(ChannelInfo ci, WriteQueue queue, BitField part, BigDecimal raw) {
        BigInteger content = ci.bits() != null ? ValueCodec.encodeBits(raw, part)
                : ValueCodec.rawUnsigned(ValueCodec.encodeRaw(raw, ci.type()));
        ModbusReadRequestBlueprint target = new ModbusReadRequestBlueprint(slaveId,
                ChannelInfo.functionCode(ci.inputType()), ci.start(), ci.type().registers, config.maxTries);
        return () -> readThenWrite(ci, queue, target, r -> {
            byte[] bytes = r.getRegisters().orElseThrow().getBytes();
            if (bytes.length != ci.type().registers * 2) {
                throw new IllegalArgumentException("incomplete register read");
            }
            byte[] current = ValueCodec.applySwap(bytes, ci.swap());
            byte[] updated = ValueCodec.replaceBits(current, part, content);
            if (ci.writeMode() == WriteMode.ON_CHANGE && Arrays.equals(current, updated)) {
                return null;
            }
            ModbusWriteRequestBlueprint write = registerWrite(ci, updated);
            return () -> submitWrite(ci, queue, write);
        }, null);
    }

    /**
     * Reads the registers of a channel while keeping this write at the front of the queue.
     *
     * @param decide returns the next step, or null if the device already holds the value
     * @param ifUnreadable continue after a failed comparison, but never after a failed read-modify-write read
     */
    @Nullable
    Future<?> readThenWrite(ChannelInfo ci, WriteQueue queue, ModbusReadRequestBlueprint request,
            Function<AsyncModbusReadResult, WriteQueue.@Nullable Step> decide, WriteQueue.@Nullable Step ifUnreadable) {
        if (planOf(ci) == null) {
            return null;
        }
        try {
            return submitOneTimePoll(request, r -> completeStep(queue, ci, () -> {
                WriteQueue.Step next;
                try {
                    next = decide.apply(r);
                } catch (IllegalArgumentException | NoSuchElementException | IndexOutOfBoundsException e) {
                    notWritten(ci, e);
                    return null;
                }
                if (next == null) {
                    logger.debug("{}: device already holds the value, write skipped", ci.uid());
                }
                return next;
            }), f -> completeStep(queue, ci, () -> {
                if (ifUnreadable == null) {
                    notWritten(ci, f.getCause());
                }
                return ifUnreadable;
            }));
        } catch (IllegalStateException e) {
            notWritten(ci, e);
            return null;
        }
    }

    @Nullable
    Future<?> submitWrite(ChannelInfo ci, WriteQueue queue, ModbusWriteRequestBlueprint write) {
        if (planOf(ci) == null) {
            return null;
        }
        try {
            return submitOneTimeWrite(write, r -> completeStep(queue, ci, () -> null),
                    f -> completeStep(queue, ci, () -> {
                        notWritten(ci, f.getCause());
                        return null;
                    }));
        } catch (IllegalStateException e) {
            // the bridge is gone
            notWritten(ci, e);
            return null;
        }
    }

    /**
     * The queue belongs to one initialization. A re-plan keeps that queue, but may replace individual channels.
     * Retire a replaced channel's pending step without publishing results or continuing a read-modify-write.
     * All queue transitions take the plan lock before the queue lock.
     */
    void completeStep(WriteQueue queue, ChannelInfo ci, Supplier<WriteQueue.@Nullable Step> result) {
        synchronized (planLock) {
            if (plan == null || !queue.equals(writeQueue)) {
                return;
            }
            WriteQueue.Step next = planOf(ci) != null ? result.get() : null;
            if (next == null) {
                queue.next();
            } else {
                queue.proceed(next);
            }
        }
    }

    /** Takes the command back from the item by posting the last known value. */
    void notWritten(ChannelInfo ci, Exception cause) {
        logger.debug("{}: not written: {}", ci.uid(), cause.getMessage());
        repeatState(ci.uid());
    }

    /** Uses function 6 for one register and 16 for several. */
    ModbusWriteRequestBlueprint registerWrite(ChannelInfo ci, byte[] value) {
        int[] words = ValueCodec.toRegisters(ValueCodec.applySwap(value, ci.swap()));
        return new ModbusWriteRegisterRequestBlueprint(slaveId, ci.start(), new ModbusRegisterArray(words),
                words.length > 1 || config.writeMultiple, writeTries());
    }
}
