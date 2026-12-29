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
import java.util.concurrent.ScheduledExecutorService;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.matter.internal.client.dto.Node;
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

    /**
     * Matter event emitted when a device's clock is wrong or lost.
     */
    private static final String EVENT_TIME_FAILURE = "timeFailure";

    private final MatterControllerClient client;
    private final TimeZoneProvider timeZoneProvider;
    private final Clock clock;
    private volatile boolean started;

    public TimeSynchronizer(MatterControllerClient client, TimeZoneProvider timeZoneProvider, Clock clock) {
        this.client = client;
        this.timeZoneProvider = timeZoneProvider;
        this.clock = clock;
    }

    public synchronized void start(ScheduledExecutorService scheduler) {
    }

    /**
     * Stops and forgets all nodes. A running synchronization sends no further commands.
     */
    public synchronized void stop() {
    }

    public void nodeConnected(BigInteger nodeId) {
    }

    public void nodeDisconnected(BigInteger nodeId) {
    }

    public void nodeRemoved(BigInteger nodeId) {
    }

    public void nodeUpdated(Node node) {
    }

    /**
     * To be called when an intermittently connected (sleepy) device checks in.
     */
    public void nodeCheckedIn(BigInteger nodeId) {
    }

    /**
     * To be called when a Matter event is triggered.
     * 
     * @see org.openhab.binding.matter.internal.client.MatterClientListener#onEvent(EventTriggeredMessage)
     */
    public void onEvent(EventTriggeredMessage message) {
    }
}
