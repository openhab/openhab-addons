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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bluetooth.BluetoothAddress;
import org.openhab.binding.bluetooth.BluetoothDevice.ConnectionState;
import org.openhab.binding.bluetooth.BluetoothDeviceListener;
import org.openhab.binding.bluetooth.bluez.internal.events.ConnectedEvent;

import com.github.hypfvieh.bluetooth.wrapper.BluetoothDevice;

/**
 * Tests for {@link BlueZBluetoothDevice}.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
public class BlueZBluetoothDeviceTest {

    @Test
    public void linkUpIsNotReportedUntilConnectReturns() {
        var connectReturns = new CountDownLatch(1);
        var bluezDevice = mock(BluetoothDevice.class);
        when(bluezDevice.connect()).thenAnswer(invocation -> connectReturns.await(5, TimeUnit.SECONDS));
        var listener = mock(BluetoothDeviceListener.class);
        var device = new BlueZBluetoothDevice(mock(BlueZBridgeHandler.class),
                new BluetoothAddress("AA:BB:CC:DD:EE:FF"));
        device.updateBlueZDevice(bluezDevice);
        device.addListener(listener);

        device.connect();
        verify(bluezDevice, timeout(5000)).connect();
        device.onConnectedStatusUpdate(new ConnectedEvent("", true));
        assertEquals(ConnectionState.CONNECTING, device.getConnectionState());

        connectReturns.countDown();
        verify(listener, timeout(5000))
                .onConnectionStateChange(argThat(n -> n.getConnectionState() == ConnectionState.CONNECTED));
    }
}
