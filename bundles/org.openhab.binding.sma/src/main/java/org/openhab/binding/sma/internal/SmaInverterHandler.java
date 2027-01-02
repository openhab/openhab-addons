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
package org.openhab.binding.sma.internal;

import static org.openhab.binding.sma.internal.SmaBindingConstants.*;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.modbus.handler.BaseModbusThingHandler;
import org.openhab.binding.sma.internal.SmaChannel.Format;
import org.openhab.binding.sma.internal.SmaChannel.PollClass;
import org.openhab.binding.sma.internal.SmaChannel.Register;
import org.openhab.binding.sma.internal.SmaChannelDetector.Decision;
import org.openhab.binding.sma.internal.SmaChannelDetector.ProbeResult;
import org.openhab.binding.sma.internal.SmaReadPlan.Block;
import org.openhab.binding.sma.internal.SmaReadPlan.Entry;
import org.openhab.binding.sma.internal.SmaThingTypes.ThingTypeInfo;
import org.openhab.core.io.transport.modbus.AsyncModbusFailure;
import org.openhab.core.io.transport.modbus.AsyncModbusReadResult;
import org.openhab.core.io.transport.modbus.ModbusConstants.ValueType;
import org.openhab.core.io.transport.modbus.ModbusReadFunctionCode;
import org.openhab.core.io.transport.modbus.ModbusReadRequestBlueprint;
import org.openhab.core.io.transport.modbus.ModbusRegisterArray;
import org.openhab.core.io.transport.modbus.exception.ModbusSlaveErrorResponseException;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelGroupUID;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelGroupTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link SmaInverterHandler} reads an SMA inverter of the Speedwire platform via Modbus TCP (read only).
 * <p>
 * Initialization: read the nameplate, probe every candidate register on its own (one request after the other),
 * decide the channels ({@link SmaChannelDetector}), create them and poll the read blocks ({@link SmaReadPlan}) in
 * their interval. Channels that are only valid while feeding in stay pending when the inverter is not in
 * operation; they are probed again and decided at the first poll in operation.
 * <p>
 * Connection loss: the blocks of a cycle are read one after the other, so the first failed request ends the cycle.
 * While the inverter does not answer, only one request is sent per attempt, with a growing delay (up to
 * {@value #MAX_RETRY_SECONDS} s); the Modbus transport logs several warnings for every failed request. The first
 * answer reads all blocks again.
 * <p>
 * Threading: Modbus callbacks, the poll loop, the retry jobs and REFRESH commands run on different threads. They change
 * the handler state only while holding the handler's monitor and only if the generation they were started with is
 * still current. The generation is incremented by every initialization and {@link #dispose()}, always under the same
 * monitor; answers of polls also carry the number of their read plan. After {@link #dispose()}, no callback that
 * started before can publish states, change
 * the Thing status or schedule work.
 * <p>
 * Framework code called while holding the monitor cannot deadlock: {@code updateState}, {@code updateStatus},
 * {@code updateThing} and {@code updateProperties} do not acquire the ThingManager's per-Thing lock, which is held
 * while it calls {@code dispose()}. {@code submitOneTimePoll} only queues the request; its callbacks run on a thread
 * of the Modbus transport and wait for the monitor.
 *
 * @author Christian Schreiner - Initial contribution
 */
@NonNullByDefault
public class SmaInverterHandler extends BaseModbusThingHandler {

    private static final long NAMEPLATE_INTERVAL_MILLIS = TimeUnit.HOURS.toMillis(1);
    /** Lower bound of both poll intervals, as in config.xml. */
    private static final int MIN_REFRESH_SECONDS = 10;
    private static final int MAX_MPP_TRACKERS = 6;
    /** Upper bound of the delay between two attempts while the inverter does not answer. */
    private static final long MAX_RETRY_SECONDS = 300;

    private final Logger logger = LoggerFactory.getLogger(SmaInverterHandler.class);

    private SmaConfiguration config = new SmaConfiguration();
    private List<SmaChannel> declared = List.of();
    private Map<SmaChannel, Register> selected = Map.of();
    private Set<SmaChannel> pending = Set.of();
    private List<Block> blocks = List.of();
    /** Jobs of the poll loop: fast blocks, slow blocks, nameplate. */
    private final List<ScheduledFuture<?>> pollJobs = new ArrayList<>();
    /** Blocks waiting to be read, in order; one request is in flight at a time. */
    private final Set<Block> due = new LinkedHashSet<>();
    /** Id of the request in flight, 0 if none. */
    private long inFlight;
    /** Future of the request in flight, to notice a request that ended without calling back. */
    private @Nullable Future<?> inFlightRequest;
    private long requestIds;
    /** Whether the inverter stopped answering; the poll loop then waits for the reconnect job. */
    private boolean connectionLost;
    /** Delay of the last reconnect or detection retry in seconds, 0 while communication works. */
    private long retrySeconds;
    private @Nullable ScheduledFuture<?> reconnectJob;
    private final Set<Block> failedBlocks = new LinkedHashSet<>();
    /** Time of the last successful read per block, to skip REFRESH commands for current values. */
    private final Map<Block, Long> lastRead = new HashMap<>();
    private @Nullable ScheduledFuture<?> retryJob;
    private @Nullable ScheduledFuture<?> recheckJob;
    /** Removed channels without a definite answer, waiting to be read once more. */
    private final Set<SmaChannel> toRecheck = EnumSet.noneOf(SmaChannel.class);
    /** Channels read once more in this initialization; each channel is rechecked only once. */
    private final Set<SmaChannel> rechecked = EnumSet.noneOf(SmaChannel.class);
    /** Runs the poll loop, the retry and the recheck job; {@link #scheduler} except in tests. */
    private final ScheduledExecutorService executor;

    /** Incremented on every (re)initialization and dispose; callbacks of an older generation are ignored. */
    private volatile int generation;
    /** Incremented with every read plan; answers of polls of an older plan are ignored. */
    private int plan;
    /** Whether a probe after the initial detection runs (pending channels or recheck); only one at a time. */
    private boolean probing;
    private @Nullable BigDecimal lastGridRelay;
    private boolean lastActivePowerValid;

    public SmaInverterHandler(Thing thing) {
        super(thing);
        this.executor = scheduler;
    }

    /** For tests, which run the poll loop and the retry job themselves. */
    SmaInverterHandler(Thing thing, ScheduledExecutorService executor) {
        super(thing);
        this.executor = executor;
    }

    @Override
    public void modbusInitialize() {
        config = getConfigAs(SmaConfiguration.class);
        if (config.refresh < MIN_REFRESH_SECONDS || config.slowRefresh < MIN_REFRESH_SECONDS || config.maxTries < 1
                || config.mppTrackers < 0 || config.mppTrackers > MAX_MPP_TRACKERS) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.configuration-error");
            return;
        }
        declared = SmaChannelDetector.declaredChannels(thing.getThingTypeUID().getId());
        updateStatus(ThingStatus.UNKNOWN);
        int gen;
        synchronized (this) {
            gen = ++generation;
            retrySeconds = 0;
            toRecheck.clear();
            rechecked.clear();
        }
        startDetection(gen);
    }

    @Override
    public void dispose() {
        synchronized (this) {
            generation++;
            cancelRetry();
            cancelRecheck();
            cancelPolling();
            failedBlocks.clear();
            lastRead.clear();
            toRecheck.clear();
            rechecked.clear();
            probing = false;
        }
        super.dispose();
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (!(command instanceof RefreshType)) {
            return; // all channels are read only
        }
        long now = System.currentTimeMillis();
        synchronized (this) {
            if (connectionLost) {
                return; // the reconnect job reads all blocks with the first answer
            }
            // openHAB sends REFRESH for every linked channel at startup: read only blocks older than one interval
            for (Block block : blocks) {
                long age = now - lastRead.getOrDefault(block, 0L);
                if (age > TimeUnit.SECONDS.toMillis(config.refresh)
                        && block.entries().stream().anyMatch(e -> channelUid(e.channel()).equals(channelUID))) {
                    lastRead.put(block, now); // also suppresses further REFRESH until the answer arrives
                    due.add(block);
                }
            }
            readNext(generation, plan);
        }
    }

    /**
     * Keeps the Thing from reporting ONLINE on the bridge's word alone: after the bridge is back, the Thing stays
     * UNKNOWN until the next successful read. The poll loop and a pending retry keep running meanwhile.
     */
    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            if (thing.getStatusInfo().getStatusDetail() == ThingStatusDetail.BRIDGE_OFFLINE) {
                updateStatus(ThingStatus.UNKNOWN);
            }
        } else if (bridgeStatusInfo.getStatus() == ThingStatus.OFFLINE) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Detection

    private synchronized void startDetection(int gen) {
        if (gen != generation) {
            return;
        }
        Map<Integer, Register> candidates = candidates(declared);
        logger.debug("{}: reading nameplate and probing {} registers", thing.getUID(), candidates.size());
        try {
            submitOneTimePoll(request(REG_NAMEPLATE_START, REG_NAMEPLATE_COUNT, false), result -> {
                if (onNameplate(gen, result, true)) {
                    new Probe(gen, candidates, probe -> finishDetection(gen, probe),
                            reason -> scheduleRetry(gen, reason)).next();
                }
            }, failure -> communicationFailed(gen, failure));
        } catch (IllegalStateException e) {
            scheduleRetry(gen, e.getMessage());
        }
    }

    private synchronized void finishDetection(int gen, Probe probe) {
        if (gen != generation) {
            return;
        }
        boolean inOperation = SmaChannelDetector.isInOperation(probe.value(30217), probe.isValid(30775));
        Decision decision = SmaChannelDetector.decide(declared, probe.results, inOperation, config.mppTrackers);
        selected = decision.selected();
        pending = decision.pending();
        logger.info("{}: {} channels active, {} waiting for the inverter to feed in, {} not supported: {}",
                thing.getUID(), decision.active().size(), pending.size(), decision.removed().size(),
                names(decision.removed()));
        applyChannels();
        startPolling();
        scheduleRecheck(gen, decision.recheck());
    }

    private void startPendingDetection(int gen) {
        probing = true;
        Set<SmaChannel> toDecide = EnumSet.copyOf(pending);
        logger.debug("{}: inverter feeds in, deciding {} pending channels", thing.getUID(), toDecide.size());
        new Probe(gen, candidates(toDecide), probe -> finishPendingDetection(gen, toDecide, probe), reason -> {
            // keep polling, try again at the next poll in operation
            probing = false;
            logger.debug("{}: deciding pending channels failed: {}", thing.getUID(), reason);
        }).next();
    }

    private synchronized void finishPendingDetection(int gen, Set<SmaChannel> toDecide, Probe probe) {
        if (gen != generation) {
            return;
        }
        probing = false;
        Decision decision = SmaChannelDetector.decide(toDecide, probe.results, true, config.mppTrackers);
        Map<SmaChannel, Register> newSelected = new EnumMap<>(SmaChannel.class);
        newSelected.putAll(selected);
        decision.removed().forEach(newSelected::remove);
        newSelected.putAll(decision.selected());
        selected = newSelected;
        pending = Set.of();
        logger.info("{}: pending channels decided, {} active, not supported: {}", thing.getUID(),
                decision.active().size(), names(decision.removed()));
        applyChannels();
        startPolling();
        scheduleRecheck(gen, decision.recheck());
    }

    /**
     * Reads removed channels without a definite answer once more after {@code slowRefresh}: a single NaN is no proof
     * that the device does not support a register. Each channel is rechecked once per initialization.
     */
    private synchronized void scheduleRecheck(int gen, Set<SmaChannel> channels) {
        if (gen != generation) {
            return;
        }
        channels.stream().filter(c -> !rechecked.contains(c)).forEach(toRecheck::add);
        if (toRecheck.isEmpty() || recheckJob != null) {
            return;
        }
        logger.debug("{}: reading {} channels without a definite answer again in {} s: {}", thing.getUID(),
                toRecheck.size(), config.slowRefresh, names(toRecheck));
        recheckJob = executor.schedule(() -> startRecheck(gen), config.slowRefresh, TimeUnit.SECONDS);
    }

    private synchronized void startRecheck(int gen) {
        if (gen != generation) {
            return;
        }
        recheckJob = null;
        if (probing) {
            scheduleRecheck(gen, Set.of()); // the pending channels are being decided, try again later
            return;
        }
        Set<SmaChannel> toDecide = EnumSet.copyOf(toRecheck);
        toRecheck.clear();
        rechecked.addAll(toDecide);
        probing = true;
        new Probe(gen, candidates(toDecide), probe -> finishRecheck(gen, toDecide, probe), reason -> {
            logger.debug("{}: reading channels again failed: {}", thing.getUID(), reason);
            probing = false;
            rechecked.removeAll(toDecide);
            scheduleRecheck(gen, toDecide);
        }).next();
    }

    private synchronized void finishRecheck(int gen, Set<SmaChannel> toDecide, Probe probe) {
        if (gen != generation) {
            return;
        }
        probing = false;
        Decision decision = SmaChannelDetector.decide(toDecide, probe.results, inOperation(), config.mppTrackers);
        if (decision.selected().isEmpty()) {
            logger.debug("{}: confirmed as not supported: {}", thing.getUID(), names(toDecide));
            return;
        }
        Map<SmaChannel, Register> newSelected = new EnumMap<>(SmaChannel.class);
        newSelected.putAll(selected);
        newSelected.putAll(decision.selected());
        selected = newSelected;
        Set<SmaChannel> newPending = EnumSet.noneOf(SmaChannel.class);
        newPending.addAll(pending);
        newPending.addAll(decision.pending());
        pending = newPending;
        // NaN of a channel that is only valid while feeding in proves nothing while the inverter does not feed in
        Set<SmaChannel> supported = decision.active();
        if (!supported.isEmpty()) {
            logger.info("{}: supported after reading them again: {}", thing.getUID(), names(supported));
        }
        if (!decision.pending().isEmpty()) {
            logger.info("{}: waiting for the inverter to feed in again: {}", thing.getUID(), names(decision.pending()));
        }
        applyChannels();
        startPolling();
    }

    private synchronized void cancelRecheck() {
        ScheduledFuture<?> job = recheckJob;
        if (job != null) {
            job.cancel(false);
            recheckJob = null;
        }
    }

    /** Distinct candidate registers of the channels, by address. */
    private static Map<Integer, Register> candidates(Iterable<SmaChannel> channels) {
        Map<Integer, Register> result = new HashMap<>();
        for (SmaChannel channel : channels) {
            channel.getCandidates().forEach(r -> result.putIfAbsent(r.address(), r));
        }
        return result;
    }

    /**
     * Reads registers one after the other, each on its own, and records the kind of result. Only the answer to the
     * outstanding request counts; after the probe has finished, answers are ignored.
     */
    private class Probe {
        private final int gen;
        private final Deque<Register> todo;
        private final Consumer<Probe> onDone;
        private final Consumer<@Nullable String> onCommunicationFailure;
        final Map<Integer, ProbeResult> results = new HashMap<>();
        private final Map<Integer, Optional<BigDecimal>> values = new HashMap<>();
        private @Nullable Register outstanding;
        private boolean finished;

        /**
         * @param onDone called with the complete results
         * @param onCommunicationFailure called with the reason if a request fails without an answer of the device
         */
        Probe(int gen, Map<Integer, Register> registers, Consumer<Probe> onDone,
                Consumer<@Nullable String> onCommunicationFailure) {
            this.gen = gen;
            this.todo = new ArrayDeque<>(registers.values());
            this.onDone = onDone;
            this.onCommunicationFailure = onCommunicationFailure;
        }

        Optional<BigDecimal> value(int address) {
            return values.getOrDefault(address, Optional.empty());
        }

        boolean isValid(int address) {
            ProbeResult result = results.get(address);
            return result == ProbeResult.VALUE || result == ProbeResult.ZERO;
        }

        void next() {
            synchronized (SmaInverterHandler.this) {
                if (gen != generation || finished) {
                    return;
                }
                if (todo.isEmpty()) {
                    finished = true;
                    onDone.accept(this);
                    return;
                }
                Register register = todo.removeFirst();
                outstanding = register;
                try {
                    submitOneTimePoll(request(register.address(), register.count(), register.isHolding()),
                            result -> onResult(register, result), failure -> onFailure(register, failure));
                } catch (IllegalStateException e) {
                    fail(e.getMessage());
                }
            }
        }

        /** Whether an answer belongs to the outstanding request of a current, unfinished probe. */
        private boolean accepts(Register register) {
            if (gen != generation || finished || !register.equals(outstanding)) {
                return false;
            }
            outstanding = null;
            return true;
        }

        private void onResult(Register register, AsyncModbusReadResult result) {
            Optional<ModbusRegisterArray> data = result.getRegisters();
            Optional<BigDecimal> value = data.isPresent() ? SmaValueDecoder.decode(data.get().getBytes(), 0, register)
                    : Optional.empty();
            synchronized (SmaInverterHandler.this) {
                if (!accepts(register)) {
                    return;
                }
                values.put(register.address(), value);
                results.put(register.address(), value.isEmpty() ? ProbeResult.NAN
                        : value.get().signum() == 0 ? ProbeResult.ZERO : ProbeResult.VALUE);
                next();
            }
        }

        private void onFailure(Register register, AsyncModbusFailure<ModbusReadRequestBlueprint> failure) {
            synchronized (SmaInverterHandler.this) {
                if (!accepts(register)) {
                    return;
                }
                if (failure.getCause() instanceof ModbusSlaveErrorResponseException) {
                    results.put(register.address(), ProbeResult.EXCEPTION);
                    next();
                } else {
                    fail(failure.getCause().getMessage());
                }
            }
        }

        private void fail(@Nullable String reason) {
            finished = true;
            onCommunicationFailure.accept(reason);
        }
    }

    private void communicationFailed(int gen, AsyncModbusFailure<ModbusReadRequestBlueprint> failure) {
        scheduleRetry(gen, failure.getCause().getMessage());
    }

    private synchronized void scheduleRetry(int gen, @Nullable String reason) {
        if (gen != generation) {
            return;
        }
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, communicationError(reason));
        cancelRetry(); // at most one retry, even if several requests of this generation failed
        long delay = nextRetrySeconds(config.slowRefresh);
        logger.debug("{}: detection failed ({}), next try in {} s", thing.getUID(), reason, delay);
        retryJob = executor.schedule(() -> startDetection(gen), delay, TimeUnit.SECONDS);
    }

    /** Doubles the retry delay, starting with {@code first}, up to {@link #MAX_RETRY_SECONDS} (or {@code first}). */
    private long nextRetrySeconds(long first) {
        retrySeconds = retrySeconds == 0 ? first : Math.min(retrySeconds * 2, Math.max(MAX_RETRY_SECONDS, first));
        return retrySeconds;
    }

    private synchronized void cancelRetry() {
        ScheduledFuture<?> job = retryJob;
        if (job != null) {
            job.cancel(false);
            retryJob = null;
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Channels

    /** Recreates the thing's channels from the thing type, keeping the selected ones. */
    private void applyChannels() {
        ThingHandlerCallback callback = getCallback();
        ThingTypeInfo info = SmaThingTypes.THING_TYPES.get(thing.getThingTypeUID().getId());
        if (callback == null || info == null) {
            return;
        }
        Set<ChannelUID> keep = selected.keySet().stream().map(this::channelUid).collect(Collectors.toSet());
        List<Channel> channels = new ArrayList<>();
        for (String group : info.groups()) {
            ChannelGroupUID groupUID = new ChannelGroupUID(thing.getUID(), group);
            ChannelGroupTypeUID groupTypeUID = new ChannelGroupTypeUID(BINDING_ID,
                    group.startsWith("dc-") ? "dc" : group);
            for (ChannelBuilder builder : callback.createChannelBuilders(groupUID, groupTypeUID)) {
                Channel channel = builder.build();
                if (keep.contains(channel.getUID())) {
                    channels.add(channel);
                }
            }
        }
        Set<ChannelUID> existing = thing.getChannels().stream().map(Channel::getUID).collect(Collectors.toSet());
        Set<ChannelUID> wanted = channels.stream().map(Channel::getUID).collect(Collectors.toSet());
        if (!existing.equals(wanted)) {
            updateThing(editThing().withoutChannels(thing.getChannels()).withChannels(channels).build());
        }
    }

    private ChannelUID channelUid(SmaChannel channel) {
        return new ChannelUID(thing.getUID(), channel.getGroupId(), channel.getChannelId());
    }

    private static String names(Set<SmaChannel> channels) {
        return channels.stream().map(c -> c.getGroupId() + "#" + c.getChannelId()).collect(Collectors.joining(", "));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Polling

    /**
     * Replaces the read plan; answers of the replaced plan are ignored. The poll jobs only queue their blocks,
     * {@link #readNext} sends them one after the other.
     * <p>
     * The poll loop runs on the handler's scheduler and submits one-time polls instead of registering regular polls.
     * Unregistering a regular poll cancels it with interruption: a poll that waits for the shared connection of the
     * endpoint is interrupted and the Modbus transport logs a warning for it. Stopping the loop does not interrupt a
     * running request, so replacing the read plan when the pending channels are decided stays silent.
     */
    private synchronized void startPolling() {
        int gen = generation;
        int currentPlan = ++plan;
        cancelPolling();
        failedBlocks.clear();
        lastRead.clear();
        blocks = SmaReadPlan.build(selected);
        logger.debug("{}: read blocks {}", thing.getUID(), blocks);
        long slowRefresh = Math.max(config.slowRefresh, config.refresh);
        pollJobs.add(executor.scheduleWithFixedDelay(() -> poll(gen, currentPlan, PollClass.FAST), 0, config.refresh,
                TimeUnit.SECONDS));
        pollJobs.add(executor.scheduleWithFixedDelay(() -> poll(gen, currentPlan, PollClass.SLOW), 0, slowRefresh,
                TimeUnit.SECONDS));
        pollJobs.add(executor.scheduleWithFixedDelay(() -> pollNameplate(gen), NAMEPLATE_INTERVAL_MILLIS,
                NAMEPLATE_INTERVAL_MILLIS, TimeUnit.MILLISECONDS));
    }

    private synchronized void cancelPolling() {
        pollJobs.forEach(job -> job.cancel(false));
        pollJobs.clear();
        ScheduledFuture<?> job = reconnectJob;
        if (job != null) {
            job.cancel(false);
            reconnectJob = null;
        }
        due.clear();
        inFlight = 0;
        inFlightRequest = null;
        connectionLost = false;
        retrySeconds = 0;
    }

    /** Queues the blocks of the poll class; a block still waiting from the previous cycle is not queued twice. */
    private synchronized void poll(int gen, int readPlan, PollClass pollClass) {
        if (gen != generation || readPlan != plan || connectionLost) {
            return;
        }
        for (Block block : blocks) {
            if (block.pollClass() == pollClass) {
                due.add(block);
            }
        }
        readNext(gen, readPlan);
    }

    /**
     * Sends the next due block unless a request is in flight. Reading the blocks one after the other costs no time
     * (the Modbus transport executes the requests of an endpoint one after the other anyway) and lets the first
     * connection failure end the cycle.
     */
    private synchronized void readNext(int gen, int readPlan) {
        if (gen != generation || readPlan != plan) {
            return;
        }
        if (inFlight != 0) {
            Future<?> request = inFlightRequest;
            if (request == null || !request.isDone()) {
                return;
            }
            // the transport calls back within the request: a finished request has ended without an answer
            logger.debug("{}: a request ended without an answer", thing.getUID());
        }
        Iterator<Block> iterator = due.iterator();
        if (!iterator.hasNext()) {
            inFlight = 0;
            inFlightRequest = null;
            return;
        }
        Block block = iterator.next();
        iterator.remove();
        long id = ++requestIds;
        inFlight = id;
        inFlightRequest = null;
        try {
            Future<?> request = submitOneTimePoll(request(block.start(), block.length(), block.holding()),
                    result -> onBlock(gen, readPlan, id, block, result),
                    failure -> onBlockError(gen, readPlan, id, block, failure));
            if (inFlight == id) {
                inFlightRequest = request;
            }
        } catch (IllegalStateException e) {
            // no communication interface, e.g. the bridge is offline: skip the rest of this cycle
            logger.debug("{}: reading {} not possible: {}", thing.getUID(), block, e.getMessage());
            inFlight = 0;
            due.clear();
        }
    }

    /** Whether the answer belongs to the request in flight; if so, no request is in flight any more. */
    private boolean finish(long id) {
        if (inFlight != id) {
            return false;
        }
        inFlight = 0;
        inFlightRequest = null;
        return true;
    }

    /** The inverter answers (with data or a Modbus exception): after a connection loss, read all blocks again. */
    private void answered(Block block) {
        if (!connectionLost) {
            return;
        }
        connectionLost = false;
        retrySeconds = 0;
        ScheduledFuture<?> job = reconnectJob;
        if (job != null) {
            job.cancel(false);
            reconnectJob = null;
        }
        logger.debug("{}: the inverter answers again", thing.getUID());
        blocks.stream().filter(b -> !b.equals(block)).forEach(due::add);
    }

    /**
     * Stops reading after a request failed without an answer of the device and schedules a single request with a
     * growing delay. Failures of requests sent before the connection was lost do not count as further attempts.
     */
    private void connectionFailed(int gen, int readPlan, boolean current, @Nullable String reason) {
        if (connectionLost && !current) {
            return;
        }
        due.clear();
        // UNKNOWN: the bridge came back while the connection was lost
        if (!connectionLost || thing.getStatus() == ThingStatus.UNKNOWN) {
            connectionLost = true;
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, communicationError(reason));
        }
        scheduleReconnect(gen, readPlan, reason);
    }

    private void scheduleReconnect(int gen, int readPlan, @Nullable String reason) {
        long delay = nextRetrySeconds(config.refresh);
        logger.debug("{}: no answer ({}), next try with one request in {} s", thing.getUID(), reason, delay);
        ScheduledFuture<?> job = reconnectJob;
        if (job != null) {
            job.cancel(false);
        }
        reconnectJob = executor.schedule(() -> reconnect(gen, readPlan), delay, TimeUnit.SECONDS);
    }

    private synchronized void reconnect(int gen, int readPlan) {
        if (gen != generation || readPlan != plan || !connectionLost) {
            return;
        }
        reconnectJob = null;
        if (!blocks.isEmpty()) {
            due.add(blocks.get(0));
            readNext(gen, readPlan);
            if (connectionLost && inFlight == 0 && reconnectJob == null) {
                // nothing was sent: the bridge has no connection, and it does not initialize this Thing again
                scheduleReconnect(gen, readPlan, "no connection of the bridge");
            }
        }
    }

    private synchronized void pollNameplate(int gen) {
        if (gen != generation || connectionLost) {
            return;
        }
        try {
            submitOneTimePoll(request(REG_NAMEPLATE_START, REG_NAMEPLATE_COUNT, false),
                    result -> onNameplate(gen, result, false),
                    failure -> logger.debug("Reading nameplate failed: {}", failure.getCause().getMessage()));
        } catch (IllegalStateException e) {
            logger.debug("{}: reading nameplate not possible: {}", thing.getUID(), e.getMessage());
        }
    }

    private synchronized void onBlock(int gen, int readPlan, long id, Block block, AsyncModbusReadResult result) {
        if (gen != generation || readPlan != plan) {
            return;
        }
        boolean current = finish(id);
        Optional<ModbusRegisterArray> data = result.getRegisters();
        if (data.isPresent()) {
            answered(block);
            apply(gen, block, data.get());
        }
        if (current) {
            readNext(gen, readPlan);
        }
    }

    private void apply(int gen, Block block, ModbusRegisterArray data) {
        lastRead.put(block, System.currentTimeMillis());
        if (failedBlocks.remove(block)) {
            logger.info("{}: reading {} works again", thing.getUID(), block);
        }
        if (thing.getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatus.ONLINE);
        }
        byte[] bytes = data.getBytes();
        List<Optional<BigDecimal>> values = new ArrayList<>(block.entries().size());
        for (Entry entry : block.entries()) {
            Optional<BigDecimal> value = SmaValueDecoder.decode(bytes, block.byteOffset(entry), entry.register());
            values.add(value);
            if (entry.channel() == SmaChannel.STATUS_GRID_RELAY) {
                lastGridRelay = value.orElse(null);
            } else if (entry.channel() == SmaChannel.AC_ACTIVE_POWER) {
                lastActivePowerValid = value.isPresent();
            }
        }
        boolean feedingIn = inOperation(); // decides whether NaN power and current values mean 0 or UNDEF
        for (int i = 0; i < values.size(); i++) {
            SmaChannel channel = block.entries().get(i).channel();
            State state = SmaValueDecoder.toState(channel, values.get(i), feedingIn);
            if (state != null) {
                updateState(channelUid(channel), state);
            }
        }
        if (!pending.isEmpty() && !probing && inOperation()) {
            startPendingDetection(gen);
        }
    }

    /** Operation condition; without a grid relay channel the active power alone decides. */
    private boolean inOperation() {
        return selected.containsKey(SmaChannel.STATUS_GRID_RELAY)
                ? SmaChannelDetector.isInOperation(Optional.ofNullable(lastGridRelay), lastActivePowerValid)
                : lastActivePowerValid;
    }

    private synchronized void onBlockError(int gen, int readPlan, long id, Block block,
            AsyncModbusFailure<ModbusReadRequestBlueprint> failure) {
        if (gen != generation || readPlan != plan) {
            return;
        }
        boolean current = finish(id);
        Exception cause = failure.getCause();
        if (cause instanceof ModbusSlaveErrorResponseException) {
            answered(block);
            // the device rejects the block, e.g. after a firmware update: its channels get UNDEF
            if (failedBlocks.add(block)) {
                logger.warn("{}: the inverter rejects reading {}: {}. Reinitialize the thing to detect the channels "
                        + "again.", thing.getUID(), block, cause.getMessage());
            }
            for (Entry entry : block.entries()) {
                if (entry.channel().getNanPolicy() != SmaChannel.NanPolicy.HOLD) {
                    updateState(channelUid(entry.channel()), UnDefType.UNDEF);
                }
            }
            if (current) {
                readNext(gen, readPlan);
            }
        } else {
            logger.debug("{}: reading {} failed: {}", thing.getUID(), block, cause.getMessage());
            connectionFailed(gen, readPlan, current, cause.getMessage());
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Nameplate

    /**
     * Applies the nameplate as Thing properties.
     *
     * @param checkClass whether to compare the device class with the thing type (once per initialization)
     * @return whether the generation is still current
     */
    private synchronized boolean onNameplate(int gen, AsyncModbusReadResult result, boolean checkClass) {
        if (gen != generation) {
            return false;
        }
        Optional<ModbusRegisterArray> data = result.getRegisters();
        if (data.isEmpty()) {
            return true;
        }
        byte[] bytes = data.get().getBytes();
        Map<String, String> properties = editProperties();
        nameplate(bytes, REG_DEVICE_CLASS, Format.TAGLIST).ifPresent(code -> {
            properties.put(PROPERTY_DEVICE_CLASS,
                    SmaDeviceTypes.DEVICE_CLASSES.getOrDefault(code.intValue(), "unknown (" + code + ")"));
            if (checkClass) {
                checkDeviceClass(code.intValue());
            }
        });
        nameplate(bytes, REG_DEVICE_TYPE, Format.TAGLIST).ifPresent(code -> properties.put(Thing.PROPERTY_MODEL_ID,
                SmaDeviceTypes.MODELS.getOrDefault(code.intValue(), "unknown (" + code + ")")));
        nameplate(bytes, REG_VENDOR, Format.TAGLIST).ifPresent(code -> properties.put(Thing.PROPERTY_VENDOR,
                SmaDeviceTypes.VENDORS.getOrDefault(code.intValue(), "unknown (" + code + ")")));
        nameplate(bytes, REG_SERIAL_NUMBER, Format.RAW)
                .ifPresent(serial -> properties.put(Thing.PROPERTY_SERIAL_NUMBER, serial.toString()));
        nameplate(bytes, REG_FIRMWARE, Format.FW).ifPresent(
                fw -> properties.put(Thing.PROPERTY_FIRMWARE_VERSION, SmaValueDecoder.firmware(fw.longValue())));
        updateProperties(properties);
        return true;
    }

    private static Optional<BigInteger> nameplate(byte[] bytes, int address, Format format) {
        Register register = new Register(address, ValueType.UINT32, format);
        return SmaValueDecoder.raw(bytes, (address - REG_NAMEPLATE_START) * 2, register)
                .filter(raw -> !SmaValueDecoder.isNaN(raw, register));
    }

    private void checkDeviceClass(int deviceClass) {
        ThingTypeInfo info = SmaThingTypes.THING_TYPES.get(thing.getThingTypeUID().getId());
        if (info != null && info.deviceClass() != deviceClass) {
            String fitting = SmaThingTypes.THING_TYPES.entrySet().stream()
                    .filter(e -> e.getValue().deviceClass() == deviceClass).map(Map.Entry::getKey).findFirst()
                    .orElse("none");
            logger.warn("{}: the device reports device class {} but the thing type expects {}. Fitting thing type: {}",
                    thing.getUID(), deviceClass, info.deviceClass(), fitting);
        }
    }

    // ---------------------------------------------------------------------------------------------------------

    /** Translatable status description for a communication error. */
    private static String communicationError(@Nullable String reason) {
        return "@text/offline.communication-error [\"" + (reason == null ? "" : reason.replace("\"", "'")) + "\"]";
    }

    /** Read request; SMA register numbers are sent as they are (no offset). */
    private ModbusReadRequestBlueprint request(int address, int length, boolean holding) {
        return new ModbusReadRequestBlueprint(getSlaveId(),
                holding ? ModbusReadFunctionCode.READ_MULTIPLE_REGISTERS : ModbusReadFunctionCode.READ_INPUT_REGISTERS,
                address, length, config.maxTries);
    }
}
