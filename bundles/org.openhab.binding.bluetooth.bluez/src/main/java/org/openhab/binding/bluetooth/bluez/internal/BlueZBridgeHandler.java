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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.bluez.exceptions.BluezFailedException;
import org.bluez.exceptions.BluezInvalidArgumentsException;
import org.bluez.exceptions.BluezNotReadyException;
import org.bluez.exceptions.BluezNotSupportedException;
import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.freedesktop.dbus.exceptions.DBusExecutionException;
import org.freedesktop.dbus.messages.MethodCall;
import org.freedesktop.dbus.types.Variant;
import org.openhab.binding.bluetooth.AbstractBluetoothBridgeHandler;
import org.openhab.binding.bluetooth.BluetoothAddress;
import org.openhab.binding.bluetooth.bluez.internal.events.AdapterDiscoveringChangedEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.AdapterPoweredChangedEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.AdapterRemovedEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.BlueZEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.BlueZEventListener;
import org.openhab.binding.bluetooth.bluez.internal.events.DeviceRemovedEvent;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.hypfvieh.bluetooth.wrapper.BluetoothAdapter;
import com.github.hypfvieh.bluetooth.wrapper.BluetoothDevice;

/**
 * The {@link BlueZBridgeHandler} is responsible for talking to the BlueZ stack, using DBus Unix Socket.
 * This Binding does not use any JNI.
 * It provides a private interface for {@link BlueZBluetoothDevice}s to access the stack and provides top
 * level adaptor functionality for scanning and arbitration.
 *
 * @author Kai Kreuzer - Initial contribution and API
 * @author Hilbrand Bouwkamp - Simplified calling scan and better handling manual scanning
 * @author Connor Petty - Simplified device scan logic
 * @author Benjamin Lafois - Replaced tinyB with bluezDbus
 *
 */
@NonNullByDefault
public class BlueZBridgeHandler extends AbstractBluetoothBridgeHandler<BlueZBluetoothDevice>
        implements BlueZEventListener {

    static {
        MethodCall.setDefaultTimeout(60_000);
    }

    private final Logger logger = LoggerFactory.getLogger(BlueZBridgeHandler.class);

    // ADAPTER from BlueZ-DBus Library
    private @Nullable BluetoothAdapter adapter;

    // Our BT address
    private @Nullable BluetoothAddress adapterAddress;

    private boolean lazyScan;

    private final Consumer<String> deviceRemovedListener = this::onDeviceRemoved;
    private final Consumer<String> adapterRemovedListener = this::onAdapterRemoved;

    private boolean removalListenersRegistered;

    private @Nullable ScheduledFuture<?> discoveryJob;

    private final DeviceManagerFactory deviceManagerFactory;

    /**
     * Constructor
     *
     * @param bridge the bridge definition for this handler
     */
    public BlueZBridgeHandler(Bridge bridge, DeviceManagerFactory deviceManagerFactory) {
        super(bridge);
        this.deviceManagerFactory = deviceManagerFactory;
    }

    @Override
    public void initialize() {
        super.initialize();

        // Load configuration
        final BlueZAdapterConfiguration configuration = getConfigAs(BlueZAdapterConfiguration.class);
        String addr = configuration.address;
        if (addr != null) {
            this.adapterAddress = new BluetoothAddress(addr.toUpperCase());
        } else {
            // If configuration does not contain adapter address to use, exit with error.
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "address not set");
            return;
        }
        this.lazyScan = configuration.lazyScan;

        logger.debug("Creating BlueZ adapter with address '{}'", adapterAddress);
        updateStatus(ThingStatus.UNKNOWN, "Initializing");
        deviceManagerFactory.getPropertiesChangedHandler().addListener(this);
        discoveryJob = scheduler.scheduleWithFixedDelay(this::initializeAndRefreshDevices, 5, 10, TimeUnit.SECONDS);
    }

    @Override
    public void dispose() {
        deviceManagerFactory.getPropertiesChangedHandler().removeListener(this);
        DeviceManagerWrapper deviceManager = deviceManagerFactory.getDeviceManager();
        if (deviceManager != null && removalListenersRegistered) {
            deviceManager.unregisterDeviceRemovedListener(deviceRemovedListener);
            deviceManager.unregisterAdapterRemovedListener(adapterRemovedListener);
            removalListenersRegistered = false;
        }
        logger.debug("Termination of DBus BlueZ handler");

        Future<?> job = discoveryJob;
        if (job != null) {
            job.cancel(true);
            discoveryJob = null;
        }

        BluetoothAdapter adapter = this.adapter;
        if (adapter != null) {
            try {
                adapter.stopDiscovery();
            } catch (DBusExecutionException e) {
                logger.debug("Failed to stop discovery on adapter during disposal", e);
            }
            this.adapter = null;
        }

        super.dispose();
    }

    private @Nullable BluetoothAdapter prepareAdapter(DeviceManagerWrapper deviceManager) {
        if (!deviceManager.isBluezAvailable()) {
            // a cached adapter is stale once bluetoothd is gone, so look it up again when it returns
            adapter = null;
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "BlueZ is not running");
            return null;
        }
        // next lets check if we can find our adapter in the manager.
        BluetoothAdapter localAdapter = adapter;
        if (localAdapter == null) {
            BluetoothAddress localAddress = adapterAddress;
            if (localAddress != null) {
                localAdapter = adapter = deviceManager.getAdapter(localAddress);
            } else {
                updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "No adapter address provided");
                return null;
            }
        }
        if (localAdapter == null) {
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR,
                    "Native adapter could not be found for address '" + adapterAddress + "'");
            return null;
        }
        // now lets confirm that the adapter is powered
        if (!localAdapter.isPowered()) {
            localAdapter.setPowered(true);
            // give the device some time to power on
            updateStatus(ThingStatus.OFFLINE, "Adapter is not powered, attempting to turn on...");
            return null;
        }

        Map<String, Variant<?>> filter = new HashMap<>();
        filter.put("DuplicateData", new Variant<>(true));
        try {
            localAdapter.setDiscoveryFilter(filter);
        } catch (BluezInvalidArgumentsException | BluezFailedException | BluezNotSupportedException
                | BluezNotReadyException e) {
            throw new DBusExecutionException("failed to set the discovery filter", e);
        }

        // now lets make sure that discovery is turned on
        if (!localAdapter.startDiscovery()) {
            updateStatus(ThingStatus.OFFLINE, "Trying to start discovery");
            return null;
        }
        return localAdapter;
    }

    private void initializeAndRefreshDevices() {
        logger.debug("initializeAndRefreshDevice()");

        try {
            // first check if the device manager is ready
            DeviceManagerWrapper deviceManager = deviceManagerFactory.getDeviceManager();
            if (deviceManager == null) {
                updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Bluez DeviceManager not available yet.");
                return;
            }

            deviceManager.setLazyScan(this.lazyScan);

            if (!removalListenersRegistered) {
                deviceManager.registerDeviceRemovedListener(deviceRemovedListener);
                deviceManager.registerAdapterRemovedListener(adapterRemovedListener);
                removalListenersRegistered = true;
            }

            BluetoothAdapter localAdapter = prepareAdapter(deviceManager);
            if (localAdapter == null) {
                // adapter isn't prepared yet
                return;
            }

            // now lets refresh devices
            List<BluetoothDevice> bluezDevices = deviceManager.getDevices(localAdapter);
            logger.debug("Found {} Bluetooth devices.", bluezDevices.size());
            for (BluetoothDevice bluezDevice : bluezDevices) {
                // getAddress() reads the property from BlueZ on every call and returns null if that fails, for example
                // when BlueZ has removed the device in the meantime, so read it only once.
                String address = bluezDevice.getAddress();
                if (address == null) {
                    continue;
                }
                BlueZBluetoothDevice device = getDevice(new BluetoothAddress(address));
                device.updateBlueZDevice(bluezDevice);
                deviceDiscovered(device);
            }
            updateStatus(ThingStatus.ONLINE);
        } catch (Exception ex) {
            // don't know what kind of exception the bluez library might throw at us so lets catch them here so our
            // scheduler loop doesn't get terminated
            logger.warn("Unknown exception", ex);
            updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, ex.getMessage());
        }
    }

    /**
     * Temporarily stops the adapter's discovery. BlueZ's {@code Device.Connect()} is unreliable
     * (slow / blocking) while the adapter is actively discovering, so callers pause discovery around
     * a connect attempt. Discovery is automatically resumed by the periodic
     * {@link #initializeAndRefreshDevices()} job (every 10s), which calls {@code startDiscovery()}.
     */
    public void stopDiscovery() {
        BluetoothAdapter localAdapter = this.adapter;
        if (localAdapter != null) {
            try {
                if (Boolean.TRUE.equals(localAdapter.isDiscovering())) {
                    localAdapter.stopDiscovery();
                    logger.debug("Paused discovery for a connect attempt");
                }
            } catch (RuntimeException ex) {
                logger.debug("Failed to pause discovery", ex);
            }
        }
    }

    /**
     * Invoked (via {@link DeviceManagerWrapper#registerDeviceRemovedListener}) when BlueZ removes a
     * device object, with that device's DBus object path. A removal means any connection to the
     * device is gone and its cached GATT state is invalid — but the {@code Connected=false}
     * PropertiesChanged signal can be missed under continuous discovery, leaving the device's handler
     * stuck believing it is still connected. Wrap it as a {@link DeviceRemovedEvent} and route it
     * through the same adapter-filtered dispatch as every other BlueZ event, so the matching
     * {@link BlueZBluetoothDevice} resets its state and the reconnect job can recover.
     *
     * @param dbusPath the removed device's DBus object path, e.g. {@code /org/bluez/hci0/dev_AA_BB_CC_DD_EE_FF}
     */
    private void onDeviceRemoved(String dbusPath) {
        onDBusBlueZEvent(new DeviceRemovedEvent(dbusPath));
    }

    /**
     * Invoked (via {@link DeviceManagerWrapper#registerAdapterRemovedListener}) when BlueZ removes an
     * adapter object, with that adapter's DBus object path (e.g. {@code /org/bluez/hci0}) — typically
     * a USB BT dongle being unplugged. Wrap it as an {@link AdapterRemovedEvent} and route it through
     * the same adapter-filtered dispatch as every other BlueZ event.
     *
     * @param dbusPath the removed adapter's DBus object path
     */
    private void onAdapterRemoved(String dbusPath) {
        onDBusBlueZEvent(new AdapterRemovedEvent(dbusPath));
    }

    @Override
    public @Nullable BluetoothAddress getAddress() {
        return adapterAddress;
    }

    @Override
    protected BlueZBluetoothDevice createDevice(BluetoothAddress address) {
        logger.debug("createDevice {}", address);
        return new BlueZBluetoothDevice(this, address);
    }

    @Override
    public void onDBusBlueZEvent(BlueZEvent event) {
        BluetoothAdapter localAdapter = this.adapter;
        String adapterName = event.getAdapterName();
        if (adapterName == null || localAdapter == null) {
            // We cannot be sure that this event concerns this adapter.. So ignore message
            return;
        }
        String localName = localAdapter.getDeviceName();

        if (!adapterName.equals(localName)) {
            // does not concern this adapter
            return;
        }

        BluetoothAddress address = event.getDevice();

        if (address != null) {
            // now lets forward the event to the corresponding bluetooth device
            BlueZBluetoothDevice device = getDevice(address);
            event.dispatch(device);
        } else {
            // adapter-scoped event (no device in the path), e.g. adapter removed - handle it here
            event.dispatch(this);
        }
    }

    @Override
    public void onAdapterRemoved(AdapterRemovedEvent event) {
        logger.debug("BlueZ removed our adapter {}; resetting adapter and all of its devices", adapterAddress);
        // Drop the cached adapter proxy so the next refresh re-resolves a live one when the adapter
        // (e.g. a USB dongle) reappears - reusing a stale proxy is the core adapter-staleness bug.
        this.adapter = null;
        // Cascade the reset to every device under this adapter. BlueZ does not reliably emit a
        // per-device InterfacesRemoved before removing the adapter, so the devices would otherwise
        // stay stuck believing they are still connected.
        forEachDevice(BlueZBluetoothDevice::resetForRemoval);
        updateStatus(ThingStatusDetail.COMMUNICATION_ERROR, "Adapter removed");
    }

    @Override
    public void onDiscoveringChanged(AdapterDiscoveringChangedEvent event) {
        // do nothing for now
    }

    @Override
    public void onPoweredChange(AdapterPoweredChangedEvent event) {
        // do nothing for now
    }
}
