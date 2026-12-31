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
package org.openhab.binding.amazonechocontrol.internal.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlBindingConstants.DEVICE_PROPERTY_ID;
import static org.openhab.binding.amazonechocontrol.internal.AmazonEchoControlBindingConstants.THING_TYPE_ACCOUNT;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeCapability;
import org.openhab.binding.amazonechocontrol.internal.dto.smarthome.JsonSmartHomeDevice;
import org.openhab.binding.amazonechocontrol.internal.handler.AccountHandler;
import org.openhab.binding.amazonechocontrol.internal.smarthome.HandlerPowerController;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingUID;

/**
 * Tests for {@link SmartHomeDevicesDiscovery}.
 *
 * @author Martin Littkovsky - Initial contribution
 */
@NonNullByDefault
class SmartHomeDevicesDiscoveryTest {

    @Test
    void discoveredDeviceIsRecognizedByItsAccountAndId() {
        DiscoveryResult result = discoverLampOf("account");

        assertEquals("AAA_lamp", result.getProperties().get(DEVICE_PROPERTY_ID));
        assertEquals("account:AAA_lamp", representationValue(result));
    }

    @Test
    void sameDeviceOfTwoAccountsHasDifferentRepresentationValues() {
        assertNotEquals(representationValue(discoverLampOf("first")), representationValue(discoverLampOf("second")));
    }

    private static @Nullable Object representationValue(DiscoveryResult result) {
        return result.getProperties().get(result.getRepresentationProperty());
    }

    @SuppressWarnings("null")
    private static DiscoveryResult discoverLampOf(String accountId) {
        AccountHandler accountHandler = accountHandlerWith(accountId, device("AAA_lamp", "entity-1"));
        DiscoveryListener listener = mock(DiscoveryListener.class);
        SmartHomeDevicesDiscovery discovery = new SmartHomeDevicesDiscovery();
        discovery.setThingHandler(accountHandler);
        discovery.addDiscoveryListener(listener);

        discovery.startScan();

        ArgumentCaptor<DiscoveryResult> result = ArgumentCaptor.forClass(DiscoveryResult.class);
        verify(listener, timeout(5000)).thingDiscovered(any(), result.capture());
        return result.getValue();
    }

    @SuppressWarnings("null")
    private static AccountHandler accountHandlerWith(String accountId, JsonSmartHomeDevice device) {
        Bridge account = mock(Bridge.class);
        when(account.getUID()).thenReturn(new ThingUID(THING_TYPE_ACCOUNT, accountId));
        AccountHandler accountHandler = mock(AccountHandler.class);
        when(accountHandler.getThing()).thenReturn(account);
        when(accountHandler.getSmartHomeDevicesDiscoveryMode()).thenReturn(1);
        when(accountHandler.updateSmartHomeDeviceList(false)).thenReturn(List.of(device));
        return accountHandler;
    }

    private static JsonSmartHomeDevice device(String applianceId, String entityId) {
        JsonSmartHomeCapability power = new JsonSmartHomeCapability();
        power.interfaceName = HandlerPowerController.INTERFACE;
        JsonSmartHomeDevice device = new JsonSmartHomeDevice();
        device.applianceId = applianceId;
        device.entityId = entityId;
        device.friendlyName = "Lamp";
        device.capabilities = List.of(power);
        return device;
    }
}
