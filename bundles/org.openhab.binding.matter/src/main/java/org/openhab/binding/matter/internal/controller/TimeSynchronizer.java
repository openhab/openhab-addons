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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.matter.internal.client.dto.Node;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster;
import org.openhab.binding.matter.internal.client.dto.ws.EventTriggeredMessage;
import org.openhab.core.i18n.TimeZoneProvider;

/**
 * Keeps the clock of connected nodes that have the
 * {@link org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster} in sync with openHAB.
 *
 * Nodes get the UTC time, and the openHAB time zone with its daylight saving changes if they support time zones. This
 * happens when they connect, when they report that they lost their time, once a day, after the UTC offset changed, and
 * when the time zone of openHAB changed.
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class TimeSynchronizer {

    private static final int CHECK_SECONDS = 60;
    /**
     * Matter event emitted when a device's clock is wrong or lost time.
     */
    private static final String EVENT_TIME_FAILURE = "timeFailure";

    private final MatterControllerClient client;
    private final TimeZoneProvider timeZoneProvider;
    private final Clock clock;
    private final Map<BigInteger, NodeTimeSync> nodes = new ConcurrentHashMap<>();

    private volatile boolean started;
    private @Nullable ScheduledFuture<?> checkFuture;

    public TimeSynchronizer(MatterControllerClient client, TimeZoneProvider timeZoneProvider, Clock clock) {
        this.client = client;
        this.timeZoneProvider = timeZoneProvider;
        this.clock = clock;
    }

    public synchronized void start(ScheduledExecutorService scheduler) {
        stop();
        started = true;
        checkFuture = scheduler.scheduleAtFixedRate(this::syncDueNodes, CHECK_SECONDS, CHECK_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Stops and forgets all nodes. A running synchronization sends no further commands.
     */
    public synchronized void stop() {
        started = false;
        var checkFuture = this.checkFuture;
        if (checkFuture != null) {
            checkFuture.cancel(true);
            this.checkFuture = null;
        }
        nodes.values().forEach(NodeTimeSync::close);
        nodes.clear();
    }

    public void nodeConnected(BigInteger nodeId) {
        var node = getOrCreateNode(nodeId);
        if (node != null) {
            node.connected();
        }
    }

    public void nodeDisconnected(BigInteger nodeId) {
        executeIfNode(nodeId, NodeTimeSync::disconnected);
    }

    public void nodeRemoved(BigInteger nodeId) {
        NodeTimeSync node;
        synchronized (this) {
            node = nodes.remove(nodeId);
        }
        if (node != null) {
            node.close();
        }
    }

    public void nodeUpdated(Node node) {
        // The data of a bridged endpoint does not have the clusters of the node
        if (node.rootEndpoint.number == NodeTimeSync.ROOT_ENDPOINT) {
            var timeSyncNode = getOrCreateNode(node.id);
            if (timeSyncNode != null) {
                timeSyncNode.updated(node.rootEndpoint.clusters);
            }
        }
    }

    /**
     * To be called when an intermittently connected (sleepy) device checks in.
     */
    public void nodeCheckedIn(BigInteger nodeId) {
        executeIfNode(nodeId, NodeTimeSync::checkedIn);
    }

    /**
     * To be called when a Matter event is triggered.
     * 
     * @see org.openhab.binding.matter.internal.client.MatterClientListener#onEvent(EventTriggeredMessage)
     */
    public void onEvent(EventTriggeredMessage message) {
        if (started && message.path.clusterId == TimeSynchronizationCluster.CLUSTER_ID
                && EVENT_TIME_FAILURE.equals(message.path.eventName)) {
            executeIfNode(message.path.nodeId, NodeTimeSync::lostTime);
        }
    }

    void syncDueNodes() {
        nodes.values().forEach(NodeTimeSync::syncIfDue);
    }

    private @Nullable NodeTimeSync getOrCreateNode(BigInteger nodeId) {
        var node = nodes.get(nodeId);
        if (node == null) {
            synchronized (this) {
                if (!started) {
                    return null;
                }
                node = nodes.computeIfAbsent(nodeId, id -> new NodeTimeSync(id, client, timeZoneProvider, clock));
            }
        }
        return node;
    }

    private void executeIfNode(BigInteger nodeId, Consumer<NodeTimeSync> action) {
        var node = nodes.get(nodeId);
        if (node != null) {
            action.accept(node);
        }
    }
}
