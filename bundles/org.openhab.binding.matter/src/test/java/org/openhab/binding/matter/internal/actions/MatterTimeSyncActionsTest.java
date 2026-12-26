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
package org.openhab.binding.matter.internal.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.math.BigInteger;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.matter.internal.client.MatterRequestException;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster;
import org.openhab.binding.matter.internal.client.dto.cluster.gen.TimeSynchronizationCluster.FeatureMap;
import org.openhab.binding.matter.internal.controller.MatterControllerClient;
import org.openhab.binding.matter.internal.handler.NodeHandler;
import org.openhab.binding.matter.internal.util.TranslationService;
import org.openhab.core.automation.annotation.ActionOutput;
import org.openhab.core.automation.annotation.ActionOutputs;
import org.openhab.core.automation.annotation.RuleAction;
import org.openhab.core.thing.binding.ThingActions;
import org.openhab.core.thing.binding.ThingHandler;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Tests {@link MatterTimeSyncActions} handler binding and interruption handling at the action boundary.
 *
 * @author Maciej Pham - Initial contribution
 */
@NonNullByDefault
public class MatterTimeSyncActionsTest {
    private final MatterControllerClient client = mock(MatterControllerClient.class);
    private final NodeHandler handler = mock(NodeHandler.class);
    private final TranslationService translationService = mock(TranslationService.class);
    private final MatterTimeSyncActions actions = new MatterTimeSyncActions();

    @BeforeEach
    public void setUp() {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(BigInteger.valueOf(42), 0);
        cluster.featureMap = new FeatureMap(false, false, false, false);
        cluster.acceptedCommandList = List.of(0L);
        cluster.attributeList = List.of(0L, 1L);
        when(handler.getClient()).thenReturn(client);
        when(handler.getNodeId()).thenReturn(BigInteger.valueOf(42));
        when(handler.getTimeSynchronizationCluster()).thenReturn(cluster);
        when(handler.getTranslationService()).thenReturn(translationService);
        when(handler.getTimeZone()).thenReturn(ZoneId.of("UTC"));
        actions.setThingHandler(handler);
    }

    @Test
    public void setThingHandlerClearsOnUnbindAndWrongTypeAndRebinds() {
        assertSame(handler, actions.getThingHandler());

        actions.setThingHandler(null);
        assertNull(actions.getThingHandler());

        actions.setThingHandler(mock(ThingHandler.class));
        assertNull(actions.getThingHandler());

        actions.setThingHandler(handler);
        assertSame(handler, actions.getThingHandler());
    }

    @Test
    public void preInterruptedSyncRestoresInterruptAndDoesNotDispatch() {
        Thread.currentThread().interrupt();
        try {
            assertEquals("Time synchronization interrupted", actions.synchronizeTime());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verifyNoInteractions(client);
    }

    @Test
    public void preInterruptedReadRestoresInterruptAndDoesNotDispatch() {
        Thread.currentThread().interrupt();
        try {
            Map<String, Object> output = actions.readDeviceTime();
            assertEquals(Set.of("status"), output.keySet());
            assertEquals("Time synchronization interrupted", output.get("status"));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verifyNoInteractions(client);
    }

    @Test
    public void staticSynchronizeTimeDelegatesToInstanceAction() {
        MatterTimeSyncActions spyActions = spy(new MatterTimeSyncActions());
        ThingActions genericActions = spyActions;
        doReturn("synchronized").when(spyActions).synchronizeTime();

        assertEquals("synchronized", MatterTimeSyncActions.synchronizeTime(genericActions));
        verify(spyActions).synchronizeTime();
    }

    @Test
    public void staticReadDeviceTimeDelegatesToInstanceAction() {
        MatterTimeSyncActions spyActions = spy(new MatterTimeSyncActions());
        ThingActions genericActions = spyActions;
        Map<String, Object> expected = Map.of("status", "device time");
        doReturn(expected).when(spyActions).readDeviceTime();

        assertEquals(expected, MatterTimeSyncActions.readDeviceTime(genericActions));
        verify(spyActions).readDeviceTime();
    }

    @Test
    public void readDeviceTimePerformsOneReadAndReturnsOnlyReadableValues() throws Exception {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(BigInteger.valueOf(42), 0);
        cluster.attributeList = List.of(0L, 1L, 2L, 5L, 6L, 7L);
        when(handler.getTimeSynchronizationCluster()).thenReturn(cluster);
        JsonObject values = new JsonObject();
        values.addProperty("utcTime", 946684800000000L);
        values.addProperty("granularity", 4);
        JsonArray zones = new JsonArray();
        JsonObject zone = new JsonObject();
        zone.addProperty("offset", 19_800);
        zone.addProperty("validAt", 0);
        zone.addProperty("name", "Asia/Kolkata");
        zones.add(zone);
        values.add("timeZone", zones);
        values.add("dstOffset", new JsonArray());
        values.addProperty("localTime", 946684819800000L);
        JsonObject statuses = new JsonObject();
        JsonObject timeSourceStatus = new JsonObject();
        timeSourceStatus.addProperty("status", 134);
        statuses.add("timeSource", timeSourceStatus);
        when(client.clusterReadAttributesWithStatus(eq(BigInteger.valueOf(42)), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_NAME), anyList()))
                .thenReturn(CompletableFuture.completedFuture(response(values, statuses)));

        Map<String, Object> output = actions.readDeviceTime();

        verify(client, times(1)).clusterReadAttributesWithStatus(eq(BigInteger.valueOf(42)), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_NAME), anyList());
        assertEquals(Set.of("utcDate", "localDate", "timeZone", "daylightSaving", "status"), output.keySet());
        assertEquals("2000-01-01 00:00:00.000 UTC", output.get("utcDate"));
        assertTrue(((String) output.get("timeZone")).contains("Asia/Kolkata"), (String) output.get("timeZone"));
    }

    @Test
    public void readDeviceTimeReportsFailureWithoutReadableData() {
        when(client.clusterReadAttributesWithStatus(eq(BigInteger.valueOf(42)), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_NAME), anyList()))
                .thenReturn(CompletableFuture.failedFuture(new MatterRequestException("read failed", null, true)));

        Map<String, Object> output = actions.readDeviceTime();

        assertEquals(Set.of("status"), output.keySet());
        assertTrue(((String) output.get("status")).contains("read failed"));
    }

    @Test
    public void readDeviceTimeWithoutHandlerReportsNoHandler() {
        actions.setThingHandler(null);

        Map<String, Object> output = actions.readDeviceTime();

        assertEquals(Set.of("status"), output.keySet());
    }

    @Test
    public void readDeviceTimeKeepsMissingStatesDistinctAndReportedNullReported() throws Exception {
        TimeSynchronizationCluster cluster = new TimeSynchronizationCluster(BigInteger.valueOf(42), 0);
        cluster.attributeList = List.of(0L, 1L, 5L, 6L, 7L);
        when(handler.getTimeSynchronizationCluster()).thenReturn(cluster);
        when(translationService.getTranslation(anyString(), any(Object[].class))).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            return key.startsWith("@text/") ? key.substring("@text/".length()) : key;
        });
        JsonObject values = new JsonObject();
        values.add("utcTime", JsonNull.INSTANCE);
        values.addProperty("granularity", 4);
        values.add("timeZone", new JsonArray());
        values.add("dstOffset", new JsonArray());
        values.add("localTime", JsonNull.INSTANCE);
        JsonObject statuses = new JsonObject();
        JsonObject timeSourceStatus = new JsonObject();
        timeSourceStatus.addProperty("status", 134);
        statuses.add("timeSource", timeSourceStatus);
        when(client.clusterReadAttributesWithStatus(eq(BigInteger.valueOf(42)), eq(0),
                eq(TimeSynchronizationCluster.CLUSTER_NAME), anyList()))
                .thenReturn(CompletableFuture.completedFuture(response(values, statuses)));

        Map<String, Object> output = actions.readDeviceTime();

        assertEquals("thing-action.result.device-time.reported-null", output.get("utcDate"));
        assertEquals("thing-action.result.device-time.reported-null", output.get("localDate"));
        assertTrue(((String) output.get("timeZone")).contains("no-entries"), (String) output.get("timeZone"));
        // A status for an attribute outside the displayed set must not fail the overall summary.
        assertEquals("thing-action.result.device-time.read-completed", output.get("status"));
        assertFalse(output.containsKey("diagnostics"), "the readable action must not expose a raw diagnostics output");
    }

    @Test
    public void readDeviceTimeIsTheOnlyReadRuleActionAndDeclaresNoDiagnosticsOutput() {
        List<Method> readActions = Arrays.stream(MatterTimeSyncActions.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(RuleAction.class))
                .filter(method -> method.getName().toLowerCase(Locale.ROOT).contains("read")).toList();

        assertEquals(List.of("readDeviceTime"), readActions.stream().map(Method::getName).toList(),
                "exactly one read UI action is allowed");
        assertThrows(NoSuchMethodException.class,
                () -> MatterTimeSyncActions.class.getDeclaredMethod("readDeviceTimeReadable"));

        ActionOutputs outputs = readActions.get(0).getAnnotation(ActionOutputs.class);
        assertNotNull(outputs);
        List<String> names = Arrays.stream(outputs.value()).map(ActionOutput::name).toList();
        assertEquals(List.of("utcDate", "localDate", "timeZone", "daylightSaving", "status"), names);
        assertFalse(names.contains("diagnostics"), "no raw diagnostics output may be declared");
        assertFalse(names.contains("result"), "the raw result output must be gone");
    }

    @Test
    public void readDeviceTimeReturnAndWrapperContractsMatch() throws Exception {
        assertEquals(Map.class, MatterTimeSyncActions.class.getMethod("readDeviceTime").getReturnType());
        assertEquals(Map.class,
                MatterTimeSyncActions.class.getMethod("readDeviceTime", ThingActions.class).getReturnType());
        assertEquals(String.class, MatterTimeSyncActions.class.getMethod("synchronizeTime").getReturnType());
        assertEquals(String.class,
                MatterTimeSyncActions.class.getMethod("synchronizeTime", ThingActions.class).getReturnType());
    }

    private static JsonElement response(JsonObject values, JsonObject statuses) {
        JsonObject response = new JsonObject();
        response.add("values", values);
        response.add("statuses", statuses);
        return response;
    }
}
