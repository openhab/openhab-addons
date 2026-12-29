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
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.BaseCluster;
import org.openhab.core.i18n.TimeZoneProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides when a single node needs the time, and sends it
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
class NodeTimeSync {

    static final int ROOT_ENDPOINT = 0;

    private static final Duration RESYNC_INTERVAL = Duration.ofDays(1);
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

    NodeTimeSync(BigInteger nodeId, MatterControllerClient client, TimeZoneProvider timeZoneProvider, Clock clock) {
        this.nodeId = nodeId;
        this.client = client;
        this.timeZoneProvider = timeZoneProvider;
        this.clock = clock;
    }

    void connected() {
    }

    void disconnected() {
    }

    /**
     * Determines what the device supports from the clusters of its root endpoint.
     */
    void updated(Map<String, BaseCluster> clusters) {
    }

    /**
     * A device that sleeps for a long time is awake now, so catch up on a synchronization it slept through.
     */
    void checkedIn() {
    }

    /**
     * A device's clock is wrong or lost time, so synchronize now.
     */
    void lostTime() {
    }

    /**
     * Synchronized the time if resynchronization is due. See {@link #RESYNC_INTERVAL}.
     */
    void syncIfDue() {
    }

    void close() {
    }
}
