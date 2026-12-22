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
package org.openhab.binding.ecoflow.internal.handler;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.mockito.MockedStatic;
import org.openhab.binding.ecoflow.internal.api.EcoflowApi;
import org.openhab.binding.ecoflow.internal.api.dto.response.DeviceListResponseEntry;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.ThingHandlerCallback;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Runs a device handler with a mocked API and a scheduler that only executes tasks on request.
 *
 * @author Thomas Foks - Initial contribution
 */
@NonNullByDefault
class DeviceHandlerFixture<T extends AbstractEcoflowHandler> {
    static final String SERIAL = "SN123";

    final EcoflowApi api = mock(EcoflowApi.class);
    final EcoflowApiHandler apiHandler = mock(EcoflowApiHandler.class);
    final T handler;
    private final List<Runnable> submittedTasks = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, List<State>> states = new HashMap<>();
    private final List<Runnable> watchdogChecks = new ArrayList<>();
    private volatile ThingStatusInfo statusInfo = new ThingStatusInfo(ThingStatus.UNKNOWN, ThingStatusDetail.NONE,
            null);
    private volatile ThingStatus bridgeStatus = ThingStatus.ONLINE;
    private volatile @Nullable ScheduledFuture<?> activeWatchdog = null;

    DeviceHandlerFixture(Function<Thing, T> handlerFactory) {
        ThingUID bridgeUID = new ThingUID("ecoflow", "ecoflow-api", "account");
        Thing thing = mock(Thing.class);
        when(thing.getUID()).thenReturn(new ThingUID("ecoflow", "device", SERIAL));
        when(thing.getBridgeUID()).thenReturn(bridgeUID);
        when(thing.getStatus()).thenAnswer(i -> statusInfo.getStatus());
        when(thing.getStatusInfo()).thenAnswer(i -> statusInfo);
        when(thing.getConfiguration()).thenReturn(new Configuration(Map.of("serialNumber", SERIAL)));
        when(thing.getChannels()).thenReturn(List.of());

        when(apiHandler.getApi()).thenReturn(api);
        Bridge bridge = mock(Bridge.class);
        when(bridge.getStatus()).thenAnswer(i -> bridgeStatus);
        when(bridge.getHandler()).thenReturn(apiHandler);

        ThingHandlerCallback callback = mock(ThingHandlerCallback.class);
        when(callback.getBridge(any())).thenReturn(bridge);
        doAnswer(i -> {
            statusInfo = i.getArgument(1);
            return null;
        }).when(callback).statusUpdated(any(), any());
        doAnswer(i -> {
            String channelId = ((ChannelUID) i.getArgument(0)).getId();
            Objects.requireNonNull(states.computeIfAbsent(channelId, k -> new ArrayList<>())).add(i.getArgument(1));
            return null;
        }).when(callback).stateUpdated(any(), any());

        ScheduledExecutorService scheduler = createScheduler();
        try (MockedStatic<ThreadPoolManager> pools = mockStatic(ThreadPoolManager.class)) {
            pools.when(() -> ThreadPoolManager.getScheduledPool(anyString())).thenReturn(scheduler);
            handler = handlerFactory.apply(thing);
        }
        handler.setCallback(callback);
        handler.initialize();
    }

    private ScheduledExecutorService createScheduler() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.submit(any(Runnable.class))).thenAnswer(i -> {
            submittedTasks.add(i.getArgument(0));
            return mock(Future.class);
        });
        when(scheduler.scheduleWithFixedDelay(any(), anyLong(), anyLong(), any())).thenAnswer(i -> {
            ScheduledFuture<?> future = mock(ScheduledFuture.class);
            when(future.cancel(anyBoolean())).thenAnswer(c -> {
                if (future.equals(activeWatchdog)) {
                    activeWatchdog = null;
                }
                return true;
            });
            watchdogChecks.add(i.getArgument(0));
            activeWatchdog = future;
            return future;
        });
        return scheduler;
    }

    static List<DeviceListResponseEntry> deviceList(boolean online) {
        return List.of(Objects.requireNonNull(new Gson().fromJson(
                "{\"sn\":\"" + SERIAL + "\",\"online\":" + (online ? 1 : 0) + "}", DeviceListResponseEntry.class)));
    }

    /** Runs the initialization that is triggered once the MQTT subscription is established. */
    void connect() {
        handler.handleMqttSubscribing();
        handler.handleMqttConnected();
        runSubmittedTasks();
    }

    /** Runs the initialization that is triggered by a REFRESH command. */
    void refresh() {
        handler.handleCommand(new ChannelUID(handler.getThing().getUID(), "status#refresh"), RefreshType.REFRESH);
        runSubmittedTasks();
    }

    private void runSubmittedTasks() {
        List<Runnable> tasks;
        synchronized (submittedTasks) {
            tasks = List.copyOf(submittedTasks);
            submittedTasks.clear();
        }
        tasks.forEach(Runnable::run);
    }

    void sendStatus(boolean online) {
        handler.handleStatusMessage(json("{\"params\":{\"status\":" + (online ? 1 : 0) + "}}"));
    }

    /** Returns the given data for the next request, after running the given action in another thread. */
    void answerDeviceDataRequest(@Nullable String data, Runnable actionDuringRequest) throws Exception {
        when(api.getDeviceData(any())).thenAnswer(i -> {
            runInOtherThread(actionDuringRequest);
            return data == null ? null : json(data);
        });
    }

    /** Fails instead of blocking if the action has to wait for a lock held by the calling thread. */
    static void runInOtherThread(Runnable action) throws Exception {
        CompletableFuture.runAsync(action).get(10, TimeUnit.SECONDS);
    }

    void sendQuota(String key, @Nullable Object value) {
        handler.handleQuotaMessage(json("{\"" + key + "\":" + value + "}"));
    }

    ThingStatus getStatus() {
        return statusInfo.getStatus();
    }

    boolean isWatchdogActive() {
        return activeWatchdog != null;
    }

    /** Runs the check of the watchdog that was started as the n-th one. */
    void runWatchdogCheck(int index) {
        watchdogChecks.get(index).run();
    }

    void setBridgeStatus(ThingStatus status) {
        bridgeStatus = status;
        handler.bridgeStatusChanged(new ThingStatusInfo(status, ThingStatusDetail.NONE, null));
    }

    List<State> getStates(String channelId) {
        return states.getOrDefault(channelId, List.of());
    }

    static JsonObject json(String content) {
        return JsonParser.parseString(content).getAsJsonObject();
    }
}
