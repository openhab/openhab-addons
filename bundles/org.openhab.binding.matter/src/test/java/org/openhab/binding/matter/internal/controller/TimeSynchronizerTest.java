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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigInteger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.openhab.binding.matter.internal.client.MatterRequestException;
import org.openhab.binding.matter.internal.client.dto.Endpoint;
import org.openhab.binding.matter.internal.client.dto.Node;
import org.openhab.binding.matter.internal.client.dto.cluster.ClusterCommand;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.BaseCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.IcdManagementCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster;
import org.openhab.binding.matter.internal.client.dto.ws.EventTriggeredMessage;
import org.openhab.binding.matter.internal.client.dto.ws.Path;
import org.openhab.binding.matter.internal.client.dto.ws.TriggerEvent;
import org.openhab.core.i18n.TimeZoneProvider;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParser;

/**
 * Tests for {@link TimeSynchronizer}
 *
 * @author Florian Hotze - Initial contribution
 */
@NonNullByDefault
public class TimeSynchronizerTest {

    private static final BigInteger NODE_ID = BigInteger.valueOf(42);
    private static final List<String> FULL_SYNC = List.of("setUtcTime", "setTimeZone", "setDstOffset");

    private final MatterControllerClient client = mock(MatterControllerClient.class);
    private final TimeZoneProvider timeZoneProvider = mock(TimeZoneProvider.class);
    private final Clock clock = mock(Clock.class);
    private final List<String> sent = new ArrayList<>();
    private final TimeSynchronizer synchronizer = new TimeSynchronizer(client, timeZoneProvider, clock);
    private Instant now = Instant.parse("2026-01-15T12:00:00Z");
    private Function<String, CompletableFuture<JsonElement>> device = TimeSynchronizerTest::accept;

    @BeforeEach
    public void setUp() {
        when(clock.instant()).thenAnswer(i -> now);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("Europe/Berlin"));
        Answer<CompletableFuture<JsonElement>> answer = i -> {
            String name = i.getArgument(3, ClusterCommand.class).commandName;
            sent.add(name);
            return device.apply(name);
        };
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenAnswer(answer);
        when(client.clusterCommandIfAwake(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenAnswer(answer);
        synchronizer.start(mock(ScheduledExecutorService.class));
    }

    @Test
    public void connectedNodeGetsTimeAndTimeZone() {
        connect(true);

        assertSent(FULL_SYNC);
    }

    @Test
    public void nodeWithoutTimeZoneSupportOnlyGetsTime() {
        connect(false);

        assertSent(List.of("setUtcTime"));
    }

    @Test
    public void dstOffsetIsOnlySentIfRequired() {
        device = command -> CompletableFuture.completedFuture(JsonParser.parseString("{\"dstOffsetRequired\": false}"));
        connect(true);

        assertSent(List.of("setUtcTime", "setTimeZone"));
    }

    @Test
    public void nodeWithoutClusterGetsNothing() {
        synchronizer.nodeConnected(NODE_ID);
        synchronizer.nodeUpdated(node(Map.of()));

        assertSent(List.of());
    }

    @Test
    public void timeZoneIsSentIfDeviceKeepsItsOwnTime() {
        device = command -> "setUtcTime".equals(command) ? fail(2) : accept(command);
        connect(true);

        assertSent(FULL_SYNC);
    }

    @Test
    public void failureIsRetried() {
        device = command -> "setTimeZone".equals(command) ? fail(null) : accept(command);
        connect(true);
        assertSent(List.of("setUtcTime", "setTimeZone"));

        device = TimeSynchronizerTest::accept;
        elapse(Duration.ofMinutes(1));
        assertSent(List.of());
        elapse(Duration.ofMinutes(15));
        assertSent(FULL_SYNC);
    }

    @Test
    public void reconnectOnlySyncsAfterCooldown() {
        connect(true);
        sent.clear();

        reconnect();
        assertSent(List.of());

        now = now.plus(Duration.ofHours(1));
        reconnect();
        assertSent(List.of("setUtcTime"));
    }

    @Test
    public void timeZoneChangeWhileOfflineIsSentOnReconnect() {
        connect(true);
        sent.clear();

        synchronizer.nodeDisconnected(NODE_ID);
        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("Asia/Tokyo"));
        synchronizer.syncDueNodes();
        assertSent(List.of());

        synchronizer.nodeConnected(NODE_ID);
        assertSent(FULL_SYNC);
    }

    @Test
    public void timeZoneChangeIsSentToConnectedNode() {
        connect(true);
        sent.clear();

        when(timeZoneProvider.getTimeZone()).thenReturn(ZoneId.of("Asia/Tokyo"));
        synchronizer.syncDueNodes();

        assertSent(FULL_SYNC);
    }

    @Test
    public void timeIsSentDaily() {
        connect(false);
        sent.clear();

        elapse(Duration.ofHours(23));
        assertSent(List.of());
        elapse(Duration.ofHours(1));
        assertSent(List.of("setUtcTime"));
    }

    @Test
    public void timeIsSentAfterOffsetChange() {
        now = Instant.parse("2026-03-29T00:30:00Z");
        connect(true);
        sent.clear();

        elapse(Duration.ofMinutes(30));
        assertSent(List.of());
        elapse(Duration.ofMinutes(1));
        assertSent(List.of("setUtcTime", "setDstOffset"));
    }

    @Test
    public void lostTimeIsSentAtOnce() {
        connect(false);
        sent.clear();

        looseTime();

        assertSent(List.of("setUtcTime"));
    }

    @Test
    public void timeLostDuringSyncIsSentAfterwards() {
        CompletableFuture<JsonElement> response = new CompletableFuture<>();
        device = command -> response;
        connect(false);
        looseTime();
        assertSent(List.of("setUtcTime"));

        response.complete(JsonNull.INSTANCE);
        synchronizer.syncDueNodes();

        assertSent(List.of("setUtcTime"));
    }

    @Test
    public void nothingIsSentAfterStop() {
        CompletableFuture<JsonElement> response = new CompletableFuture<>();
        device = command -> response;
        connect(true);
        assertSent(List.of("setUtcTime"));

        synchronizer.stop();
        response.complete(JsonNull.INSTANCE);
        synchronizer.syncDueNodes();

        assertSent(List.of());
    }

    @Test
    public void sleepyNodeGetsTimeOnceItIsAwake() {
        CompletableFuture<TimeSynchronizationCluster> read = mockRead();
        connectSleepy();
        assertSent(List.of());

        read.complete(new TimeSynchronizationCluster(NODE_ID, 0));

        assertSent(List.of("setUtcTime"));
    }

    @Test
    public void sleepyNodeCatchesUpOnCheckIn() {
        CompletableFuture<TimeSynchronizationCluster> read = mockRead();
        connectSleepy();
        read.completeExceptionally(new MatterRequestException("timeout", null, false));
        mockRead().complete(new TimeSynchronizationCluster(NODE_ID, 0));
        elapse(Duration.ofMinutes(20));
        assertSent(List.of());

        synchronizer.nodeCheckedIn(NODE_ID);
        assertSent(List.of("setUtcTime"));

        synchronizer.nodeCheckedIn(NODE_ID);
        assertSent(List.of());
    }

    @Test
    public void unchangedTimeZoneIsNotSentAgain() {
        connect(true);
        sent.clear();

        elapse(Duration.ofDays(1));

        assertSent(List.of("setUtcTime"));
    }

    @Test
    public void failedDstOffsetIsRetriedWithoutTimeZone() {
        device = command -> "setDstOffset".equals(command) ? fail(null) : accept(command);
        connect(true);
        assertSent(FULL_SYNC);

        device = TimeSynchronizerTest::accept;
        elapse(Duration.ofMinutes(15));
        assertSent(List.of("setUtcTime", "setDstOffset"));
    }

    @Test
    public void timeZoneIsSentAgainAfterTimeLoss() {
        connect(true);
        sent.clear();

        looseTime();

        assertSent(FULL_SYNC);
    }

    @Test
    public void lateMessagesAfterStopSendNothing() {
        synchronizer.stop();
        connect(true);

        assertSent(List.of());

        synchronizer.start(mock(ScheduledExecutorService.class));
        connect(true);
        assertSent(FULL_SYNC);
    }

    @Test
    public void checkInIsUsedWhileDisconnected() {
        mockRead().complete(new TimeSynchronizationCluster(NODE_ID, 0));
        connectSleepy();
        sent.clear();
        synchronizer.nodeDisconnected(NODE_ID);
        elapse(Duration.ofDays(1));
        assertSent(List.of());

        synchronizer.nodeCheckedIn(NODE_ID);

        assertSent(List.of("setUtcTime"));
    }

    @Test
    public void sleepyNodeOnlyGetsTimeWhileAwake() {
        mockRead().complete(new TimeSynchronizationCluster(NODE_ID, 0));
        connectSleepy();

        verify(client).clusterCommandIfAwake(eq(NODE_ID), eq(0), any(), any());
        verify(client, never()).clusterCommand(any(), any(), any(), any());
    }

    private CompletableFuture<TimeSynchronizationCluster> mockRead() {
        CompletableFuture<TimeSynchronizationCluster> read = new CompletableFuture<>();
        when(client.clusterReadAttributes(eq(TimeSynchronizationCluster.class), eq(NODE_ID), eq(0), any(), any()))
                .thenReturn(read);
        return read;
    }

    private void connect(boolean timeZoneSupport) {
        synchronizer.nodeConnected(NODE_ID);
        synchronizer.nodeUpdated(
                node(Map.of(TimeSynchronizationCluster.CLUSTER_NAME, timeSynchronizationCluster(timeZoneSupport))));
    }

    private void connectSleepy() {
        IcdManagementCluster icdCluster = new IcdManagementCluster(NODE_ID, 0);
        icdCluster.featureMap = new IcdManagementCluster.FeatureMap(true, false, true, false);
        synchronizer.nodeConnected(NODE_ID);
        synchronizer.nodeUpdated(node(Map.of(TimeSynchronizationCluster.CLUSTER_NAME, timeSynchronizationCluster(false),
                IcdManagementCluster.CLUSTER_NAME, icdCluster)));
    }

    private void reconnect() {
        synchronizer.nodeDisconnected(NODE_ID);
        synchronizer.nodeConnected(NODE_ID);
    }

    private void looseTime() {
        Path path = new Path();
        path.nodeId = NODE_ID;
        path.clusterId = TimeSynchronizationCluster.CLUSTER_ID;
        path.eventName = "timeFailure";
        synchronizer.onEvent(new EventTriggeredMessage(path, new TriggerEvent[0]));
    }

    private void elapse(Duration duration) {
        now = now.plus(duration);
        synchronizer.syncDueNodes();
    }

    private void assertSent(List<String> commands) {
        assertEquals(commands, sent);
        sent.clear();
    }

    private static TimeSynchronizationCluster timeSynchronizationCluster(boolean timeZoneSupport) {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        cluster.featureMap = new TimeSynchronizationCluster.FeatureMap(timeZoneSupport, false, false, false);
        return cluster;
    }

    private static Node node(Map<String, BaseCluster> clusters) {
        Node node = new Node();
        node.id = NODE_ID;
        node.rootEndpoint = new Endpoint();
        node.rootEndpoint.number = 0;
        node.rootEndpoint.clusters = new HashMap<>(clusters);
        return node;
    }

    private static CompletableFuture<JsonElement> accept(String command) {
        return CompletableFuture
                .completedFuture("setTimeZone".equals(command) ? JsonParser.parseString("{\"dstOffsetRequired\": true}")
                        : JsonNull.INSTANCE);
    }

    private static CompletableFuture<JsonElement> fail(@Nullable Integer clusterCode) {
        return CompletableFuture.failedFuture(new MatterRequestException("Failure", null, true, clusterCode));
    }
}
