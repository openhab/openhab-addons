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
package org.openhab.binding.dreame.internal.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.dreame.internal.DreameBindingConstants;
import org.openhab.binding.dreame.internal.api.DreameCloudException;
import org.openhab.binding.dreame.internal.api.DreameMowerApi;
import org.openhab.binding.dreame.internal.handler.DreameAccountHandler;
import org.openhab.binding.dreame.internal.model.DreameDevice;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.inbox.Inbox;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;

/**
 * Verifies stable discovery identities and duplicate suppression for vacuums.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
class DreameVacuumDiscoveryServiceTest {
    @Test
    void refreshesDiscoveryAfterAccountHandlerIsDisposedForReconfiguration() throws Exception {
        Bridge bridge = mock(Bridge.class);
        DreameMowerApi api = mock(DreameMowerApi.class);
        DreameVacuumDiscoveryService discovery = mock(DreameVacuumDiscoveryService.class);
        DreameDevice device = new DreameDevice("123", "Vacuum", "dreame.vacuum.r9445d", "", "", "", "");
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(api.getDevices()).thenReturn(List.of(device));
        DreameAccountHandler handler = new DreameAccountHandler(bridge, api);
        handler.setVacuumDiscoveryService(discovery);
        handler.dispose();

        assertTrue(handler.getVacuumDevices().isEmpty());
        handler.refreshDevicesForDiscovery();

        verify(discovery, timeout(2000)).discoverDevices(List.of(device));
        assertEquals(List.of(device), handler.getVacuumDevices());
        handler.dispose();
    }

    @Test
    void reconcilesTheAccountInboxWithOnlyFreshResults() {
        DreameAccountHandler handler = mock(DreameAccountHandler.class);
        Bridge bridge = mock(Bridge.class);
        ThingUID bridgeUID = new ThingUID("dreame:account:test");
        when(handler.getThing()).thenReturn(bridge);
        when(bridge.getUID()).thenReturn(bridgeUID);
        when(bridge.getThings()).thenReturn(List.of());
        DreameDevice stale = new DreameDevice("old", "Old", "dreame.vacuum.r9445d", "", "", "", "");
        DreameDevice current = new DreameDevice("new", "New", "dreame.vacuum.r9445d", "", "", "", "");
        when(handler.getVacuumDevices()).thenReturn(List.of(stale));
        Inbox inbox = mock(Inbox.class);
        var vacuumType = DreameBindingConstants.THING_TYPE_VACUUM;
        ThingUID staleUID = new ThingUID(vacuumType, bridgeUID, DreameVacuumDiscoveryService.thingId(stale.id()));
        ThingUID currentUID = new ThingUID(vacuumType, bridgeUID, DreameVacuumDiscoveryService.thingId(current.id()));
        ThingUID otherBridge = new ThingUID("dreame:account:other");
        ThingUID otherUID = new ThingUID(vacuumType, otherBridge, DreameVacuumDiscoveryService.thingId(stale.id()));
        when(inbox.getAll()).thenReturn(List.of(DiscoveryResultBuilder.create(staleUID).withBridge(bridgeUID).build(),
                DiscoveryResultBuilder.create(currentUID).withBridge(bridgeUID).build(),
                DiscoveryResultBuilder.create(otherUID).withBridge(otherBridge).build()));
        DreameVacuumDiscoveryService discovery = new DreameVacuumDiscoveryService(inbox);
        discovery.setThingHandler(handler);
        DiscoveryListener listener = mock(DiscoveryListener.class);
        discovery.addDiscoveryListener(listener);

        discovery.startScan();

        verify(handler).refreshDevicesForDiscovery();
        verifyNoInteractions(listener);
        discovery.discoverDevices(List.of(current));

        var order = inOrder(listener);
        order.verify(listener).thingRemoved(discovery, staleUID);
        order.verify(listener).thingDiscovered(eq(discovery),
                argThat(result -> "new".equals(result.getProperties().get("deviceId"))));
        order.verifyNoMoreInteractions();
    }

    @Test
    void leavesDiscoveryUntouchedWhenTheCloudRefreshFails() throws Exception {
        Bridge bridge = mock(Bridge.class);
        DreameMowerApi api = mock(DreameMowerApi.class);
        DreameVacuumDiscoveryService discovery = mock(DreameVacuumDiscoveryService.class);
        when(bridge.getStatus()).thenReturn(ThingStatus.ONLINE);
        when(api.getDevices()).thenThrow(new DreameCloudException("test failure"));
        DreameAccountHandler handler = new DreameAccountHandler(bridge, api);
        handler.setVacuumDiscoveryService(discovery);
        try {
            handler.refreshDevicesForDiscovery();
            verify(api, timeout(2000)).getDevices();
            verify(discovery, after(200).never()).discoverDevices(anyList());
        } finally {
            handler.dispose();
        }
    }

    @Test
    void identitiesAreStableAndDoNotCollapsePunctuation() {
        String id = DreameVacuumDiscoveryService.thingId("device:123");
        assertEquals(id, DreameVacuumDiscoveryService.thingId("device:123"));
        assertTrue(id.matches("vacuum-[a-f0-9-]+"));
        assertNotEquals(id, DreameVacuumDiscoveryService.thingId("device_123"));
        assertNotEquals(DreameVacuumDiscoveryService.thingId("-123"), DreameVacuumDiscoveryService.thingId("n123"));
    }

    @Test
    void existingDeviceIsNotRediscoveredUnderAnotherThingId() {
        ThingUID discovered = new ThingUID(DreameBindingConstants.THING_TYPE_VACUUM, "account", "vacuum-123");
        Thing existing = Objects.requireNonNull(mock(Thing.class));
        when(existing.getUID()).thenReturn(new ThingUID(DreameBindingConstants.THING_TYPE_VACUUM, "account", "custom"));
        when(existing.getConfiguration()).thenReturn(new Configuration(Map.of("deviceId", "123")));
        assertTrue(DreameVacuumDiscoveryService.isAlreadyConfigured(List.of(existing), discovered, "123"));
        assertFalse(DreameVacuumDiscoveryService.isAlreadyConfigured(List.of(existing), discovered, "456"));
    }
}
