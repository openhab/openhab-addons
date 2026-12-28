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
package org.openhab.binding.bluetooth.bluez.internal;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bluetooth.BluetoothAddress;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.binding.ThingHandlerCallback;

import com.github.hypfvieh.bluetooth.wrapper.BluetoothAdapter;
import com.github.hypfvieh.bluetooth.wrapper.BluetoothDevice;

/**
 * Tests for {@link BlueZBridgeHandler}.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
public class BlueZBridgeHandlerTest {

    @Test
    public void deviceRemovedDuringRefreshKeepsBridgeOnline() throws Exception {
        // given: the device's address can be read once, then BlueZ has removed the device
        var bluezDevice = mock(BluetoothDevice.class);
        when(bluezDevice.getAddress()).thenReturn("AA:BB:CC:DD:EE:FF", (String) null);

        var adapter = mock(BluetoothAdapter.class);
        when(adapter.isPowered()).thenReturn(true);
        when(adapter.startDiscovery()).thenReturn(true);

        var deviceManager = mock(DeviceManagerWrapper.class);
        when(deviceManager.isBluezAvailable()).thenReturn(true);
        when(deviceManager.getAdapter(any())).thenReturn(adapter);
        when(deviceManager.getDevices(adapter)).thenReturn(List.of(bluezDevice));

        var deviceManagerFactory = mock(DeviceManagerFactory.class);
        when(deviceManagerFactory.getDeviceManager()).thenReturn(deviceManager);

        var bridge = mock(Bridge.class);
        var callback = mock(ThingHandlerCallback.class);
        var handler = new BlueZBridgeHandler(bridge, deviceManagerFactory);
        handler.setCallback(callback);

        var adapterAddress = BlueZBridgeHandler.class.getDeclaredField("adapterAddress");
        adapterAddress.setAccessible(true);
        adapterAddress.set(handler, new BluetoothAddress("11:22:33:44:55:66"));

        var refresh = BlueZBridgeHandler.class.getDeclaredMethod("initializeAndRefreshDevices");
        refresh.setAccessible(true);

        // when:
        refresh.invoke(handler);

        // then:
        verify(callback).statusUpdated(eq(bridge), argThat(info -> info.getStatus() == ThingStatus.ONLINE));
        verify(callback, never()).statusUpdated(eq(bridge), argThat(info -> info.getStatus() == ThingStatus.OFFLINE));
    }
}
