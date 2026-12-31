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
package org.openhab.binding.matter.internal.controller;

import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.matter.internal.client.MatterRequestException;
import org.openhab.binding.matter.internal.client.dto.cluster.ClusterCommand;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.BaseCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.IcdManagementCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.GranularityEnum;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.StatusCodeEnum;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.TimeSourceEnum;
import org.openhab.core.i18n.TimeZoneProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;

/**
 * Decides when a single node needs the time, and sends it.
 *
 * Events only update the state and then call {@link #syncIfDue()}, which starts a synchronization if there is a reason
 * for it and the device is reachable. The device gets the UTC time each time, but the time zone and daylight saving
 * offsets only if they changed.
 *
 * Events arrive on different threads: access the state under the lock, but send commands outside of it.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class NodeTimeSync {

    /**
     * The endpoint that has the
     * {@link org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster}.
     */
    static final int ROOT_ENDPOINT = 0;

    /**
     * Clocks drift, so send the time again after this time.
     */
    private static final Duration RESYNC_INTERVAL = Duration.ofDays(1);
    /**
     * Time to wait before retrying after a failed synchronization.
     */
    private static final Duration RETRY_INTERVAL = Duration.ofMinutes(15);
    /**
     * A reconnect does not mean the device lost its time, so do not send it again each time a connection flaps.
     */
    private static final Duration RECONNECT_COOLDOWN = Duration.ofHours(1);
    /**
     * Sync shortly after an offset change, not on it, so the period that just ended is no longer sent.
     */
    private static final Duration OFFSET_CHANGE_MARGIN = Duration.ofMinutes(1);

    private final Logger logger = LoggerFactory.getLogger(NodeTimeSync.class);
    private final BigInteger nodeId;
    private final MatterControllerClient client;
    private final TimeZoneProvider timeZoneProvider;
    private final Clock clock;

    private volatile boolean closed = false;
    // Device state
    private @Nullable Capabilities capabilities;
    private boolean connected = false;
    // Synchronization state
    private boolean running = false;
    private boolean timeLost = false;
    private Instant nextSync = Instant.MIN;
    /**
     * {@link Instant#MIN} if the last attempt failed
     */
    private Instant lastSync = Instant.MIN;
    /**
     * Time zone of openHAB at the last attempt, also set if that attempt failed.
     */
    private @Nullable ZoneId lastZone;

    // What the device accepted last, null if unknown. Only used by the running synchronization.
    private @Nullable SentTimeZone sentTimeZone;
    private @Nullable SentDstOffset sentDstOffset;

    /**
     * @param timeZone whether the device supports time zones
     * @param dstOffsetListSize how many daylight saving periods the device can store
     * @param sleepy whether the device is intermittently connected (sleepy)
     * @param checksIn whether the device sleeps for a long time, and checks in when it wakes up
     */
    record Capabilities(boolean timeZone, int dstOffsetListSize, boolean sleepy, boolean checksIn) {
    }

    /**
     * A time zone the device accepted.
     *
     * @param dstOffsetRequired false if the device knows the daylight saving changes of the time zone
     */
    private record SentTimeZone(ZoneId zone, ZoneOffset standardOffset, boolean dstOffsetRequired) {
    }

    /**
     * Daylight saving offsets the device accepted.
     *
     * @param nextChange the next offset change at the time of sending, null if the time zone has none
     */
    private record SentDstOffset(@Nullable Instant nextChange) {
    }

    NodeTimeSync(BigInteger nodeId, MatterControllerClient client, TimeZoneProvider timeZoneProvider, Clock clock) {
        this.nodeId = nodeId;
        this.client = client;
        this.timeZoneProvider = timeZoneProvider;
        this.clock = clock;
    }

    /**
     * The device is reachable now. Synchronizes unless that happened within {@link #RECONNECT_COOLDOWN}.
     */
    void connected() {
        synchronized (this) {
            connected = true;
        }
        syncAgainAfter(RECONNECT_COOLDOWN);
        syncIfDue();
    }

    /**
     * The device is not reachable anymore. Nothing is sent until it connects again or checks in.
     */
    synchronized void disconnected() {
        connected = false;
    }

    /**
     * Determines what the device supports from the clusters of its root endpoint.
     *
     * @param clusters clusters of the root endpoint by their name
     */
    void updated(Map<String, BaseCluster> clusters) {
        synchronized (this) {
            capabilities = capabilitiesOf(clusters);
        }
        syncAgainAfter(RECONNECT_COOLDOWN);
        syncIfDue();
    }

    /**
     * A device that sleeps for a long time is awake now, so catch up on a synchronization it slept through.
     */
    void checkedIn() {
        syncAgainAfter(RESYNC_INTERVAL);
        // The device can be asleep again by the time it is connected
        syncIfDue(true);
    }

    /**
     * A device's clock is wrong or lost time, so synchronize now. Includes the time zone, as the device may have lost
     * that as well.
     */
    void lostTime() {
        synchronized (this) {
            timeLost = true;
        }
        syncIfDue();
    }

    /**
     * Synchronizes the time if there is a reason for it, and the device is reachable. Called after each event, and
     * periodically to notice when the next synchronization is due or the time zone of openHAB changed.
     */
    void syncIfDue() {
        syncIfDue(false);
    }

    /**
     * Makes the next synchronization due now if the last successful one is at least the given time ago.
     */
    private synchronized void syncAgainAfter(Duration age) {
        if (!clock.instant().isBefore(lastSync.plus(age))) {
            nextSync = Instant.MIN;
        }
    }

    /**
     * @param awake whether the device is known to be reachable, even if it is not connected
     * @see #syncIfDue()
     */
    private void syncIfDue(boolean awake) {
        ZoneId zone = timeZoneProvider.getTimeZone();
        Capabilities capabilities;
        synchronized (this) {
            capabilities = this.capabilities;
            boolean due = timeLost || !clock.instant().isBefore(nextSync) || !zone.equals(lastZone);
            boolean reachable = connected || awake;
            if (!due || !reachable || running || closed || capabilities == null) {
                return;
            }
            running = true;
            lastZone = zone;
            if (timeLost) {
                timeLost = false;
                sentTimeZone = null;
            }
        }
        CompletableFuture.completedFuture(capabilities) //
                .thenCompose(c -> send(c, zone)) //
                .whenComplete((v, e) -> finished(capabilities, zone, e));
    }

    private synchronized void finished(Capabilities capabilities, ZoneId zone, @Nullable Throwable e) {
        Instant now = clock.instant();
        running = false;
        if (e == null) {
            logger.debug("Synchronized time of node {}", nodeId);
            lastSync = now;
            nextSync = nextSync(zone, now);
        } else {
            logger.debug("Could not synchronize time of node {}", nodeId, e);
            lastSync = Instant.MIN;
            // More requests would only pile up until such a device checks in
            nextSync = now.plus(capabilities.checksIn ? RESYNC_INTERVAL : RETRY_INTERVAL);
        }
    }

    private static Instant nextSync(ZoneId zone, Instant now) {
        Instant resync = now.plus(RESYNC_INTERVAL);
        ZoneOffsetTransition next = zone.getRules().nextTransition(now);
        if (next == null) {
            return resync;
        }
        Instant afterChange = next.getInstant().plus(OFFSET_CHANGE_MARGIN);
        return afterChange.isBefore(resync) ? afterChange : resync;
    }

    /**
     * The device was removed or the controller stopped. A running synchronization sends no further commands.
     */
    void close() {
        closed = true;
    }

    private CompletableFuture<JsonElement> send(Capabilities capabilities, ZoneId zone) {
        CompletableFuture<JsonElement> time = capabilities.sleepy ? awaitAwake().thenCompose(v -> sendTime(true))
                : sendTime(false);
        return capabilities.timeZone ? time.thenCompose(v -> sendTimeZone(zone, capabilities.dstOffsetListSize)) : time;
    }

    /**
     * matter.js holds requests to a sleeping device until it wakes up, by which time a timestamp taken now would be
     * outdated. Wait for the device to answer a read first.
     */
    private CompletableFuture<TimeSynchronizationCluster> awaitAwake() {
        return client.clusterReadAttributes(TimeSynchronizationCluster.class, nodeId, ROOT_ENDPOINT,
                TimeSynchronizationCluster.CLUSTER_NAME, List.of(TimeSynchronizationCluster.ATTRIBUTE_GRANULARITY));
    }

    /**
     * Sends the current time.
     *
     * @param onlyIfAwake fail if the device is asleep, instead of delivering an outdated time when it wakes up
     */
    private CompletableFuture<JsonElement> sendTime(boolean onlyIfAwake) {
        ClusterCommand command = TimeSynchronizationCluster.setUtcTime(TimeZoneData.toEpochUs(clock.instant()),
                GranularityEnum.MILLISECONDS_GRANULARITY, TimeSourceEnum.ADMIN);
        return sendCommand(command, onlyIfAwake).exceptionallyCompose(e -> {
            // The device has a time source it prefers, but it can still need the time zone
            if (isTimeNotAccepted(e)) {
                logger.debug("Node {} keeps its own time", nodeId);
                return CompletableFuture.completedFuture(JsonNull.INSTANCE);
            }
            return CompletableFuture.failedFuture(e);
        });
    }

    /**
     * Sends the time zone if the device does not have it yet, and then the daylight saving offsets. An unchanged time
     * zone is not sent again, as that clears the daylight saving offsets of devices without a time zone database.
     */
    private CompletableFuture<JsonElement> sendTimeZone(ZoneId zone, int dstOffsetListSize) {
        Instant now = clock.instant();
        ZoneOffset standardOffset = zone.getRules().getStandardOffset(now);
        SentTimeZone sent = sentTimeZone;
        if (sent != null && sent.zone.equals(zone) && sent.standardOffset.equals(standardOffset)) {
            return sendDstOffset(sent, dstOffsetListSize);
        }
        // Unknown until the device answers, as it can apply the time zone without the answer reaching us
        sentTimeZone = null;
        ClusterCommand command = TimeSynchronizationCluster.setTimeZone(TimeZoneData.timeZones(zone, now));
        return sendCommand(command, false).thenCompose(response -> {
            boolean dstOffsetRequired = response.getAsJsonObject().get("dstOffsetRequired").getAsBoolean();
            SentTimeZone accepted = new SentTimeZone(zone, standardOffset, dstOffsetRequired);
            sentTimeZone = accepted;
            sentDstOffset = null;
            return sendDstOffset(accepted, dstOffsetListSize);
        });
    }

    /**
     * Sends the daylight saving offsets if the device needs them. Devices only store a few periods, so the next ones
     * are sent after each offset change.
     */
    private CompletableFuture<JsonElement> sendDstOffset(SentTimeZone timeZone, int dstOffsetListSize) {
        Instant now = clock.instant();
        ZoneOffsetTransition next = timeZone.zone.getRules().nextTransition(now);
        SentDstOffset current = new SentDstOffset(next == null ? null : next.getInstant());
        if (!timeZone.dstOffsetRequired || current.equals(sentDstOffset)) {
            return CompletableFuture.completedFuture(JsonNull.INSTANCE);
        }
        ClusterCommand command = TimeSynchronizationCluster
                .setDstOffset(TimeZoneData.dstOffsets(timeZone.zone, now, dstOffsetListSize));
        return sendCommand(command, false).thenApply(response -> {
            sentDstOffset = current;
            return response;
        });
    }

    private CompletableFuture<JsonElement> sendCommand(ClusterCommand command, boolean onlyIfAwake) {
        if (closed) {
            return CompletableFuture.failedFuture(new CancellationException("Node is no longer synchronized"));
        }
        return onlyIfAwake
                ? client.clusterCommandIfAwake(nodeId, ROOT_ENDPOINT, TimeSynchronizationCluster.CLUSTER_NAME, command)
                : client.clusterCommand(nodeId, ROOT_ENDPOINT, TimeSynchronizationCluster.CLUSTER_NAME, command);
    }

    private static boolean isTimeNotAccepted(Throwable e) {
        Throwable cause = e instanceof CompletionException ? e.getCause() : e;
        return cause instanceof MatterRequestException requestException
                && StatusCodeEnum.TIME_NOT_ACCEPTED.getValue().equals(requestException.getClusterCode());
    }

    private static @Nullable Capabilities capabilitiesOf(Map<String, BaseCluster> clusters) {
        if (!(clusters.get(TimeSynchronizationCluster.CLUSTER_NAME) instanceof TimeSynchronizationCluster time)) {
            return null;
        }
        TimeSynchronizationCluster.FeatureMap features = time.featureMap;
        boolean timeZone = features != null && features.timeZone;
        boolean sleepy = false;
        boolean checksIn = false;
        if (clusters.get(IcdManagementCluster.CLUSTER_NAME) instanceof IcdManagementCluster icd) {
            sleepy = true;
            IcdManagementCluster.FeatureMap icdFeatures = icd.featureMap;
            checksIn = icdFeatures != null && icdFeatures.longIdleTimeSupport;
        }
        return new Capabilities(timeZone, listSize(time.dstOffsetListMaxSize), sleepy, checksIn);
    }

    /**
     * The specification guarantees space for one entry, so use that if the device does not report a size.
     */
    private static int listSize(@Nullable Integer reported) {
        return reported == null ? 1 : Math.max(1, reported);
    }
}
