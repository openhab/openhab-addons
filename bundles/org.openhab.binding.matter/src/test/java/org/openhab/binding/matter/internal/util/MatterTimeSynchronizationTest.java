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
package org.openhab.binding.matter.internal.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.matter.internal.client.MatterRequestException;
import org.openhab.binding.matter.internal.client.dto.cluster.ClusterCommand;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.DSTOffsetStruct;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.FeatureMap;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.GranularityEnum;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.TimeZoneStruct;
import org.openhab.binding.matter.internal.controller.MatterControllerClient;
import org.openhab.binding.matter.internal.util.MatterTimeSynchronization.Capabilities;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Tests the Time Synchronization capability handling, command sequence, conversions, and live diagnostics.
 *
 * @author Maciej Pham - Initial contribution
 */
@NonNullByDefault
public class MatterTimeSynchronizationTest {
    private static final BigInteger NODE_ID = BigInteger.valueOf(42);
    private static final long DEADLINE_SECONDS = 5;
    private static final String MATTER_EPOCH_UNIX_MICROS = "946684800000000";

    private final MatterControllerClient client = mock(MatterControllerClient.class);

    @Test
    public void syncSendsStandardOffsetAndDaylightSavingsThenUtc() throws Exception {
        Instant offsetInstant = Instant.parse("2026-07-02T11:30:00Z");
        Instant utcInstant = Instant.parse("2026-07-02T11:30:05.123456789Z");
        Clock clock = new AdvancingClock(offsetInstant, utcInstant);
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE));

        MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"), clock,
                timeZoneCapabilities(), deadline());

        List<ClusterCommand> sent = capturedCommands(3);
        assertEquals(List.of("setTimeZone", "setDstOffset", "setUtcTime"),
                sent.stream().map(command -> command.commandName).toList());
        TimeZoneStruct timeZone = firstTimeZone(sent.get(0));
        assertEquals(3600, timeZone.offset);
        assertEquals(new BigInteger(MATTER_EPOCH_UNIX_MICROS), timeZone.validAt);
        assertEquals("Europe/Amsterdam", timeZone.name);
        DSTOffsetStruct dstOffset = firstDstOffset(sent.get(1));
        assertEquals(3600, dstOffset.offset);
        assertEquals(new BigInteger(MATTER_EPOCH_UNIX_MICROS), dstOffset.validStarting);
        assertNull(dstOffset.validUntil);
        assertEquals(BigInteger.valueOf(utcInstant.getEpochSecond()).multiply(BigInteger.valueOf(1_000_000))
                .add(BigInteger.valueOf(123456)), sent.get(2).args.get("utcTime"));
        assertEquals(GranularityEnum.SECONDS_GRANULARITY, sent.get(2).args.get("granularity"));
        assertFalse(sent.get(2).args.containsKey("timeSource"));
    }

    @Test
    public void syncPreservesDeviceManagedDstSchedule() throws Exception {
        JsonObject response = new JsonObject();
        response.addProperty("dstOffsetRequired", false);
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(CompletableFuture.completedFuture(response))
                .thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE));

        MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), timeZoneCapabilities(), deadline());

        assertEquals(List.of("setTimeZone", "setUtcTime"),
                capturedCommands(2).stream().map(command -> command.commandName).toList());
    }

    @Test
    public void syncInWinterUsesStandardOffsetAndZeroDaylightSavings() throws Exception {
        Clock clock = Clock.fixed(Instant.parse("2026-11-02T11:30:00Z"), ZoneOffset.UTC);
        JsonObject response = new JsonObject();
        response.addProperty("dstOffsetRequired", true);
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(CompletableFuture.completedFuture(response))
                .thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE));

        MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"), clock,
                timeZoneCapabilities(), deadline());

        List<ClusterCommand> sent = capturedCommands(3);
        assertEquals(3600, firstTimeZone(sent.get(0)).offset);
        assertEquals(0, firstDstOffset(sent.get(1)).offset);
    }

    @Test
    public void syncWithoutTimeZoneSendsOnlyUtc() throws Exception {
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE));

        MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), utcOnlyCapabilities(), deadline());

        List<ClusterCommand> sent = capturedCommands(1);
        assertEquals("setUtcTime", sent.get(0).commandName);
    }

    @Test
    public void failedFirstCommandPreventsLaterCommands() {
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(CompletableFuture.failedFuture(new MatterRequestException("rejected", null, true)));

        assertThrows(ExecutionException.class,
                () -> MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                        Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), timeZoneCapabilities(),
                        deadline()));

        capturedCommands(1);
    }

    @Test
    public void failedSecondCommandPreventsUtc() {
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE))
                .thenReturn(CompletableFuture.failedFuture(new MatterRequestException("rejected", null, true)));

        assertThrows(ExecutionException.class,
                () -> MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                        Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), timeZoneCapabilities(),
                        deadline()));

        assertEquals(List.of("setTimeZone", "setDstOffset"),
                capturedCommands(2).stream().map(command -> command.commandName).toList());
    }

    @Test
    public void timeoutPreventsLaterCommands() {
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(new CompletableFuture<>());

        assertThrows(TimeoutException.class,
                () -> MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                        Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), timeZoneCapabilities(), 1L,
                        timeSource(0, 0, 0)));

        capturedCommands(1);
    }

    @Test
    public void completionAfterDeadlinePreventsLaterCommands() {
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE));

        assertThrows(TimeoutException.class,
                () -> MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                        Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), timeZoneCapabilities(),
                        100L, timeSource(0, 0, 0, 101)));

        capturedCommands(1);
    }

    @Test
    public void completionAfterDeadlineFailsFinalUtcCommand() {
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE));

        assertThrows(TimeoutException.class,
                () -> MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                        Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), utcOnlyCapabilities(), 100L,
                        timeSource(0, 0, 0, 101)));

        capturedCommands(1);
    }

    @Test
    public void preInterruptedCallDispatchesNothing() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class,
                    () -> MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                            Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), timeZoneCapabilities(),
                            deadline()));
        } finally {
            Thread.interrupted();
        }

        verifyNoInteractions(client);
    }

    @Test
    public void interruptionBetweenCompletedStagesPreventsLaterCommands() {
        when(client.clusterCommand(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME), any()))
                .thenAnswer(invocation -> {
                    Thread.currentThread().interrupt();
                    return CompletableFuture.completedFuture(JsonNull.INSTANCE);
                });
        try {
            assertThrows(InterruptedException.class,
                    () -> MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                            Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), timeZoneCapabilities(),
                            deadline()));
        } finally {
            Thread.interrupted();
        }

        capturedCommands(1);
    }

    @Test
    public void unacceptedUtcCommandIsAnErrorAndSendsNothing() {
        Capabilities capabilities = new Capabilities(false, false, false, Set.of());

        assertThrows(ExecutionException.class,
                () -> MatterTimeSynchronization.synchronize(client, NODE_ID, ZoneId.of("Europe/Amsterdam"),
                        Clock.fixed(Instant.parse("2026-07-02T11:30:00Z"), ZoneOffset.UTC), capabilities, deadline()));

        verifyNoInteractions(client);
    }

    @Test
    public void capabilitiesUseFeatureAndAcceptedCommandMetadata() {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        cluster.featureMap = new FeatureMap(true, false, false, false);
        cluster.acceptedCommandList = List.of(0L, 2L, 4L);
        cluster.attributeList = List.of(0L, 1L, 2L, 5L);

        Capabilities capabilities = MatterTimeSynchronization.capabilities(cluster);

        assertTrue(capabilities.canSetUtcTime());
        assertTrue(capabilities.canSetTimeZone());
        assertEquals(Boolean.TRUE, capabilities.timeZoneFeature());
        assertEquals(Boolean.TRUE, capabilities.attributeSupport(2));
        assertEquals(Boolean.FALSE, capabilities.attributeSupport(7));
    }

    @Test
    public void capabilitiesRequireBothTimeZoneCommands() {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        cluster.featureMap = new FeatureMap(true, false, false, false);
        cluster.acceptedCommandList = List.of(0L, 2L);

        assertFalse(MatterTimeSynchronization.capabilities(cluster).canSetTimeZone());
    }

    @Test
    public void capabilitiesRejectMissingUtcCommand() {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        cluster.acceptedCommandList = List.of(2L, 4L);

        assertFalse(MatterTimeSynchronization.capabilities(cluster).canSetUtcTime());
    }

    @Test
    public void missingCapabilityDataIsUnknownNotUnsupported() {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);

        Capabilities capabilities = MatterTimeSynchronization.capabilities(cluster);

        assertTrue(capabilities.canSetUtcTime());
        assertFalse(capabilities.canSetTimeZone());
        assertNull(capabilities.timeZoneFeature());
        assertNull(capabilities.attributeSupport(2));
    }

    @Test
    public void capabilitiesLoadCachedClusterWhenNodeDataIsMissing() throws Exception {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        cluster.featureMap = new FeatureMap(true, false, false, false);
        cluster.acceptedCommandList = List.of(0L, 2L, 4L);
        when(client.readCluster(eq(TimeSynchronizationCluster.class), eq(NODE_ID), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_ID))).thenReturn(CompletableFuture.completedFuture(cluster));

        Capabilities capabilities = MatterTimeSynchronization.capabilities(client, NODE_ID, null, deadline());

        assertTrue(capabilities.canSetTimeZone());
        verify(client).readCluster(TimeSynchronizationCluster.class, NODE_ID, 0, TimeSynchronizationCluster.CLUSTER_ID);
    }

    @Test
    public void capabilityRetrievalAfterDeadlineFails() {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        when(client.readCluster(eq(TimeSynchronizationCluster.class), eq(NODE_ID), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_ID))).thenReturn(CompletableFuture.completedFuture(cluster));

        assertThrows(TimeoutException.class,
                () -> MatterTimeSynchronization.capabilities(client, NODE_ID, null, 100L, timeSource(0, 0, 101)));
    }

    @Test
    public void cachedCapabilitiesDoNotReadTheClusterAgain() throws Exception {
        Capabilities capabilities = MatterTimeSynchronization.capabilities(client, NODE_ID,
                clusterWithAttributes(0L, 1L, 2L, 5L, 6L, 7L), deadline());

        assertTrue(capabilities.canSetUtcTime());
        verifyNoInteractions(client);
    }

    @Test
    public void readUsesOneLiveBatchOfSupportedAttributesAndPreservesNulls() throws Exception {
        JsonObject values = new JsonObject();
        values.add("utcTime", JsonNull.INSTANCE);
        values.addProperty("granularity", 4);
        values.addProperty("timeSource", 2);
        values.add("timeZone", new JsonArray());
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList())).thenReturn(CompletableFuture.completedFuture(readResponse(values, null)));

        JsonObject diagnostics = MatterTimeSynchronization.readTimeSynchronizationData(client, NODE_ID,
                MatterTimeSynchronization.capabilities(clusterWithAttributes(0L, 1L, 2L, 5L, 6L)), deadline());

        assertEquals(List.of("utcTime", "granularity", "timeSource", "timeZone", "dstOffset"),
                capturedAttributeNames());
        verify(client, times(1)).clusterReadAttributesWithStatus(eq(NODE_ID), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_NAME), anyList());
        JsonObject attributes = diagnostics.getAsJsonObject("attributes");
        assertTrue(attributes.has("utcTime"));
        assertTrue(attributes.get("utcTime").isJsonNull());
        assertEquals(4, attributes.get("granularity").getAsInt());
        assertEquals(List.of("dstOffset"), strings(diagnostics.getAsJsonArray("notReported")));
        assertEquals(List.of("localTime"), strings(diagnostics.getAsJsonArray("unsupported")));
        assertFalse(diagnostics.has("unknown"));
        assertFalse(diagnostics.has("nodeId"));
        assertFalse(diagnostics.has("endpointId"));
        assertFalse(diagnostics.has("name"));
    }

    @Test
    public void readReportsPerPathStatusSeparatelyFromOmission() throws Exception {
        JsonObject values = new JsonObject();
        values.add("utcTime", JsonNull.INSTANCE);
        values.addProperty("granularity", 4);
        values.add("timeZone", new JsonArray());
        JsonObject statuses = new JsonObject();
        JsonObject timeSourceStatus = new JsonObject();
        timeSourceStatus.addProperty("status", 134);
        statuses.add("timeSource", timeSourceStatus);
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList())).thenReturn(CompletableFuture.completedFuture(readResponse(values, statuses)));

        JsonObject diagnostics = MatterTimeSynchronization.readTimeSynchronizationData(client, NODE_ID,
                MatterTimeSynchronization.capabilities(clusterWithAttributes(0L, 1L, 2L, 5L, 6L)), deadline());

        assertEquals(134,
                diagnostics.getAsJsonObject("statuses").getAsJsonObject("timeSource").get("status").getAsInt());
        assertFalse(diagnostics.getAsJsonObject("attributes").has("timeSource"));
        assertEquals(List.of("dstOffset"), strings(diagnostics.getAsJsonArray("notReported")));
        assertFalse(diagnostics.getAsJsonArray("notReported").toString().contains("timeSource"));
    }

    @Test
    public void readCompletionAfterDeadlineFails() {
        JsonObject values = new JsonObject();
        values.add("utcTime", JsonNull.INSTANCE);
        values.addProperty("granularity", 4);
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList())).thenReturn(CompletableFuture.completedFuture(readResponse(values, null)));

        assertThrows(TimeoutException.class,
                () -> MatterTimeSynchronization.readTimeSynchronizationData(client, NODE_ID,
                        MatterTimeSynchronization.capabilities(clusterWithAttributes(0L, 1L)), 100L,
                        timeSource(0, 0, 101)));
    }

    @Test
    public void readWithoutAttributeListRequestsOnlyMandatoryAttributes() throws Exception {
        JsonObject values = new JsonObject();
        values.add("utcTime", JsonNull.INSTANCE);
        values.addProperty("granularity", 4);
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList())).thenReturn(CompletableFuture.completedFuture(readResponse(values, null)));

        JsonObject diagnostics = MatterTimeSynchronization.readTimeSynchronizationData(client, NODE_ID,
                MatterTimeSynchronization.capabilities(new TimeSynchronizationCluster(NODE_ID, 0)), deadline());

        assertEquals(List.of("utcTime", "granularity"), capturedAttributeNames());
        assertEquals(List.of("timeSource", "timeZone", "dstOffset", "localTime"),
                strings(diagnostics.getAsJsonArray("unknown")));
        assertFalse(diagnostics.has("unsupported"));
        assertFalse(diagnostics.has("notReported"));
    }

    @Test
    public void readDoesNotRetryWhenTimeSourceIsUnsupported() throws Exception {
        JsonObject values = new JsonObject();
        values.add("utcTime", JsonNull.INSTANCE);
        values.addProperty("granularity", 4);
        values.add("timeZone", new JsonArray());
        values.add("dstOffset", new JsonArray());
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList())).thenReturn(CompletableFuture.completedFuture(readResponse(values, null)));

        JsonObject diagnostics = MatterTimeSynchronization.readTimeSynchronizationData(client, NODE_ID,
                MatterTimeSynchronization.capabilities(clusterWithAttributes(0L, 1L, 5L, 6L, 7L)), deadline());

        assertEquals(List.of("utcTime", "granularity", "timeZone", "dstOffset", "localTime"), capturedAttributeNames());
        verify(client, times(1)).clusterReadAttributesWithStatus(eq(NODE_ID), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_NAME), anyList());
        assertEquals(List.of("timeSource"), strings(diagnostics.getAsJsonArray("unsupported")));
        assertFalse(diagnostics.toString().contains("Note"));
    }

    @Test
    public void readFailureIsNotReturnedAsDiagnostics() {
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList()))
                .thenReturn(CompletableFuture.failedFuture(new MatterRequestException("read failed", null, true)));

        assertThrows(ExecutionException.class, () -> MatterTimeSynchronization.readTimeSynchronizationData(client,
                NODE_ID, MatterTimeSynchronization.capabilities(clusterWithAttributes(0L, 1L)), deadline()));
    }

    @Test
    public void readRejectsNonObjectResponse() {
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList())).thenReturn(CompletableFuture.completedFuture(JsonNull.INSTANCE));

        assertThrows(JsonParseException.class, () -> MatterTimeSynchronization.readTimeSynchronizationData(client,
                NODE_ID, MatterTimeSynchronization.capabilities(clusterWithAttributes(0L, 1L)), deadline()));
    }

    @Test
    public void readFallsBackToMandatoryAttributesForEmptyAttributeList() throws Exception {
        JsonObject values = new JsonObject();
        values.addProperty("utcTime", 946684800000000L);
        values.addProperty("granularity", 2);
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList())).thenReturn(CompletableFuture.completedFuture(readResponse(values, null)));

        JsonObject diagnostics = MatterTimeSynchronization.readTimeSynchronizationData(client, NODE_ID,
                MatterTimeSynchronization.capabilities(clusterWithAttributes()), deadline());

        assertEquals(List.of("utcTime", "granularity"), capturedAttributeNames());
        assertEquals("2000-01-01 00:00:00.000 UTC",
                MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS).get("utcDate"));
        assertEquals(List.of("timeSource", "timeZone", "dstOffset", "localTime"),
                strings(diagnostics.getAsJsonArray("unknown")));
    }

    @Test
    public void readChecksDeadlineBeforeEmptyAttributeListFallback() {
        assertThrows(TimeoutException.class, () -> MatterTimeSynchronization.readTimeSynchronizationData(client,
                NODE_ID, MatterTimeSynchronization.capabilities(clusterWithAttributes()), 10L, () -> 10L));
        verify(client, never()).clusterReadAttributesWithStatus(any(), any(), any(), anyList());
    }

    @Test
    public void epochMicrosUsesUnixMicrosecondsConfirmedByMatterCodec() {
        // matter.js TlvEpochUs converts wire (Matter 2000 epoch) values to UNIX epoch microseconds before delivery,
        // so 946684800000000 is exactly 2000-01-01T00:00:00Z and not a Matter-epoch zero value.
        assertEquals(Instant.parse("2000-01-01T00:00:00Z"),
                MatterTimeSynchronization.epochMicrosToInstant(new BigInteger(MATTER_EPOCH_UNIX_MICROS)).orElseThrow());

        Instant subsecond = MatterTimeSynchronization.epochMicrosToInstant(new BigInteger("946684800123456"))
                .orElseThrow();
        assertEquals(Instant.parse("2000-01-01T00:00:00.123456Z"), subsecond);
        assertEquals(123456000, subsecond.getNano());

        assertTrue(MatterTimeSynchronization.epochMicrosToInstant(BigInteger.valueOf(-1)).isEmpty());
        BigInteger beyondInstantMax = BigInteger.valueOf(Instant.MAX.getEpochSecond() + 1)
                .multiply(BigInteger.TEN.pow(6));
        assertTrue(MatterTimeSynchronization.epochMicrosToInstant(beyondInstantMax).isEmpty());
    }

    @Test
    public void formatOffsetSecondsKeepsSignAndFractionalHours() {
        assertEquals("+05:30", MatterTimeSynchronization.formatOffsetSeconds(19_800));
        assertEquals("-03:30", MatterTimeSynchronization.formatOffsetSeconds(-12_600));
        assertEquals("+00:00", MatterTimeSynchronization.formatOffsetSeconds(0));
        assertEquals("+01:00", MatterTimeSynchronization.formatOffsetSeconds(3_600));
        assertEquals("+05:30:45", MatterTimeSynchronization.formatOffsetSeconds(19_845));
        assertEquals("-00:00:45", MatterTimeSynchronization.formatOffsetSeconds(-45));
    }

    @Test
    public void readableValuesRendersUtcInstantAndLocalWallTimeDifferently() {
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{
                  "utcTime":946684800000000,
                  "granularity":4,
                  "timeZone":[{"offset":19800,"validAt":0,"name":"Asia/Kolkata"}],
                  "dstOffset":[{"offset":0,"validStarting":0,"validUntil":null}],
                  "localTime":946704600000000
                }}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        String utcDate = (String) values.get("utcDate");
        String localDate = (String) values.get("localDate");
        assertEquals("2000-01-01 00:00:00.000 UTC", utcDate);
        // The device local time is a wall clock, so neither the value nor its label is a UTC instant.
        assertTrue(localDate.contains("2000-01-01 05:30:00"), localDate);
        assertTrue(localDate.contains("local-wall-time-zone"), localDate);
        assertTrue(localDate.contains("Asia/Kolkata"), localDate);
        assertFalse(localDate.contains(" UTC"), localDate);
        assertEquals("Asia/Kolkata (UTC+05:30)", values.get("timeZone"));
        assertTrue(((String) values.get("daylightSaving")).contains("+00:00"));
        assertTrue(((String) values.get("daylightSaving")).contains("dst-inactive"));
    }

    @Test
    public void readableValuesKeepsNegativeOffsetsAndLabelsDaylightSavingIndependently() {
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{
                  "utcTime":946684800000000,
                  "granularity":4,
                  "timeZone":[{"offset":-12600,"validAt":0,"name":"America/St_Johns"}],
                  "dstOffset":[{"offset":5400,"validStarting":0,"validUntil":null}],
                  "localTime":946677600000000
                }}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        assertEquals("America/St_Johns (UTC-03:30)", values.get("timeZone"));
        assertTrue(((String) values.get("localDate")).contains("America/St_Johns (UTC-02:00)"),
                (String) values.get("localDate"));
        String daylightSaving = (String) values.get("daylightSaving");
        assertTrue(daylightSaving.contains("dst-active"), daylightSaving);
        assertTrue(daylightSaving.contains("+01:30"), daylightSaving);
    }

    @Test
    public void readableValuesDistinguishesReportedNullMissingUnsupportedUnknownAndError() {
        String reportedNull = utcText("{\"utcTime\":null}");
        String notReported = utcText("{}", "\"notReported\":[\"utcTime\"]");
        String unsupported = utcText("{}", "\"unsupported\":[\"utcTime\"]");
        String unknown = utcText("{}", "\"unknown\":[\"utcTime\"]");
        String failed = utcText("{}", "\"statuses\":{\"utcTime\":{\"status\":134}}");

        assertEquals(Set.of(reportedNull, notReported, unsupported, unknown, failed).size(), 5,
                "each missing state must remain distinct");
        assertTrue(reportedNull.contains("reported-null"), reportedNull);
        assertTrue(notReported.contains("not-reported"), notReported);
        assertTrue(unsupported.contains("unsupported"), unsupported);
        assertTrue(unknown.contains("unknown"), unknown);
        assertTrue(failed.contains("read-failed") && failed.contains("134"), failed);
    }

    @Test
    public void readableValuesDoesNotInventTimesForMalformedOrOutOfRangeValues() {
        for (String attribute : List.of("\"utcTime\":\"not-a-number\"", "\"utcTime\":-1",
                "\"utcTime\":\"99999999999999999999999999\"")) {
            JsonObject diagnostics = JsonParser.parseString("{\"attributes\":{" + attribute + "}}").getAsJsonObject();
            JsonObject before = diagnostics.deepCopy();

            Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

            String utcDate = (String) values.get("utcDate");
            assertTrue(utcDate.contains("invalid-timestamp"), attribute + " -> " + utcDate);
            assertFalse(utcDate.contains("20"), attribute + " must not invent a date");
            assertEquals(before, diagnostics, "readable derivation must not alter the raw sample");
        }
    }

    @Test
    public void readableValuesKeepsTheExactSingleReadRawSample() throws Exception {
        JsonObject values = new JsonObject();
        values.add("utcTime", JsonNull.INSTANCE);
        values.addProperty("granularity", 4);
        values.add("timeZone", new JsonArray());
        values.add("dstOffset", new JsonArray());
        when(client.clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                anyList())).thenReturn(CompletableFuture.completedFuture(readResponse(values, null)));

        JsonObject diagnostics = MatterTimeSynchronization.readTimeSynchronizationData(client, NODE_ID,
                MatterTimeSynchronization.capabilities(clusterWithAttributes(0L, 1L, 2L, 5L, 6L, 7L)), deadline());
        JsonObject snapshot = diagnostics.deepCopy();
        Map<String, Object> readable = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        verify(client, times(1)).clusterReadAttributesWithStatus(eq(NODE_ID), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_NAME), anyList());
        assertEquals(snapshot, diagnostics, "readable output must not replace the raw sample");
        assertTrue(diagnostics.getAsJsonObject("attributes").get("utcTime").isJsonNull(),
                "reported null stays in the raw sample");
        assertEquals(readable,
                Map.of("utcDate", "thing-action.result.device-time.reported-null", "localDate",
                        "thing-action.result.device-time.not-reported", "timeZone",
                        "thing-action.result.device-time.no-entries", "daylightSaving",
                        "thing-action.result.device-time.no-entries", "status",
                        "thing-action.result.device-time.read-completed"));
    }

    @Test
    public void readableValuesReportsPartialSuccessWhenAnAttributeReadFailed() {
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{"utcTime":946684800000000,"granularity":4,"timeZone":[]},
                 "statuses":{"localTime":{"status":134}}}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        String status = (String) values.get("status");
        assertTrue(status.contains("read-completed-with-errors"), status);
        assertTrue(status.contains("1"), status);
        assertTrue(((String) values.get("localDate")).contains("read-failed"), (String) values.get("localDate"));
        assertEquals("2000-01-01 00:00:00.000 UTC", values.get("utcDate"));
    }

    @Test
    public void readableValuesReportsUnknownApplicabilityWithoutDeviceTimeForFiniteDstValidity() {
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{
                  "utcTime":null,
                  "timeZone":[{"offset":3600,"validAt":0,"name":"Europe/Amsterdam"}],
                  "dstOffset":[{"offset":3600,"validStarting":0,"validUntil":"946684800000000"}]
                }}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        assertEquals("Europe/Amsterdam (UTC+01:00)", values.get("timeZone"));
        assertTrue(((String) values.get("daylightSaving")).contains("applicability-unknown"),
                (String) values.get("daylightSaving"));
        assertFalse(((String) values.get("daylightSaving")).contains("dst-active"));
    }

    @Test
    public void readableValuesReportsUnknownApplicabilityForMultipleDstEntries() {
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{
                  "utcTime":null,
                  "timeZone":[{"offset":3600,"validAt":0,"name":"Europe/Amsterdam"}],
                  "dstOffset":[
                    {"offset":3600,"validStarting":0,"validUntil":"946684800000000"},
                    {"offset":0,"validStarting":"946684800000000","validUntil":null}
                  ]
                }}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        assertTrue(((String) values.get("daylightSaving")).contains("applicability-unknown"),
                (String) values.get("daylightSaving"));
        assertFalse(((String) values.get("daylightSaving")).contains("dst-inactive"));
    }

    @Test
    public void readableValuesReportsUnknownApplicabilityForScheduledTimeZoneChange() {
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{
                  "utcTime":null,
                  "localTime":946684800000000,
                  "timeZone":[
                    {"offset":3600,"validAt":0,"name":"Europe/Amsterdam"},
                    {"offset":0,"validAt":"978307200000000","name":"UTC"}
                  ],
                  "dstOffset":[{"offset":0,"validStarting":0,"validUntil":null}]
                }}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        assertTrue(((String) values.get("timeZone")).contains("applicability-unknown"),
                (String) values.get("timeZone"));
        assertTrue(((String) values.get("localDate")).contains("applicability-unknown"),
                (String) values.get("localDate"));
    }

    @Test
    public void readableValuesHandlesExtremeInstantAsInvalidTimestamp() {
        BigInteger maxMicros = BigInteger.valueOf(Instant.MAX.getEpochSecond()).multiply(BigInteger.valueOf(1_000_000))
                .add(BigInteger.valueOf(Instant.MAX.getNano() / 1_000));
        assertTrue(MatterTimeSynchronization.epochMicrosToInstant(maxMicros).isPresent());
        JsonObject diagnostics = new JsonObject();
        JsonObject attributes = new JsonObject();
        attributes.addProperty("utcTime", maxMicros);
        diagnostics.add("attributes", attributes);

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        assertTrue(((String) values.get("utcDate")).contains("invalid-timestamp"), (String) values.get("utcDate"));
    }

    @Test
    public void readableValuesOmitsEffectiveOffsetWhenDstInfoIsUnavailable() {
        List<String> samples = List.of("""
                {"attributes":{
                  "utcTime":946684800000000,
                  "localTime":946684800000000,
                  "timeZone":[{"offset":3600,"validAt":0,"name":"Europe/Amsterdam"}]
                }}
                """, """
                {"attributes":{
                  "utcTime":946684800000000,
                  "localTime":946684800000000,
                  "timeZone":[{"offset":3600,"validAt":0,"name":"Europe/Amsterdam"}],
                  "dstOffset":null
                }}
                """, """
                {"attributes":{
                  "utcTime":946684800000000,
                  "localTime":946684800000000,
                  "timeZone":[{"offset":3600,"validAt":0,"name":"Europe/Amsterdam"}]
                },"statuses":{"dstOffset":{"status":1}}}
                """);
        for (String sample : samples) {
            Map<String, Object> values = MatterTimeSynchronization
                    .readableValues(JsonParser.parseString(sample).getAsJsonObject(), TRANSLATIONS);

            String localDate = (String) values.get("localDate");
            assertTrue(localDate.contains("Europe/Amsterdam"), localDate);
            assertFalse(localDate.contains("UTC+"), localDate);
        }

        Map<String, Object> knownNoDst = MatterTimeSynchronization.readableValues(JsonParser.parseString("""
                {"attributes":{
                  "utcTime":946684800000000,
                  "localTime":946684800000000,
                  "timeZone":[{"offset":3600,"validAt":0,"name":"Europe/Amsterdam"}],
                  "dstOffset":[]
                }}
                """).getAsJsonObject(), TRANSLATIONS);
        assertTrue(((String) knownNoDst.get("localDate")).contains("Europe/Amsterdam (UTC+01:00)"),
                (String) knownNoDst.get("localDate"));
    }

    @Test
    public void readableValuesReportsClusterStatusWithReadFailure() {
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{},"statuses":{"utcTime":{"status":1,"clusterStatus":2}}}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        String utcDate = (String) values.get("utcDate");
        assertTrue(utcDate.contains("read-failed-cluster-status"), utcDate);
        assertTrue(utcDate.contains("[1, 2]"), utcDate);
    }

    @Test
    public void readableValuesUsesInitialWireEntryWhenDeviceTimeIsNotReported() {
        // validAt 0 in the protocol is MATTER_EPOCH_UNIX_MICROS on the wire, because matter.js delivers epoch-us as
        // unix epoch values. Without a device time, only that initial entry may be used.
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{
                  "utcTime":null,
                  "timeZone":[{"offset":19800,"validAt":"946684800000000","name":"Asia/Kolkata"}],
                  "dstOffset":[{"offset":0,"validStarting":"946684800000000","validUntil":null}]
                }}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        assertEquals("Asia/Kolkata (UTC+05:30)", values.get("timeZone"));
        assertTrue(((String) values.get("daylightSaving")).contains("dst-inactive"),
                (String) values.get("daylightSaving"));
        assertTrue(((String) values.get("daylightSaving")).contains("+00:00"), (String) values.get("daylightSaving"));
        assertEquals("thing-action.result.device-time.reported-null", values.get("utcDate"));
    }

    @Test
    public void readableValuesDoesNotFailTheSummaryForAnAttributeOutsideTheReadableOutput() {
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{"utcTime":946684800000000,"granularity":4,"timeZone":[],"dstOffset":[]},
                 "statuses":{"timeSource":{"status":134}}}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        assertEquals("thing-action.result.device-time.read-completed", values.get("status"));
        assertEquals("2000-01-01 00:00:00.000 UTC", values.get("utcDate"));
    }

    @Test
    public void readableValuesAcceptsEpochMicrosecondsSerializedAsJsonStrings() {
        // matter.js serializes bigint TLV epoch-us values as decimal strings, so the wire shape is not a JSON number.
        JsonObject diagnostics = JsonParser.parseString("""
                {"attributes":{
                  "utcTime":"946684800000000",
                  "localTime":"946704600000000",
                  "timeZone":[{"offset":19800,"validAt":"0","name":"Asia/Kolkata"}],
                  "dstOffset":[{"offset":0,"validStarting":"0","validUntil":null}]
                }}
                """).getAsJsonObject();

        Map<String, Object> values = MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS);

        assertEquals("2000-01-01 00:00:00.000 UTC", values.get("utcDate"));
        assertTrue(((String) values.get("localDate")).contains("2000-01-01 05:30:00"),
                (String) values.get("localDate"));
        assertEquals("Asia/Kolkata (UTC+05:30)", values.get("timeZone"));
        assertTrue(((String) values.get("daylightSaving")).contains("dst-inactive"),
                (String) values.get("daylightSaving"));
    }

    private static String utcText(String attributes, String... extraMembers) {
        String extra = extraMembers.length == 0 ? "" : "," + String.join(",", extraMembers);
        JsonObject diagnostics = JsonParser.parseString("{\"attributes\":" + attributes + extra + "}")
                .getAsJsonObject();
        return Objects.requireNonNull(
                (String) MatterTimeSynchronization.readableValues(diagnostics, TRANSLATIONS).get("utcDate"));
    }

    private static final MatterTimeSynchronization.TranslationLookup TRANSLATIONS = (key, arguments) -> {
        String text = key.startsWith("@text/") ? key.substring("@text/".length()) : key;
        return arguments.length == 0 ? text : text + " " + Arrays.toString(arguments);
    };

    private Capabilities timeZoneCapabilities() {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        cluster.featureMap = new FeatureMap(true, false, false, false);
        cluster.acceptedCommandList = List.of(0L, 2L, 4L);
        return MatterTimeSynchronization.capabilities(cluster);
    }

    private Capabilities utcOnlyCapabilities() {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        cluster.featureMap = new FeatureMap(false, false, false, false);
        cluster.acceptedCommandList = List.of(0L);
        return MatterTimeSynchronization.capabilities(cluster);
    }

    private static TimeSynchronizationCluster clusterWithAttributes(Long... attributeIds) {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(NODE_ID, 0);
        cluster.attributeList = List.of(attributeIds);
        return cluster;
    }

    private List<ClusterCommand> capturedCommands(int expectedCount) {
        ArgumentCaptor<ClusterCommand> commands = ArgumentCaptor.forClass(ClusterCommand.class);
        verify(client, times(expectedCount)).clusterCommand(eq(NODE_ID), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_NAME), commands.capture());
        return commands.getAllValues();
    }

    private List<String> capturedAttributeNames() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> names = ArgumentCaptor.forClass(List.class);
        verify(client).clusterReadAttributesWithStatus(eq(NODE_ID), eq(0), eq(TimeSynchronizationCluster.CLUSTER_NAME),
                names.capture());
        return names.getValue();
    }

    private static TimeZoneStruct firstTimeZone(ClusterCommand command) {
        @SuppressWarnings("unchecked")
        List<TimeZoneStruct> timeZone = (List<TimeZoneStruct>) command.args.get("timeZone");
        return Objects.requireNonNull(timeZone.get(0));
    }

    private static DSTOffsetStruct firstDstOffset(ClusterCommand command) {
        @SuppressWarnings("unchecked")
        List<DSTOffsetStruct> dstOffset = (List<DSTOffsetStruct>) command.args.get("dstOffset");
        return Objects.requireNonNull(dstOffset.get(0));
    }

    private static List<String> strings(JsonArray array) {
        return array.asList().stream().map(element -> element.getAsString()).toList();
    }

    private static JsonObject readResponse(JsonObject values, @Nullable JsonObject statuses) {
        JsonObject response = new JsonObject();
        response.add("values", values);
        if (statuses != null) {
            response.add("statuses", statuses);
        }
        return response;
    }

    private static LongSupplier timeSource(long... values) {
        AtomicInteger index = new AtomicInteger();
        return () -> values[Math.min(index.getAndIncrement(), values.length - 1)];
    }

    private static long deadline() {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(DEADLINE_SECONDS);
    }

    @NonNullByDefault({})
    private static class AdvancingClock extends Clock {
        private final Instant offsetInstant;
        private final Instant utcInstant;
        private int calls = 0;

        private AdvancingClock(Instant offsetInstant, Instant utcInstant) {
            this.offsetInstant = offsetInstant;
            this.utcInstant = utcInstant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return calls++ == 0 ? offsetInstant : utcInstant;
        }
    }
}
