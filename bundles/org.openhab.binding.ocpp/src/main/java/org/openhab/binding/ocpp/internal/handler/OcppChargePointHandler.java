/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.ocpp.internal.handler;

import static org.openhab.binding.ocpp.internal.OcppBindingConstants.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ocpp.internal.config.OcppChargePointConfiguration;
import org.openhab.binding.ocpp.internal.config.OcppServerConfiguration;
import org.openhab.binding.ocpp.internal.transport.ChargerCapabilities;
import org.openhab.binding.ocpp.internal.transport.Measurands;
import org.openhab.binding.ocpp.internal.transport.OcppTransport;
import org.openhab.core.library.types.DateTimeType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.thing.binding.BridgeHandler;
import org.openhab.core.types.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import eu.chargetime.ocpp.CallErrorException;
import eu.chargetime.ocpp.model.Confirmation;
import eu.chargetime.ocpp.model.Request;
import eu.chargetime.ocpp.model.core.AuthorizationStatus;
import eu.chargetime.ocpp.model.core.BootNotificationRequest;
import eu.chargetime.ocpp.model.core.ChangeConfigurationConfirmation;
import eu.chargetime.ocpp.model.core.ChangeConfigurationRequest;
import eu.chargetime.ocpp.model.core.ConfigurationStatus;
import eu.chargetime.ocpp.model.core.GetConfigurationConfirmation;
import eu.chargetime.ocpp.model.core.GetConfigurationRequest;
import eu.chargetime.ocpp.model.core.IdTagInfo;
import eu.chargetime.ocpp.model.core.MeterValuesRequest;
import eu.chargetime.ocpp.model.core.ResetRequest;
import eu.chargetime.ocpp.model.core.ResetType;
import eu.chargetime.ocpp.model.core.StartTransactionRequest;
import eu.chargetime.ocpp.model.core.StatusNotificationRequest;
import eu.chargetime.ocpp.model.core.StopTransactionRequest;
import eu.chargetime.ocpp.model.localauthlist.AuthorizationData;
import eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionConfirmation;
import eu.chargetime.ocpp.model.localauthlist.GetLocalListVersionRequest;
import eu.chargetime.ocpp.model.localauthlist.SendLocalListConfirmation;
import eu.chargetime.ocpp.model.localauthlist.SendLocalListRequest;
import eu.chargetime.ocpp.model.localauthlist.UpdateStatus;
import eu.chargetime.ocpp.model.localauthlist.UpdateType;
import eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequest;
import eu.chargetime.ocpp.model.remotetrigger.TriggerMessageRequestType;

/**
 * Represents one physical charger: tracks its session and routes its OCPP messages to the connectors.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public class OcppChargePointHandler extends BaseBridgeHandler {

    @FunctionalInterface
    private interface BootConfigStep {
        CompletableFuture<Confirmation> send();
    }

    record BootConfigRun(UUID session, int generation) {
    }

    /**
     * @param run the boot configuration the request belongs to, which a newer boot takes off the queue
     * @param wanted asked once the request's turn comes, as it can be withdrawn while it waits
     */
    private record PendingSend(UUID session, Request request, CompletableFuture<Confirmation> future,
            @Nullable BootConfigRun run, BooleanSupplier wanted) {
    }

    /** {@code poll} is typed non-null through a non-null element type, though an empty queue returns null. */
    private static <T> @Nullable T poll(Queue<T> queue) {
        return queue.poll();
    }

    private static final long LIVENESS_FLOOR_SECONDS = 180;
    private static final long STATUS_FALLBACK_SECONDS = 25;
    private static final long LEARN_WINDOW_SECONDS = 60;
    private static final int MAX_BOOT_CONFIG_ATTEMPTS = 3;
    private static final long BOOT_READY_BACKSTOP_MILLIS = 1000;
    private static final int PENDING_SEND_LIMIT = 32;
    private static final long PENDING_SEND_TIMEOUT_SECONDS = 30;
    private static final int OUTBOUND_LIMIT = 64;

    private final Logger logger = LoggerFactory.getLogger(OcppChargePointHandler.class);
    private final Map<Integer, OcppConnectorHandler> connectors = new ConcurrentHashMap<>();
    private final Map<Integer, Route> transactions = new ConcurrentHashMap<>();
    private final ConcurrentLinkedDeque<PendingSend> pendingSends = new ConcurrentLinkedDeque<>();
    private final Object dispatchLock = new Object();
    private final Deque<PendingSend> outbound = new ArrayDeque<>();
    private boolean dispatching;
    private @Nullable PendingSend inFlight;
    private long dispatchEpoch;
    private final Object stateLock = new Object();

    private volatile String chargePointId = "";
    private volatile int configSettleSeconds;
    private volatile boolean meterless;
    private volatile int heartbeat;

    private volatile @Nullable OcppServerBridgeHandler server;
    private volatile @Nullable UUID session;
    private volatile boolean operational;
    private final Map<String, String> acceptedMeasurands = new ConcurrentHashMap<>();
    private volatile ChargerCapabilities capabilities = ChargerCapabilities.unknown();
    // Kept over a read that fails: the boot before may have been withdrawn with its list still to be sent.
    private volatile boolean localAuthListSupported;
    private volatile List<String> localAuthList = List.of();
    private volatile boolean learningCard;
    private volatile @Nullable ScheduledFuture<?> learnTask;
    private volatile @Nullable ScheduledFuture<?> bootConfigTask;
    private volatile @Nullable ScheduledFuture<?> livenessTask;
    private volatile @Nullable ScheduledFuture<?> statusFallbackTask;
    private volatile @Nullable ScheduledFuture<?> readyTask;
    private volatile boolean bootAccepted;
    private volatile boolean awaitingBootAnswer;
    private volatile @Nullable String appliedConfigFingerprint;
    private volatile @Nullable String attemptedConfigFingerprint;
    private final AtomicInteger bootConfigAttempts = new AtomicInteger();
    private final AtomicInteger bootConfigGeneration = new AtomicInteger();

    public OcppChargePointHandler(Bridge bridge) {
        super(bridge);
    }

    /** Part of what identifies a transaction: every server counts its own. */
    public @Nullable ThingUID getServerUID() {
        return getThing().getBridgeUID();
    }

    public String getChargePointId() {
        return chargePointId;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (CHANNEL_RESET.equals(channelUID.getId()) && command == OnOffType.ON) {
            if (isReady()) {
                send(new ResetRequest(ResetType.Soft)).whenComplete((confirmation, ex) -> {
                    if (ex != null) {
                        logger.warn("Reset of {} failed: {}", chargePointId, ex.getMessage());
                    }
                });
            } else {
                logger.debug("Reset of {} skipped — charge point not ready", chargePointId);
            }
            updateState(CHANNEL_RESET, OnOffType.OFF);
        } else if (CHANNEL_LOCAL_AUTH_LIST.equals(channelUID.getId()) && command instanceof StringType text) {
            setLocalAuthList(parseTagList(text.toString()));
        } else if (CHANNEL_LEARN_CARD.equals(channelUID.getId()) && command instanceof OnOffType onOff) {
            if (onOff == OnOffType.ON) {
                learningCard = true;
                cancel(learnTask);
                learnTask = scheduler.schedule(this::stopLearning, LEARN_WINDOW_SECONDS, TimeUnit.SECONDS);
                logger.info("Learning next card for {} — present a card within {} s", chargePointId,
                        LEARN_WINDOW_SECONDS);
            } else {
                stopLearning();
            }
        }
    }

    private void stopLearning() {
        learningCard = false;
        cancel(learnTask);
        learnTask = null;
        updateState(CHANNEL_LEARN_CARD, OnOffType.OFF);
    }

    private void setLocalAuthList(List<String> tags) {
        localAuthList = tags;
        updateProperty(PROPERTY_LOCAL_AUTH_LIST, tags.isEmpty() ? null : String.join(",", tags));
        updateState(CHANNEL_LOCAL_AUTH_LIST, new StringType(String.join(",", tags)));
        if (isReady() && Boolean.TRUE.equals(capabilities.supportsLocalAuthList().orElse(false))) {
            provisionLocalAuthList(tags, null).whenComplete((confirmation, ex) -> {
                if (ex != null) {
                    logger.warn("SendLocalList to {} failed: {}", chargePointId, ex.getMessage());
                }
            });
        }
    }

    public void onAuthorized(@Nullable String idTag) {
        if (idTag == null || idTag.isBlank() || !learningCard) {
            return;
        }
        stopLearning();
        if (!localAuthList.contains(idTag)) {
            List<String> updated = new ArrayList<>(localAuthList);
            updated.add(idTag);
            logger.info("Learned card {} for {}", idTag, chargePointId);
            setLocalAuthList(updated);
        }
    }

    @Override
    public void initialize() {
        OcppChargePointConfiguration config = getConfigAs(OcppChargePointConfiguration.class);
        chargePointId = config.chargePointId;
        configSettleSeconds = config.configSettleSeconds;
        meterless = config.meterless;
        heartbeat = config.heartbeat;
        String savedAuthList = getThing().getProperties().get(PROPERTY_LOCAL_AUTH_LIST);
        if (savedAuthList != null && !savedAuthList.isBlank()) {
            localAuthList = parseTagList(savedAuthList);
            updateState(CHANNEL_LOCAL_AUTH_LIST, new StringType(String.join(",", localAuthList)));
        }
        if (chargePointId.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR,
                    "chargePointId must be set to the charger's OCPP identity");
            return;
        }
        OcppServerBridgeHandler serverHandler = serverHandler();
        if (serverHandler == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        this.server = serverHandler;
        Bridge bridge = getBridge();
        if (bridge != null && bridge.getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        } else {
            updateStatus(ThingStatus.UNKNOWN);
        }
        serverHandler.registerChargePoint(chargePointId, this);
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        // Not super: a bridge re-init starts with an empty charge-point map.
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            OcppServerBridgeHandler serverHandler = serverHandler();
            if (serverHandler != null && !chargePointId.isBlank()) {
                this.server = serverHandler;
                if (getThing().getStatus() != ThingStatus.ONLINE) {
                    updateStatus(ThingStatus.UNKNOWN);
                }
                serverHandler.registerChargePoint(chargePointId, this);
            }
        } else {
            if (learningCard) {
                updateState(CHANNEL_LEARN_CARD, OnOffType.OFF);
            }
            cancelScheduledWork();
            synchronized (stateLock) {
                session = null;
                operational = false;
            }
            failPendingSends();
            updateState(CHANNEL_CONNECTED, OnOffType.OFF);
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    @Override
    public void dispose() {
        cancelScheduledWork();
        OcppServerBridgeHandler serverHandler = server;
        if (serverHandler != null) {
            serverHandler.unregisterChargePoint(chargePointId, this);
        }
        server = null;
        synchronized (stateLock) {
            session = null;
            operational = false;
        }
        failPendingSends();
        connectors.clear();
        transactions.clear();
    }

    private void cancelScheduledWork() {
        cancel(bootConfigTask);
        cancel(livenessTask);
        cancel(statusFallbackTask);
        cancel(readyTask);
        cancel(learnTask);
        bootConfigTask = null;
        livenessTask = null;
        statusFallbackTask = null;
        readyTask = null;
        learnTask = null;
        learningCard = false;
    }

    private @Nullable OcppServerBridgeHandler serverHandler() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            return null;
        }
        BridgeHandler handler = bridge.getHandler();
        return handler instanceof OcppServerBridgeHandler serverBridgeHandler ? serverBridgeHandler : null;
    }

    public void registerConnector(int connectorId, OcppConnectorHandler handler) {
        connectors.put(connectorId, handler);
        // A Thing serves one connector, also when a bridge update halfway through an edit registered its old id again.
        connectors.entrySet().removeIf(e -> e.getKey() != connectorId && handler.equals(e.getValue()));
    }

    public void unregisterConnector(int connectorId, OcppConnectorHandler handler) {
        connectors.remove(connectorId, handler);
    }

    /** A charger has one ChargePointMaxProfile, so only the lowest connector set to send it does. */
    public OptionalInt chargePointMaxOwner() {
        return connectors.entrySet().stream().filter(e -> e.getValue().sendsChargePointMax())
                .mapToInt(Map.Entry::getKey).min();
    }

    public CompletionStage<Confirmation> send(Request request) {
        return send(request, null, () -> true);
    }

    /** @param wanted must not block or take a lock: it runs while the queue is held */
    CompletionStage<Confirmation> send(Request request, BooleanSupplier wanted) {
        return send(request, null, wanted);
    }

    private CompletionStage<Confirmation> send(Request request, BootConfigRun run) {
        return send(request, run, () -> true);
    }

    private CompletionStage<Confirmation> send(Request request, @Nullable BootConfigRun run, BooleanSupplier wanted) {
        UUID localSession = session;
        if (localSession == null) {
            return CompletableFuture
                    .failedFuture(new IllegalStateException("Charger " + chargePointId + " is offline"));
        }
        CompletableFuture<Confirmation> future = new CompletableFuture<>();
        PendingSend pending = new PendingSend(localSession, request, future, run, wanted);
        if (!operational) {
            if (pendingSends.size() >= PENDING_SEND_LIMIT) {
                return CompletableFuture.failedFuture(
                        new IllegalStateException("Charger " + chargePointId + " not ready and its queue is full"));
            }
            pendingSends.add(pending);
            // A charger that connects but never becomes operational must not hold a queued command until the watchdog.
            expireWhenNeverReady(pending);
            if (session == null) {
                if (pendingSends.remove(pending)) {
                    future.completeExceptionally(
                            new IllegalStateException("Charger " + chargePointId + " disconnected"));
                }
            } else if (operational && pendingSends.remove(pending)) {
                enqueue(pending);
            }
            return future;
        }
        enqueue(pending);
        return future;
    }

    private void expireWhenNeverReady(PendingSend pending) {
        scheduler.schedule(() -> {
            if (pendingSends.remove(pending)) {
                pending.future().completeExceptionally(new TimeoutException("Charger " + chargePointId
                        + " did not become ready within " + PENDING_SEND_TIMEOUT_SECONDS + "s"));
            }
        }, PENDING_SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** Sends before the charger counts as ready, unless a newer boot than {@code run} arrives first. */
    CompletionStage<Confirmation> sendNow(Request request, BootConfigRun run) {
        UUID localSession = session;
        if (localSession == null) {
            return CompletableFuture
                    .failedFuture(new IllegalStateException("Charger " + chargePointId + " is offline"));
        }
        CompletableFuture<Confirmation> future = new CompletableFuture<>();
        enqueue(new PendingSend(localSession, request, future, run, () -> true));
        return future;
    }

    private void enqueue(PendingSend pending) {
        boolean full = false;
        boolean startDrain = false;
        long epoch = 0;
        synchronized (dispatchLock) {
            if (outbound.size() >= OUTBOUND_LIMIT) {
                full = true;
            } else {
                outbound.add(pending);
                if (!dispatching) {
                    dispatching = true;
                    epoch = dispatchEpoch;
                    startDrain = true;
                }
            }
        }
        if (full) {
            pending.future().completeExceptionally(
                    new IllegalStateException("Charger " + chargePointId + " outbound queue is full"));
            return;
        }
        if (startDrain) {
            drainOutbound(epoch);
        }
    }

    private void drainOutbound(long epoch) {
        while (true) {
            PendingSend next;
            boolean superseded;
            boolean overtaken;
            boolean withdrawn;
            List<PendingSend> held = List.of();
            synchronized (dispatchLock) {
                if (epoch != dispatchEpoch) {
                    return;
                }
                next = poll(outbound);
                if (next == null) {
                    dispatching = false;
                    return;
                }
                UUID localSession = session;
                superseded = localSession == null || !next.session().equals(localSession);
                BootConfigRun run = next.run();
                overtaken = run != null && !isCurrent(run);
                if (!superseded && run == null && !operational) {
                    held = holdBack(next);
                }
                withdrawn = held.isEmpty() && !superseded && !overtaken && !next.wanted().getAsBoolean();
                if (held.isEmpty() && !superseded && !overtaken && !withdrawn) {
                    inFlight = next;
                }
            }
            if (!held.isEmpty()) {
                held.forEach(this::expireWhenNeverReady);
                // The boot may have been answered since, and then nobody else empties the queue.
                flushPendingSends(next.session());
                continue;
            }
            if (superseded) {
                next.future().completeExceptionally(
                        new IllegalStateException("Charger " + chargePointId + " reconnected; request superseded"));
                continue;
            }
            if (overtaken) {
                next.future().completeExceptionally(new CancellationException("a newer boot replaced the request"));
                continue;
            }
            if (withdrawn) {
                next.future().completeExceptionally(
                        new IllegalStateException("the request was withdrawn before it was sent"));
                continue;
            }
            PendingSend current = next;
            transmit(current.session(), current.request()).whenComplete((confirmation, ex) -> {
                boolean live;
                synchronized (dispatchLock) {
                    live = epoch == dispatchEpoch;
                    if (live) {
                        inFlight = null;
                    }
                }
                if (!live) {
                    return;
                }
                if (ex != null) {
                    current.future().completeExceptionally(ex);
                } else {
                    current.future().complete(confirmation);
                }
                drainOutbound(epoch);
            });
            return;
        }
    }

    /**
     * Takes what a boot overtook back off the outbound queue, ahead of anything asked for since, so that an older
     * limit does not end up overriding a newer one. Called with the dispatch lock held.
     */
    private List<PendingSend> holdBack(PendingSend first) {
        List<PendingSend> held = new ArrayList<>();
        held.add(first);
        outbound.stream().filter(pending -> pending.run() == null).forEach(held::add);
        outbound.removeIf(pending -> pending.run() == null);
        for (int i = held.size() - 1; i >= 0; i--) {
            pendingSends.addFirst(held.get(i));
        }
        return held;
    }

    private CompletionStage<Confirmation> transmit(UUID localSession, Request request) {
        OcppServerBridgeHandler serverHandler = server;
        OcppTransport transport = serverHandler != null ? serverHandler.getTransport() : null;
        if (transport == null) {
            return CompletableFuture
                    .failedFuture(new IllegalStateException("Charger " + chargePointId + " is offline"));
        }
        // OCPP 1.6 §4.6: a charger may skip its heartbeat while it answers polls, so a reply is liveness too.
        return transport.send(localSession, request).whenComplete((confirmation, ex) -> {
            if (localSession.equals(session) && (ex == null || isCallError(ex))) {
                recordActivity();
            }
        });
    }

    private static boolean isCallError(Throwable ex) {
        Throwable cause = ex instanceof CompletionException && ex.getCause() != null ? ex.getCause() : ex;
        return cause instanceof CallErrorException;
    }

    private void becomeReady(UUID expectedSession) {
        becomeReady(expectedSession, null);
    }

    /**
     * @param run the boot configuration this readiness belongs to, or null when it holds for whichever is current
     * @return false when a newer boot or session has taken over from {@code run}
     */
    boolean becomeReady(UUID expectedSession, @Nullable BootConfigRun run) {
        synchronized (stateLock) {
            if (!expectedSession.equals(session) || (run != null && !isCurrent(run))) {
                return false;
            }
            if (operational) {
                return true;
            }
            operational = true;
        }
        flushPendingSends(expectedSession);
        if (isReadyOn(expectedSession)) {
            connectors.values().forEach(OcppConnectorHandler::onChargePointReady);
        }
        return true;
    }

    private void failPendingSends() {
        List<PendingSend> toFail = new ArrayList<>();
        PendingSend pending;
        while ((pending = poll(pendingSends)) != null) {
            toFail.add(pending);
        }
        synchronized (dispatchLock) {
            // Library never completes an in-flight request on session close.
            dispatchEpoch++;
            PendingSend current = inFlight;
            if (current != null) {
                toFail.add(current);
                inFlight = null;
            }
            PendingSend queued;
            while ((queued = poll(outbound)) != null) {
                toFail.add(queued);
            }
            dispatching = false;
        }
        for (PendingSend p : toFail) {
            p.future().completeExceptionally(new IllegalStateException("Charger " + chargePointId + " disconnected"));
        }
    }

    private void flushPendingSends(UUID expectedSession) {
        PendingSend pending;
        // A boot arriving meanwhile shuts the queue again; what is left waits for its answer.
        while (isReadyOn(expectedSession) && (pending = poll(pendingSends)) != null) {
            enqueue(pending);
        }
    }

    private boolean isReadyOn(UUID expectedSession) {
        return operational && expectedSession.equals(session);
    }

    public boolean isReady() {
        return session != null && operational;
    }

    public void onConnected(UUID session) {
        synchronized (stateLock) {
            bootAccepted = false;
            awaitingBootAnswer = false;
            operational = false;
            this.session = session;
            cancel(readyTask);
            readyTask = null;
        }
        failPendingSends();
        logger.debug("Charge point {} online on session {}", chargePointId, session);
        updateStatus(ThingStatus.ONLINE);
        updateState(CHANNEL_CONNECTED, OnOffType.ON);
        recordActivity();
        // No requests until the boot is accepted (OCPP 1.6), so a BootNotification gets a grace period first.
        synchronized (stateLock) {
            if (session.equals(this.session)) {
                cancel(statusFallbackTask);
                statusFallbackTask = scheduler.schedule(() -> reconnectedWithoutBoot(session), STATUS_FALLBACK_SECONDS,
                        TimeUnit.SECONDS);
            }
        }
    }

    private void requestConnectorStatuses() {
        for (OcppConnectorHandler connector : connectors.values()) {
            connector.requestStatus();
        }
        triggerUndiscoveredConnectors(null);
    }

    private void requestConnectorStatusesNow(BootConfigRun run) {
        for (OcppConnectorHandler connector : connectors.values()) {
            connector.requestStatusNow(run);
        }
        triggerUndiscoveredConnectors(run);
    }

    private void triggerUndiscoveredConnectors(@Nullable BootConfigRun beforeReady) {
        int count = capabilities.numberOfConnectors().orElse(0);
        for (int id = 1; id <= count; id++) {
            if (connectors.containsKey(id)) {
                continue;
            }
            int connectorId = id;
            TriggerMessageRequest request = new TriggerMessageRequest(TriggerMessageRequestType.StatusNotification);
            request.setConnectorId(connectorId);
            CompletionStage<Confirmation> result = beforeReady != null ? sendNow(request, beforeReady) : send(request);
            result.whenComplete((confirmation, ex) -> {
                if (ex != null) {
                    logger.debug("TriggerMessage[StatusNotification] for undiscovered connector {} on {} failed: {}",
                            connectorId, chargePointId, ex.toString());
                }
            });
        }
    }

    public void onDisconnected(UUID closedSession) {
        synchronized (stateLock) {
            if (!closedSession.equals(session)) {
                return; // a stale session closing after a reconnect — the charger is still live
            }
            session = null;
            operational = false;
            // Not after the lock, where a session that connects meanwhile would lose the work it just scheduled.
            cancelScheduledWork();
        }
        failPendingSends();
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Charger disconnected");
        updateState(CHANNEL_CONNECTED, OnOffType.OFF);
    }

    public void onBootNotification(BootNotificationRequest request) {
        UUID bootSession;
        int generation;
        synchronized (stateLock) {
            // From here on an earlier run is overtaken, before anything below gives it time for another write.
            bootAccepted = true;
            awaitingBootAnswer = true;
            operational = false;
            generation = bootConfigGeneration.incrementAndGet();
            bootSession = session;
            cancel(statusFallbackTask);
            statusFallbackTask = null;
            if (bootSession != null) {
                armReadyBackstop(new BootConfigRun(bootSession, generation));
            }
        }
        setProperty(Thing.PROPERTY_VENDOR, request.getChargePointVendor());
        setProperty(Thing.PROPERTY_MODEL_ID, request.getChargePointModel());
        setProperty(Thing.PROPERTY_FIRMWARE_VERSION, request.getFirmwareVersion());
        setProperty(Thing.PROPERTY_SERIAL_NUMBER, request.getChargePointSerialNumber());
        recordActivity();
        connectors.values().forEach(OcppConnectorHandler::onChargerBooted);
        if (bootSession == null) {
            return;
        }
        scheduleBootConfig(new BootConfigRun(bootSession, generation));
    }

    /** The charger can be addressed once its BootNotification answer has left the transport. */
    public void onBootConfirmationSent(UUID bootSession) {
        becomeReady(bootSession);
    }

    public void onStatusNotification(StatusNotificationRequest request) {
        touch();
        int connectorId = request.getConnectorId() == null ? 0 : request.getConnectorId();
        if (connectorId <= 0) {
            return; // connectorId 0 is a charger-wide status; no per-connector channel for it
        }
        OcppConnectorHandler connector = connectors.get(connectorId);
        if (connector != null) {
            int outlet = connector.outlet();
            if (connector.equals(connectors.get(connectorId))) {
                connector.onStatusNotification(request, outlet);
            }
        } else {
            OcppServerBridgeHandler serverHandler = server;
            if (serverHandler != null) {
                serverHandler.connectorDiscovered(chargePointId, connectorId);
            }
        }
    }

    public void onMeterValues(MeterValuesRequest request) {
        touch();
        int connectorId = request.getConnectorId() == null ? 0 : request.getConnectorId();
        if (connectorId <= 0) {
            return;
        }
        OcppConnectorHandler connector = connectors.get(connectorId);
        if (connector != null) {
            int outlet = connector.outlet();
            if (connector.equals(connectors.get(connectorId))) {
                connector.onMeterValues(request, outlet);
            }
        } else {
            logger.debug("MeterValues for {} connector {} with no matching thing", chargePointId, connectorId);
        }
    }

    public void onHeartbeat() {
        touch();
    }

    public int getHeartbeatOverride() {
        return heartbeat;
    }

    public ChargerCapabilities getCapabilities() {
        return capabilities;
    }

    public void onStartTransaction(StartTransactionRequest request, int transactionId) {
        touch();
        int connectorId = request.getConnectorId() == null ? 0 : request.getConnectorId();
        OcppConnectorHandler connector = connectors.get(connectorId);
        if (connector != null) {
            int outlet = connector.outlet();
            if (connector.equals(connectors.get(connectorId))) {
                transactions.values().removeIf(route -> connector.equals(route.connector()));
                transactions.put(transactionId, new Route(connector, outlet));
                connector.onTransactionStarted(request, transactionId, outlet);
            }
        }
    }

    public void onStopTransaction(StopTransactionRequest request) {
        touch();
        Integer transactionId = request.getTransactionId();
        if (transactionId == null) {
            return;
        }
        Route route = transactions.remove(transactionId);
        OcppServerBridgeHandler serverHandler = server;
        // The only trace of it after a restart mid-transaction.
        Integer storedConnectorId = serverHandler != null
                ? serverHandler.transactionConnector(transactionId, chargePointId)
                : null;
        if (serverHandler != null && (route != null || storedConnectorId != null)) {
            serverHandler.forgetTransaction(transactionId);
        }
        if (storedConnectorId != null) {
            // Looked up after the release: a connector that still recovered the transaction is registered by now, and
            // may have replaced the handler that saw it start.
            OcppConnectorHandler registered = connectors.get(storedConnectorId);
            int current = registered != null ? registered.outlet() : 0;
            if (registered != null && registered.equals(connectors.get(storedConnectorId))) {
                route = new Route(registered, current);
            }
        }
        if (route != null) {
            route.connector().onTransactionStopped(request, route.outlet());
        }
    }

    public @Nullable Integer recoverTransactionId(int connectorId) {
        OcppServerBridgeHandler serverHandler = server;
        return serverHandler != null ? serverHandler.openTransactionFor(chargePointId, connectorId) : null;
    }

    public @Nullable Integer recoverMeterStart(int transactionId) {
        OcppServerBridgeHandler serverHandler = server;
        return serverHandler != null ? serverHandler.meterStartOf(transactionId, chargePointId) : null;
    }

    public void rememberExternalStart(int transactionId, double wattHours) {
        OcppServerBridgeHandler serverHandler = server;
        if (serverHandler != null) {
            serverHandler.rememberExternalStart(transactionId, chargePointId, wattHours);
        }
    }

    public @Nullable Double recoverExternalStart(int transactionId) {
        OcppServerBridgeHandler serverHandler = server;
        return serverHandler != null ? serverHandler.externalStartOf(transactionId, chargePointId) : null;
    }

    /** The route stays until the stop arrives or the connector starts another transaction. */
    public void transactionCompleted(int transactionId) {
        OcppServerBridgeHandler serverHandler = server;
        if (serverHandler != null) {
            serverHandler.forgetTransaction(transactionId);
        }
    }

    private void scheduleBootConfig(BootConfigRun run) {
        synchronized (stateLock) {
            if (!isCurrent(run)) {
                return; // the tasks are the newer boot's by now
            }
            armReadyBackstop(run);
            cancel(bootConfigTask);
            bootConfigTask = scheduler.schedule(() -> runBootConfig(run), Math.max(0, configSettleSeconds),
                    TimeUnit.SECONDS);
        }
    }

    private void armReadyBackstop(BootConfigRun run) {
        cancel(readyTask);
        readyTask = scheduler.schedule(() -> becomeReady(run.session(), run), BOOT_READY_BACKSTOP_MILLIS,
                TimeUnit.MILLISECONDS);
    }

    private void runBootConfig(BootConfigRun run) {
        if (!isCurrent(run)) {
            logger.debug("Boot config for {} skipped — a newer session or boot replaced it during the settle delay",
                    chargePointId);
            return;
        }
        readCapabilities(run);
    }

    private boolean isCurrent(BootConfigRun run) {
        return run.session().equals(session) && run.generation() == bootConfigGeneration.get();
    }

    private void readCapabilities(BootConfigRun run) {
        send(new GetConfigurationRequest(), run).whenComplete((confirmation, ex) -> {
            if (!isCurrent(run)) {
                return;
            }
            boolean read = applyCapabilities(confirmation, ex);
            if (read) {
                connectors.values().forEach(OcppConnectorHandler::onCapabilitiesRead);
            }
            reconcileLocalAuthList(run);
            runBootConfigBurst(run, !read);
        });
    }

    /** A charger that was already up when the binding connected sends no BootNotification. */
    void reconnectedWithoutBoot(UUID connectedSession) {
        BootConfigRun run;
        synchronized (stateLock) {
            // Claimed together with the check, so a boot arriving now takes over from this run and not the reverse.
            if (bootAccepted || !connectedSession.equals(session)) {
                return;
            }
            run = new BootConfigRun(connectedSession, bootConfigGeneration.incrementAndGet());
        }
        logger.debug("Charge point {} reconnected without booting; treating it as ready", chargePointId);
        if (!becomeReady(connectedSession, run)) {
            return;
        }
        readCapabilities(run);
        requestConnectorStatusesNow(run);
    }

    /** @return whether the charger reported its configuration; what it reported before a reboot is not reused */
    private boolean applyCapabilities(@Nullable Confirmation confirmation, @Nullable Throwable ex) {
        if (!(confirmation instanceof GetConfigurationConfirmation reported)) {
            logger.debug("Charge point {} did not report its configuration ({}); continuing with defaults",
                    chargePointId, ex == null ? confirmation : ex.getMessage());
            capabilities = ChargerCapabilities.unknown();
            return false;
        }
        capabilities = ChargerCapabilities.from(reported);
        localAuthListSupported = Boolean.TRUE.equals(capabilities.supportsLocalAuthList().orElse(false));
        publishCapabilities(capabilities);
        return true;
    }

    private void publishCapabilities(ChargerCapabilities caps) {
        if (caps.isEmpty()) {
            logger.debug("Charge point {} reported no configuration", chargePointId);
            return;
        }
        logger.debug("Charge point {} capabilities: {}", chargePointId, caps.summary());
        if (logger.isDebugEnabled()) {
            caps.raw().forEach((key, value) -> logger.debug("  {} {} = {}", chargePointId, key, value));
        }
        caps.featureProfiles()
                .ifPresent(profiles -> updateProperty("ocppSupportedFeatureProfiles", String.join(", ", profiles)));
        caps.allowedChargingRateUnits()
                .ifPresent(units -> updateProperty("ocppChargingRateUnit", String.join(", ", units)));
        caps.heartbeatIntervalSeconds().ifPresent(seconds -> updateProperty("ocppHeartbeatInterval", seconds + " s"));
    }

    /**
     * @param readFailed the charger's configuration could not be read, so a fingerprint match cannot be taken as
     *            proof that it still holds its settings
     */
    private void runBootConfigBurst(BootConfigRun run, boolean readFailed) {
        if (!isCurrent(run)) {
            logger.debug("Boot config for {} skipped — a newer session or boot replaced it", chargePointId);
            return;
        }
        OcppServerBridgeHandler serverHandler = server;
        if (serverHandler == null) {
            return;
        }
        OcppServerConfiguration config = serverHandler.getServerConfig();
        String fingerprint = configFingerprint(config);
        if (!fingerprint.equals(attemptedConfigFingerprint)) {
            attemptedConfigFingerprint = fingerprint;
            bootConfigAttempts.set(0);
            acceptedMeasurands.clear();
        }
        if (fingerprint.equals(appliedConfigFingerprint)) {
            if (!readFailed && stillSetOnCharger(config)) {
                logger.debug("Boot config for {} already applied; skipping", chargePointId);
                requestConnectorStatuses();
                return;
            }
            logger.debug("Boot config for {} cannot be confirmed as still set; sending it again", chargePointId);
            appliedConfigFingerprint = null;
            bootConfigAttempts.set(0);
        }
        if (bootConfigAttempts.get() >= MAX_BOOT_CONFIG_ATTEMPTS) {
            logger.debug("Boot config for {} not attempted again after {} failed tries", chargePointId,
                    MAX_BOOT_CONFIG_ATTEMPTS);
            requestConnectorStatuses();
            return;
        }
        List<BootConfigStep> steps = new ArrayList<>();
        if (meterless) {
            steps.add(() -> sendConfig(run, "ClockAlignedDataInterval", "0"));
        } else {
            if (config.meterValueSampleInterval >= 0) {
                steps.add(() -> sendConfig(run, "MeterValueSampleInterval",
                        Integer.toString(config.meterValueSampleInterval)));
            }
            if (!config.meterValuesData.isBlank()) {
                steps.add(() -> negotiateMeasurand(run, "MeterValuesSampledData",
                        startingMeasurands(config, "MeterValuesSampledData")));
                steps.add(() -> negotiateMeasurand(run, "MeterValuesAlignedData",
                        startingMeasurands(config, "MeterValuesAlignedData")));
            }
            if (config.clockAlignedDataInterval >= 0) {
                steps.add(() -> sendConfig(run, "ClockAlignedDataInterval",
                        Integer.toString(config.clockAlignedDataInterval)));
            }
        }
        if (config.disableRemoteTxAuthorization) {
            steps.add(() -> sendConfig(run, "AuthorizeRemoteTxRequests", "false"));
        }
        for (String pair : config.extraConfig) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                String key = pair.substring(0, equals).trim();
                String value = pair.substring(equals + 1).trim();
                steps.add(() -> sendConfig(run, key, value));
            }
        }
        runBootConfigStep(steps, 0, fingerprint, run, new AtomicBoolean(true));
    }

    /**
     * Whether the charger still reports the settings it accepted. A charger that resets them when it
     * reboots reports something else, and a setting it does not report at all cannot be confirmed.
     */
    private boolean stillSetOnCharger(OcppServerConfiguration config) {
        Map<String, String> reported = capabilities.raw();
        if (reported.isEmpty()) {
            return true;
        }
        Map<String, String> wanted = new LinkedHashMap<>();
        if (meterless) {
            wanted.put("ClockAlignedDataInterval", "0");
        } else {
            if (config.meterValueSampleInterval >= 0) {
                wanted.put("MeterValueSampleInterval", Integer.toString(config.meterValueSampleInterval));
            }
            if (config.clockAlignedDataInterval >= 0) {
                wanted.put("ClockAlignedDataInterval", Integer.toString(config.clockAlignedDataInterval));
            }
        }
        if (config.disableRemoteTxAuthorization) {
            wanted.put("AuthorizeRemoteTxRequests", "false");
        }
        for (String pair : config.extraConfig) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                wanted.put(pair.substring(0, equals).trim(), pair.substring(equals + 1).trim());
            }
        }
        for (Map.Entry<String, String> entry : wanted.entrySet()) {
            if (!entry.getValue().equalsIgnoreCase(reported.get(entry.getKey()))) {
                return false;
            }
        }
        return true;
    }

    private String configFingerprint(OcppServerConfiguration config) {
        return chargePointId + "|" + meterless + "|" + config.meterValueSampleInterval + "|"
                + config.clockAlignedDataInterval + "|" + config.meterValuesData + "|"
                + config.disableRemoteTxAuthorization + "|" + String.join(",", config.extraConfig);
    }

    /**
     * The boot configuration is skipped once applied, so the list is reconciled on every connect instead: a list
     * edited while the charger was offline would otherwise never reach it.
     */
    private void reconcileLocalAuthList(BootConfigRun run) {
        if (!localAuthListSupported) {
            return;
        }
        List<String> tags = localAuthList;
        OcppServerBridgeHandler bridge = serverHandler();
        if (tags.isEmpty() && (bridge == null || !bridge.hasProvisionedLocalAuthList(chargePointId))) {
            return;
        }
        provisionLocalAuthList(tags, run).whenComplete((confirmation, ex) -> {
            if (ex != null && ex.getCause() instanceof CancellationException) {
                logger.debug("Local authorization list for {} left to a newer boot", chargePointId);
            } else if (ex != null) {
                logger.warn("SendLocalList to {} failed: {}", chargePointId, ex.getMessage());
            }
        });
    }

    /** @param run the boot the list is sent for, or null for a changed list, which a newer boot does not withdraw */
    private CompletableFuture<Confirmation> provisionLocalAuthList(List<String> tags, @Nullable BootConfigRun run) {
        OcppServerBridgeHandler bridge = serverHandler();
        int version = bridge == null ? 1 : bridge.localAuthListVersion(chargePointId, tags);
        return send(new GetLocalListVersionRequest(), run, () -> true).thenCompose(current -> {
            boolean installed = bridge != null && bridge.isLocalAuthListInstalled(chargePointId, version);
            // OCPP reports an emptied list as version 0, not the version that emptied it.
            if (current instanceof GetLocalListVersionConfirmation reported
                    && ((installed && Integer.valueOf(version).equals(reported.getListVersion()))
                            || (tags.isEmpty() && Integer.valueOf(0).equals(reported.getListVersion())))) {
                return CompletableFuture.completedFuture(current);
            }
            SendLocalListRequest request = new SendLocalListRequest(version, UpdateType.Full);
            request.setLocalAuthorizationList(authorizationData(tags));
            return send(request, run, () -> true).thenApply(result -> {
                logger.info("Local authorization list sent to {}: version {}, {} tag(s), {}", chargePointId, version,
                        tags.size(), result);
                if (bridge != null && result instanceof SendLocalListConfirmation list
                        && list.getStatus() == UpdateStatus.Accepted) {
                    bridge.localAuthListInstalled(chargePointId, version);
                }
                return result;
            });
        }).toCompletableFuture();
    }

    private static AuthorizationData[] authorizationData(List<String> tags) {
        return tags.stream().map(tag -> {
            AuthorizationData data = new AuthorizationData(tag);
            data.setIdTagInfo(new IdTagInfo(AuthorizationStatus.Accepted));
            return data;
        }).toArray(AuthorizationData[]::new);
    }

    private static List<String> parseTagList(String csv) {
        return java.util.stream.Stream.of(csv.split(",")).map(String::trim).filter(tag -> !tag.isEmpty()).toList();
    }

    private String startingMeasurands(OcppServerConfiguration config, String key) {
        return acceptedMeasurands.getOrDefault(key, config.meterValuesData);
    }

    private void runBootConfigStep(List<BootConfigStep> steps, int index, String fingerprint, BootConfigRun run,
            AtomicBoolean allSucceeded) {
        if (!isCurrent(run)) {
            // A charger that drops the connection on every burst, or boots again out of one that is failing, must not
            // be offered it forever.
            if (!run.session().equals(session) || !allSucceeded.get()) {
                bootConfigAttempts.incrementAndGet();
            }
            logger.debug("Boot config sequence for {} abandoned — a newer session or boot replaced it", chargePointId);
            return;
        }
        if (index >= steps.size()) {
            if (allSucceeded.get()) {
                appliedConfigFingerprint = fingerprint;
                bootConfigAttempts.set(0);
                if (!steps.isEmpty()) {
                    logger.debug("Boot config for {} complete ({} steps)", chargePointId, steps.size());
                }
            } else if (bootConfigAttempts.incrementAndGet() < MAX_BOOT_CONFIG_ATTEMPTS) {
                logger.debug("Boot config for {} did not fully land; will retry on its next boot", chargePointId);
            } else {
                logger.warn(
                        "Boot config for {} did not fully land after {} attempts; giving up until it is "
                                + "reconfigured or reconnects with different settings",
                        chargePointId, MAX_BOOT_CONFIG_ATTEMPTS);
            }
            requestConnectorStatuses();
            return;
        }
        steps.get(index).send().handle((confirmation, ex) -> {
            if (ex instanceof CancellationException) {
                logger.debug("Boot config step {}/{} for {} not finished — a newer boot replaced it", index + 1,
                        steps.size(), chargePointId);
            } else if (ex != null) {
                allSucceeded.set(false);
                logger.warn("Boot config step {}/{} for {} failed: {}", index + 1, steps.size(), chargePointId,
                        ex.getMessage());
            } else if (!isConfigApplied(confirmation)) {
                allSucceeded.set(false);
                logger.warn("Boot config step {}/{} for {} not applied: {}", index + 1, steps.size(), chargePointId,
                        configStatusOf(confirmation));
            }
            return null;
        }).thenRun(() -> runBootConfigStep(steps, index + 1, fingerprint, run, allSucceeded));
    }

    private boolean isConfigApplied(@Nullable Confirmation confirmation) {
        if (confirmation instanceof ChangeConfigurationConfirmation change) {
            ConfigurationStatus status = change.getStatus();
            if (status == ConfigurationStatus.RebootRequired) {
                logger.warn("Boot config for {} accepted but needs a charger reboot to take effect", chargePointId);
            }
            return status == ConfigurationStatus.Accepted || status == ConfigurationStatus.RebootRequired;
        }
        return true;
    }

    private static String configStatusOf(@Nullable Confirmation confirmation) {
        return confirmation instanceof ChangeConfigurationConfirmation change ? String.valueOf(change.getStatus())
                : String.valueOf(confirmation);
    }

    private CompletableFuture<Confirmation> sendConfig(BootConfigRun run, String key, String value) {
        return send(new ChangeConfigurationRequest(key, value), run).toCompletableFuture();
    }

    private CompletableFuture<Confirmation> negotiateMeasurand(BootConfigRun run, String key, String value) {
        CompletableFuture<Confirmation> result = new CompletableFuture<>();
        attemptMeasurand(run, key, value, result);
        return result;
    }

    private void attemptMeasurand(BootConfigRun run, String key, String value, CompletableFuture<Confirmation> result) {
        send(new ChangeConfigurationRequest(key, value), run).whenComplete((confirmation, ex) -> {
            if (ex != null) {
                result.completeExceptionally(ex);
                return;
            }
            if (confirmation instanceof ChangeConfigurationConfirmation change) {
                if (change.getStatus() == ConfigurationStatus.Rejected) {
                    String shorter = Measurands.dropLast(value);
                    if (!shorter.isEmpty() && !shorter.equals(value)) {
                        if (!isCurrent(run)) {
                            // Not a failure: the shorter list was never tried.
                            result.completeExceptionally(
                                    new CancellationException("a newer boot replaced the negotiation"));
                            return;
                        }
                        logger.debug("Charger {} rejected {}={}, retrying with {}", chargePointId, key, value, shorter);
                        attemptMeasurand(run, key, shorter, result);
                        return;
                    }
                } else if (change.getStatus() == ConfigurationStatus.Accepted && isCurrent(run)) {
                    acceptedMeasurands.put(key, value);
                }
            }
            result.complete(confirmation);
        });
    }

    private void touch() {
        if (!operational) {
            UUID currentSession = session;
            if (currentSession != null) {
                scheduler.execute(() -> readyUnlessBooting(currentSession));
            }
        }
        recordActivity();
    }

    /** A message says nothing about a boot that is still to be answered. */
    private void readyUnlessBooting(UUID currentSession) {
        BootConfigRun run;
        synchronized (stateLock) {
            if (awaitingBootAnswer) {
                return;
            }
            run = new BootConfigRun(currentSession, bootConfigGeneration.get());
        }
        becomeReady(currentSession, run);
    }

    private void recordActivity() {
        if (session == null) {
            return;
        }
        if (getThing().getStatus() != ThingStatus.ONLINE) {
            updateStatus(ThingStatus.ONLINE);
        }
        updateState(CHANNEL_LAST_SEEN, new DateTimeType());
        rearmLiveness();
    }

    private void rearmLiveness() {
        synchronized (stateLock) {
            cancel(livenessTask);
            livenessTask = scheduler.schedule(this::onLivenessTimeout, livenessThresholdSeconds(), TimeUnit.SECONDS);
        }
    }

    private long livenessThresholdSeconds() {
        OcppServerBridgeHandler serverHandler = server;
        int serverDefault = serverHandler != null ? serverHandler.getServerConfig().heartbeatInterval : 300;
        return livenessThreshold(heartbeat, capabilities.heartbeatIntervalSeconds(), serverDefault);
    }

    static long livenessThreshold(int heartbeatOverride, OptionalInt reportedHeartbeat, int serverDefault) {
        int negotiated = heartbeatOverride > 0 ? heartbeatOverride : serverDefault;
        int effective = Math.max(negotiated, reportedHeartbeat.orElse(0));
        if (effective <= 0) {
            effective = 300;
        }
        return Math.max(LIVENESS_FLOOR_SECONDS, 2L * effective + 60L);
    }

    private void onLivenessTimeout() {
        UUID localSession = session;
        if (localSession == null) {
            return;
        }
        logger.debug("Charge point {} silent beyond {}s; forcing a reconnect", chargePointId,
                livenessThresholdSeconds());
        OcppServerBridgeHandler serverHandler = server;
        OcppTransport transport = serverHandler != null ? serverHandler.getTransport() : null;
        synchronized (stateLock) {
            if (!localSession.equals(session)) {
                return; // already reconnected on a newer session — leave it live
            }
            session = null;
            operational = false;
        }
        failPendingSends();
        if (transport != null) {
            transport.closeSession(localSession);
        }
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "No messages received (liveness timeout)");
        updateState(CHANNEL_CONNECTED, OnOffType.OFF);
    }

    /** The outlet as it was at the start, so a stop does not follow a Thing that has moved since. */
    private record Route(OcppConnectorHandler connector, int outlet) {
    }

    private static void cancel(@Nullable ScheduledFuture<?> task) {
        if (task != null) {
            task.cancel(false);
        }
    }

    private void setProperty(String name, @Nullable String value) {
        if (value != null && !value.isBlank()) {
            updateProperty(name, value);
        }
    }
}
