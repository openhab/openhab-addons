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
package org.openhab.binding.freeathome.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.handler.FreeAtHomeBridgeHandler;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.config.discovery.ScanListener;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.util.SameThreadExecutorService;

/**
 * Tests which devices a scan leaves in the inbox.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeDiscoveryServiceTest {

    private static final ThingUID GATEWAY = new ThingUID(FreeAtHomeBindingConstants.BRIDGE_TYPE_UID, "sysap");
    private static final ThingUID OTHER_GATEWAY = new ThingUID(FreeAtHomeBindingConstants.BRIDGE_TYPE_UID, "other");
    private static final ThingUID LAMP = device(GATEWAY, "ABB700000001");
    private static final ThingUID BLIND = device(GATEWAY, "ABB700000012");
    private static final ThingUID DELETED = device(GATEWAY, "ABB700000099");
    private static final ThingUID LAMP_OF_OTHER_GATEWAY = device(OTHER_GATEWAY, "ABB700000001");

    private final Inbox inbox = new Inbox();
    @SuppressWarnings("null")
    private final HttpClient httpClient = mock(HttpClient.class, RETURNS_DEEP_STUBS);
    private final Gateway gateway = new Gateway(httpClient);
    private final Scheduler scheduler = new Scheduler();
    private final FreeAtHomeDiscoveryService discovery = new FreeAtHomeDiscoveryService(scheduler);
    private long secondsUntilFinished;

    @BeforeEach
    public void setUp() {
        inbox.put(LAMP, GATEWAY);
        inbox.put(DELETED, GATEWAY);
        inbox.put(LAMP_OF_OTHER_GATEWAY, OTHER_GATEWAY);
        discovery.setThingHandler(gateway);
        discovery.addDiscoveryListener(inbox);
    }

    @Test
    public void completeScanRemovesDeletedDevicesOfItsGateway() {
        scan();

        assertEquals(Set.of(LAMP, BLIND, LAMP_OF_OTHER_GATEWAY), inbox.things());
    }

    @Test
    public void deviceWithoutDescriptionDoesNotStopTheScan() {
        gateway.beforeFirstDevice = () -> {
            throw new FreeAtHomeHttpCommunicationException(0, "no answer");
        };

        scan();

        assertEquals(Set.of(LAMP, BLIND, DELETED, LAMP_OF_OTHER_GATEWAY), inbox.things());
        assertEquals(1, secondsUntilFinished, "The scan must end after the last device, not at its timeout");
    }

    @Test
    @SuppressWarnings("null")
    public void answerWithoutTheDeviceDoesNotStopTheScan() throws Exception {
        ContentResponse answer = mock(ContentResponse.class);
        when(answer.getStatus()).thenReturn(HttpStatus.OK_200);
        when(answer.getContentAsString())
                .thenReturn("{ \"00000000-0000-0000-0000-000000000000\": { \"devices\": {} } }");
        when(httpClient.newRequest(endsWith("/" + LAMP.getId())).timeout(anyLong(), any()).send()).thenReturn(answer);
        gateway.requestsFirstDevice = true;

        scan();

        assertEquals(Set.of(LAMP, BLIND, DELETED, LAMP_OF_OTHER_GATEWAY), inbox.things());
        assertEquals(1, secondsUntilFinished, "The scan must end after the last device, not at its timeout");
    }

    @Test
    public void restartedScanIsNotEndedByTheOneBefore() {
        gateway.beforeFirstDevice = () -> {
            gateway.beforeFirstDevice = () -> {
            };
            discovery.startScan(null);
            throw new FreeAtHomeHttpCommunicationException(0, "interrupted");
        };

        scan();

        assertEquals(Set.of(LAMP, BLIND, LAMP_OF_OTHER_GATEWAY), inbox.things());
    }

    @Test
    public void scanThatReplacesAnotherAtItsLastDeviceIsCompleted() {
        gateway.afterLastDevice = () -> {
            gateway.afterLastDevice = () -> {
            };
            discovery.startScan(null);
        };

        scan();

        assertEquals(4, gateway.deviceRequests, "The second scan must read both devices too");
    }

    @Test
    public void scanWithoutDeviceListRemovesNothing() {
        gateway.beforeDeviceList = () -> {
            throw new FreeAtHomeHttpCommunicationException(0, "no answer");
        };

        scan();

        assertEquals(Set.of(LAMP, DELETED, LAMP_OF_OTHER_GATEWAY), inbox.things());
        assertEquals(1, secondsUntilFinished, "A failed scan must end at once, not at its timeout");
    }

    @Test
    public void emptyDeviceListRemovesNothing() {
        gateway.deviceIds = List.of();

        scan();

        assertEquals(Set.of(LAMP, DELETED, LAMP_OF_OTHER_GATEWAY), inbox.things());
        assertEquals(1, secondsUntilFinished, "The scan must end at once, not at its timeout");
    }

    @Test
    public void stoppedScanRemovesNothing() {
        gateway.beforeFirstDevice = discovery::stopScan;

        scan();

        assertEquals(Set.of(LAMP, DELETED, LAMP_OF_OTHER_GATEWAY), inbox.things());
    }

    @Test
    public void failedScanKeepsDevicesOfTheScanBefore() {
        discovery.startScan(null);
        scheduler.runNextTask();
        gateway.beforeFirstDevice = () -> {
            throw new FreeAtHomeHttpCommunicationException(0, "no answer");
        };

        scan();

        assertEquals(Set.of(LAMP, BLIND, LAMP_OF_OTHER_GATEWAY), inbox.things());
    }

    @Test
    public void deviceThatArrivesLateInTheInboxStays() {
        scheduler.holdInboxUpdates = true;

        scan();

        assertEquals(Set.of(LAMP, BLIND, LAMP_OF_OTHER_GATEWAY), inbox.things());
        assertEquals(Set.of(DELETED), inbox.removed);
    }

    private void scan() {
        discovery.startScan(new ScanListener() {
            @Override
            public void onFinished() {
                secondsUntilFinished = scheduler.now;
            }

            @Override
            public void onErrorOccurred(@Nullable Exception exception) {
            }
        });
        scheduler.runDelayedTasks();
    }

    private static ThingUID device(ThingUID gateway, String deviceId) {
        return new ThingUID(FreeAtHomeBindingConstants.DEVICE_TYPE_UID, gateway, deviceId);
    }

    private interface Step {
        void run() throws FreeAtHomeHttpCommunicationException;
    }

    private static class Gateway extends FreeAtHomeBridgeHandler {
        private Step beforeDeviceList = () -> {
        };
        private Step beforeFirstDevice = () -> {
        };
        private Step afterLastDevice = () -> {
        };
        private boolean requestsFirstDevice;
        private int deviceRequests;
        private List<String> deviceIds = List.of(LAMP.getId(), BLIND.getId());

        Gateway(HttpClient httpClient) {
            super(BridgeBuilder.create(FreeAtHomeBindingConstants.BRIDGE_TYPE_UID, GATEWAY).build(), httpClient);
        }

        @Override
        public List<String> getDeviceDeviceList() throws FreeAtHomeHttpCommunicationException {
            beforeDeviceList.run();
            return deviceIds;
        }

        @Override
        public FreeAtHomeDeviceDescription getFreeatHomeDeviceDescription(String id)
                throws FreeAtHomeHttpCommunicationException {
            deviceRequests++;
            if (LAMP.getId().equals(id)) {
                beforeFirstDevice.run();
                if (requestsFirstDevice) {
                    return super.getFreeatHomeDeviceDescription(id);
                }
            }
            FreeAtHomeDeviceDescription device = new FreeAtHomeDeviceDescription();
            device.deviceId = id;
            if (BLIND.getId().equals(id)) {
                afterLastDevice.run();
            }
            return device;
        }
    }

    /**
     * Applies the same conditions as the inbox of openHAB when it removes older results.
     */
    private static class Inbox implements DiscoveryListener {
        private final Set<ThingUID> removed = new HashSet<>();
        private final Map<DiscoveryResult, Instant> results = new HashMap<>();

        void put(ThingUID thing, ThingUID gateway) {
            results.put(DiscoveryResultBuilder.create(thing).withBridge(gateway).build(), Instant.EPOCH);
        }

        Set<ThingUID> things() {
            return Set.copyOf(results.keySet().stream().map(DiscoveryResult::getThingUID).toList());
        }

        @Override
        public void thingDiscovered(DiscoveryService source, DiscoveryResult result) {
            thingRemoved(source, result.getThingUID());
            results.put(result, result.getCreationTime());
        }

        @Override
        public void thingRemoved(DiscoveryService source, ThingUID thingUID) {
            results.keySet().removeIf(result -> thingUID.equals(result.getThingUID()));
        }

        @Override
        public @Nullable Collection<ThingUID> removeOlderResults(DiscoveryService source, Instant timestamp,
                @Nullable Collection<ThingTypeUID> thingTypeUIDs, @Nullable ThingUID bridgeUID) {
            List<DiscoveryResult> older = results.entrySet().stream()
                    .filter(entry -> entry.getValue().isBefore(timestamp)).map(entry -> entry.getKey())
                    .filter(result -> thingTypeUIDs != null && thingTypeUIDs.contains(result.getThingTypeUID()))
                    .filter(result -> bridgeUID == null || bridgeUID.equals(result.getBridgeUID())).toList();
            results.keySet().removeAll(older);
            older.forEach(result -> removed.add(result.getThingUID()));
            return null;
        }
    }

    /**
     * Runs delayed tasks on request, in the order of their time. Inbox updates can be held until the next one.
     */
    private static class Scheduler extends SameThreadExecutorService {
        private final TreeMap<Long, Runnable> delayed = new TreeMap<>();
        private final Queue<Runnable> held = new ArrayDeque<>();
        private boolean holdInboxUpdates;
        private long now;

        @Override
        public void execute(@Nullable Runnable command) {
            if (command != null && !(holdInboxUpdates && held.add(command))) {
                command.run();
            }
        }

        @Override
        public ScheduledFuture<?> schedule(@Nullable Runnable command, long delay, @Nullable TimeUnit unit) {
            FutureTask<@Nullable Void> task = new FutureTask<>(command, null);
            delayed.put(now + delay, task);
            return new ImpostorScheduledFuture<>(task);
        }

        void runDelayedTasks() {
            while (!delayed.isEmpty()) {
                runNextTask();
            }
        }

        void runNextTask() {
            now = delayed.firstKey();
            delayed.remove(now).run();
            // A scan cancels its own job at the end, a thread pool clears that interrupt before the next task
            Thread.interrupted();
            held.forEach(Runnable::run);
            held.clear();
        }
    }
}
