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
package org.openhab.binding.bluetooth.bluez.internal;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.freedesktop.dbus.errors.UnknownObject;
import org.freedesktop.dbus.exceptions.DBusException;
import org.freedesktop.dbus.exceptions.DBusExecutionException;
import org.freedesktop.dbus.types.UInt16;
import org.openhab.binding.bluetooth.BaseBluetoothDevice;
import org.openhab.binding.bluetooth.BluetoothAddress;
import org.openhab.binding.bluetooth.BluetoothCharacteristic;
import org.openhab.binding.bluetooth.BluetoothDescriptor;
import org.openhab.binding.bluetooth.BluetoothService;
import org.openhab.binding.bluetooth.bluez.internal.events.BlueZEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.BlueZEventListener;
import org.openhab.binding.bluetooth.bluez.internal.events.CharacteristicUpdateEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.ConnectedEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.DeviceRemovedEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.ManufacturerDataEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.NameEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.RssiEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.ServiceDataEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.ServicesResolvedEvent;
import org.openhab.binding.bluetooth.bluez.internal.events.TXPowerEvent;
import org.openhab.binding.bluetooth.notification.BluetoothConnectionStatusNotification;
import org.openhab.binding.bluetooth.notification.BluetoothScanNotification;
import org.openhab.binding.bluetooth.util.RetryException;
import org.openhab.binding.bluetooth.util.RetryFuture;
import org.openhab.core.common.ThreadPoolManager;
import org.openhab.core.util.HexUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.hypfvieh.bluetooth.wrapper.BluetoothDevice;
import com.github.hypfvieh.bluetooth.wrapper.BluetoothGattCharacteristic;
import com.github.hypfvieh.bluetooth.wrapper.BluetoothGattDescriptor;
import com.github.hypfvieh.bluetooth.wrapper.BluetoothGattService;

/**
 * Implementation of BluetoothDevice for BlueZ via DBus-BlueZ API
 *
 * @author Kai Kreuzer - Initial contribution and API
 * @author Benjamin Lafois - Replaced tinyB with bluezDbus
 * @author Peter Rosenberg - Improve notifications and properties support
 *
 */
@NonNullByDefault
public class BlueZBluetoothDevice extends BaseBluetoothDevice implements BlueZEventListener {

    private final Logger logger = LoggerFactory.getLogger(BlueZBluetoothDevice.class);

    private final ScheduledExecutorService scheduler = ThreadPoolManager.getScheduledPool("bluetooth");

    private final ExecutorService connectingScheduler = ThreadPoolManager.getPool("bluez-connect");

    // Device from native lib with
    private volatile DeviceState deviceState = new DeviceState(null);

    // Bridge handler kept to allow re-resolving a stale BlueZ device object on demand.
    private final BlueZBridgeHandler bridgeHandler;

    /**
     * Constructor
     *
     * @param adapter the bridge handler through which this device is connected
     * @param address the Bluetooth address of the device
     */
    public BlueZBluetoothDevice(BlueZBridgeHandler adapter, BluetoothAddress address) {
        super(adapter, address);
        this.bridgeHandler = adapter;
        logger.debug("Creating DBusBlueZ device with address '{}'", address);
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    public synchronized void updateBlueZDevice(@Nullable BluetoothDevice blueZDevice) {
        BluetoothDevice cachedDevice = this.deviceState.device();
        if (cachedDevice != null && cachedDevice == blueZDevice) {
            // Same cached BlueZ object as last time. Normally nothing to do, but the GATT may have
            // resolved since we first saw it (e.g. a connect that completed after this object was
            // already cached). If we're connected but still have no services, fall through and
            // re-run service discovery instead of short-circuiting forever.
            if (!Boolean.TRUE.equals(cachedDevice.isConnected()) || !getServices().isEmpty()) {
                return;
            }
            logger.debug("Re-evaluating services for already-cached connected device {}", address);
            setConnectionState(ConnectionState.CONNECTED);
            discoverServices();
            return;
        } else if (cachedDevice != blueZDevice) {
            this.deviceState = new DeviceState(blueZDevice);
        }
        logger.debug("updateBlueZDevice({})", blueZDevice);

        if (blueZDevice == null) {
            return;
        }

        Short rssi = blueZDevice.getRssi();
        if (rssi != null) {
            this.rssi = rssi.intValue();
        }
        this.name = blueZDevice.getName();
        Map<UInt16, byte[]> manData = blueZDevice.getManufacturerData();
        if (manData != null) {
            manData.keySet().stream().filter(Objects::nonNull).findFirst().ifPresent((UInt16 manufacturerId) ->
            // Convert to unsigned int to match the convention in BluetoothCompanyIdentifiers
            this.manufacturer = manufacturerId.intValue() & 0xFFFF);
        }

        if (Boolean.TRUE.equals(blueZDevice.isConnected())) {
            setConnectionState(ConnectionState.CONNECTED);
        } else {
            // A fresh device object while we are not connected means the device (re)appeared and is
            // available but not in a connection. Notify DISCOVERED so the handler can connect to it
            // proactively (for alwaysConnected things) instead of waiting for the next reconnect poll.
            // This mirrors how the BlueGiga binding signals discovery.
            setConnectionState(ConnectionState.DISCOVERED);
        }

        discoverServices();
    }

    /**
     * Clean up and release memory.
     */
    @Override
    public void dispose() {
        BluetoothDevice dev = deviceState.device();
        deviceState = new DeviceState(null);
        if (dev != null) {
            if (Boolean.TRUE.equals(dev.isPaired())) {
                return;
            }

            try {
                dev.getAdapter().removeDevice(dev.getRawDevice());
            } catch (DBusException ex) {
                String exceptionMessage = ex.getMessage();
                if (exceptionMessage == null || exceptionMessage.contains("Does Not Exist")) {
                    logger.debug("Exception occurred when trying to remove inactive device '{}': {}", address,
                            ex.getMessage());
                }
                // this codeblock will only be hit when the underlying device has already
                // been removed but we don't have a way to check if that is the case beforehand
                // so we will just eat the error here.
            } catch (RuntimeException ex) {
                // try to catch any other exceptions
                logger.debug("Exception occurred when trying to remove inactive device '{}': {}", address,
                        ex.getMessage());
            }
        }
    }

    private void setConnectionState(ConnectionState state) {
        logger.debug("Update connection state for {} to {}", address, state);
        if (this.connectionState != state) {
            this.connectionState = state;
            notifyListeners(BluetoothEventType.CONNECTION_STATE, new BluetoothConnectionStatusNotification(state));
        }
    }

    /**
     * Called when BlueZ removes this device's object (ObjectManager InterfacesRemoved). The removal
     * means the connection is gone and any cached GATT services belong to a dead object; because the
     * {@code Connected=false} signal can be missed under continuous discovery, the cached state could
     * otherwise stay {@code CONNECTED} and the reconnect job would never reconnect. Drop the cached
     * device, clear services, and mark disconnected so a clean reconnect can happen once the device
     * reappears (a fresh object then arrives via {@link #updateBlueZDevice}, which notifies
     * {@code DISCOVERED} and triggers a proactive reconnect).
     */
    @Override
    public synchronized void onDeviceRemoved(DeviceRemovedEvent event) {
        logger.debug("BlueZ removed device object for {}; clearing cached state to allow reconnect", address);
        resetForRemoval();
    }

    /**
     * Drops the cached BlueZ device object and GATT services and marks the device disconnected, so a
     * clean reconnect can happen once it reappears (a fresh object then arrives via
     * {@link #updateBlueZDevice}, which notifies {@code DISCOVERED} and triggers a proactive
     * reconnect). Called both when BlueZ removes this device object directly and when the adapter it
     * lives under is removed (the bridge cascades the reset to all of its devices, since BlueZ does
     * not reliably emit a per-device removal before removing the adapter).
     */
    synchronized void resetForRemoval() {
        this.deviceState = new DeviceState(null); // see #connect for explanation
        supportedServices.clear();
        setConnectionState(ConnectionState.DISCONNECTED);
    }

    @Override
    @SuppressWarnings({ "PMD.CompareObjectsWithEquals" })
    public boolean connect() {
        // The dev == device checks below ensure that we only change connection
        // state if the device we connect is still the device backing this
        // object
        // connectionStartRunning is retained here in a local variable so that
        // in case of a device switch, the AtomicBoolean associated with the
        // correct device is used.

        DeviceState devState = this.deviceState;
        BluetoothDevice dev = devState.device();
        AtomicBoolean connectionStartRunning = devState.connectionStartRunning();

        if (dev == null) {
            return false;
        }

        logger.debug("Connect({})", dev);

        if (Boolean.FALSE.equals(dev.isConnected())) {
            if (connectionStartRunning.compareAndSet(false, true)) {
                CompletableFuture.runAsync(() -> {
                    if (dev == deviceState.device()) {
                        setConnectionState(ConnectionState.CONNECTING);
                    }
                    // BlueZ Device.Connect() is unreliable while the adapter is actively discovering
                    // (the call blocks / does not complete). Pause discovery first; the bridge's periodic
                    // refresh job resumes it shortly after.
                    bridgeHandler.stopDiscovery();
                    // This method does not block at most until the dbus-java
                    // method timeout is reached.
                    boolean ret = dev.connect();
                    logger.debug("Connect result: {}", ret);
                    ConnectionState cs1 = ret ? ConnectionState.CONNECTED : ConnectionState.DISCONNECTED;
                    logger.debug("Updating connection state after connect: {}", cs1);
                    if (dev == deviceState.device()) {
                        setConnectionState(cs1);
                    }
                }, connectingScheduler).handle((voidResult, th) -> {
                    if (th != null) {
                        logger.debug("Failed to connect", th);
                        if (dev == deviceState.device()) {
                            setConnectionState(ConnectionState.DISCONNECTED);
                        }
                    }
                    connectionStartRunning.set(false);
                    return null;
                });
            } else {
                logger.debug("Connection already in progress for {}", address);
            }
            return true;
        } else {
            logger.debug("Device was already connected");
            // we might be stuck in another state atm so we need to trigger a connected in this case
            if (dev == deviceState.device()) {
                setConnectionState(ConnectionState.CONNECTED);
            }
            return true;
        }
    }

    @Override
    public boolean disconnect() {
        BluetoothDevice dev = deviceState.device();
        if (dev != null) {
            logger.debug("Disconnecting '{}'", address);
            try {
                return dev.disconnect();
            } catch (UnknownObject exception) {
                logger.debug("Failed to disconnect the device, UnknownObject", exception);
                return false;
            }
        }
        return false;
    }

    /**
     * Returns the device's GATT services, refreshing the underlying bluez-dbus cache first if it is
     * empty while the device is connected. bluez-dbus latches its service list on the first
     * {@code getGattServices()} call and never re-queries; after a reconnect the cache can be left
     * empty, which makes every characteristic lookup fail with "characteristic is missing" even
     * though the device is connected and the GATT is resolved. Forcing a refresh here lets reads and
     * notifications recover without recreating the Thing.
     */
    private List<BluetoothGattService> getGattServicesRefreshed(BluetoothDevice dev) {
        List<BluetoothGattService> services = dev.getGattServices();
        if (services.isEmpty() && Boolean.TRUE.equals(dev.isConnected())) {
            try {
                logger.debug("GATT service cache empty while connected for {}; refreshing before lookup", address);
                dev.refreshGattServices();
                services = dev.getGattServices();
            } catch (RuntimeException ex) {
                logger.debug("Failed to refresh GATT services for {}: {}", address, ex.getMessage());
            }
        }
        return services;
    }

    private @Nullable BluetoothGattCharacteristic getDBusBlueZCharacteristicByUUIDNow(String uuid) {
        BluetoothDevice dev = deviceState.device();
        if (dev == null) {
            return null;
        }
        for (BluetoothGattService service : dev.getGattServices()) {
            for (BluetoothGattCharacteristic characteristic : service.getGattCharacteristics()) {
                if (characteristic != null && uuid.equalsIgnoreCase(characteristic.getUuid())) {
                    return characteristic;
                }
            }
        }
        return null;
    }

    private @Nullable CompletableFuture<BluetoothGattCharacteristic> getDBusBlueZCharacteristicByUUID(String uuid) {
        BluetoothDevice dev = deviceState.device();
        if (dev == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("DBusBlueZ device is not set"));
        }
        AtomicInteger atomicInteger = new AtomicInteger();
        return RetryFuture.callWithRetry(() -> {
            for (BluetoothGattService service : getGattServicesRefreshed(dev)) {
                for (BluetoothGattCharacteristic characteristic : service.getGattCharacteristics()) {
                    if (characteristic != null && uuid.equalsIgnoreCase(characteristic.getUuid())) {
                        return characteristic;
                    }
                }
            }

            if (atomicInteger.incrementAndGet() < 100) { // 100 iterations 50ms each => 5s
                throw new RetryException(50, TimeUnit.MILLISECONDS);
            }

            throw new IllegalStateException("Characteristic " + uuid + " is missing on device");
        }, scheduler);
    }

    private @Nullable BluetoothGattCharacteristic getDBusBlueZCharacteristicByDBusPath(String dBusPath) {
        BluetoothDevice dev = deviceState.device();
        if (dev == null) {
            return null;
        }
        for (BluetoothGattService service : getGattServicesRefreshed(dev)) {
            if (dBusPath.startsWith(service.getDbusPath())) {
                for (BluetoothGattCharacteristic characteristic : service.getGattCharacteristics()) {
                    if (characteristic != null && dBusPath.startsWith(characteristic.getDbusPath())) {
                        return characteristic;
                    }
                }
            }
        }
        return null;
    }

    @Override
    public CompletableFuture<@Nullable Void> enableNotifications(BluetoothCharacteristic characteristic) {
        BluetoothDevice dev = deviceState.device();
        if (dev == null || Boolean.FALSE.equals(dev.isConnected())) {
            return CompletableFuture
                    .failedFuture(new IllegalStateException("DBusBlueZ device is not set or not connected"));
        }

        return getDBusBlueZCharacteristicByUUID(characteristic.getUuid().toString())
                .thenCompose(c -> RetryFuture.callWithRetry(() -> {
                    try {
                        c.startNotify();
                    } catch (DBusExecutionException e) {
                        String exceptionMessage = e.getMessage();
                        if (exceptionMessage != null && exceptionMessage.contains("Already notifying")) {
                            return null;
                        } else if (exceptionMessage != null && exceptionMessage.contains("In Progress")) {
                            // let's retry in half a second
                            throw new RetryException(500, TimeUnit.MILLISECONDS);
                        } else {
                            logger.warn("Exception occurred while activating notifications on '{}'", address, e);
                            throw e;
                        }
                    }
                    ;
                    return null;
                }, scheduler));
    }

    @Override
    public CompletableFuture<@Nullable Void> writeCharacteristic(BluetoothCharacteristic characteristic, byte[] value) {
        logger.debug("writeCharacteristic()");

        BluetoothDevice dev = deviceState.device();
        if (dev == null || Boolean.FALSE.equals(dev.isConnected())) {
            return CompletableFuture
                    .failedFuture(new IllegalStateException("DBusBlueZ device is not set or not connected"));
        }

        return getDBusBlueZCharacteristicByUUID(characteristic.getUuid().toString())
                .thenCompose(c -> RetryFuture.callWithRetry(() -> {
                    try {
                        c.writeValue(value, null);
                        return null;
                    } catch (DBusException e) {
                        logger.debug("Exception occurred when trying to write characteristic '{}': {}",
                                characteristic.getUuid(), e.getMessage());
                        throw e;
                    }
                }, scheduler));
    }

    @Override
    public void onDBusBlueZEvent(BlueZEvent event) {
        logger.debug("Unsupported event: {}", event);
    }

    @Override
    public void onServicesResolved(ServicesResolvedEvent event) {
        logger.debug("onServicesResolved: {}", event.isResolved());
        if (event.isResolved()) {
            // Populate our service/characteristic list from the now-resolved GATT and notify
            // listeners. BlueZ can deliver ServicesResolved=true while our own supportedServices list
            // is still empty (e.g. right after a reconnect, before discoverServices() has run); firing
            // SERVICES_DISCOVERED then makes listeners (e.g. the generic handler's channel builder) run
            // against an empty list and miss every characteristic. discoverServices() populates the
            // list and fires SERVICES_DISCOVERED once the GATT is resolved with services present -
            // including on a reconnect where the list is unchanged - so it is the correct trigger here.
            discoverServices();
        }
    }

    @Override
    public void onNameUpdate(NameEvent event) {
        BluetoothScanNotification notification = new BluetoothScanNotification();
        notification.setDeviceName(event.getName());
        notifyListeners(BluetoothEventType.SCAN_RECORD, notification);
    }

    @Override
    public void onManufacturerDataUpdate(ManufacturerDataEvent event) {
        event.getData().forEach((key, value) -> {
            BluetoothScanNotification notification = new BluetoothScanNotification();
            byte[] data = new byte[value.length + 2];
            data[0] = (byte) (key & 0xFF);
            data[1] = (byte) (key >>> 8);

            System.arraycopy(value, 0, data, 2, value.length);

            if (logger.isDebugEnabled()) {
                logger.debug("Received manufacturer data for '{}': {}", address, HexUtils.bytesToHex(data, " "));
            }

            notification.setManufacturerData(data);
            notifyListeners(BluetoothEventType.SCAN_RECORD, notification);
        });
    }

    @Override
    public void onServiceDataUpdate(ServiceDataEvent event) {
        BluetoothScanNotification notification = new BluetoothScanNotification();
        notification.setServiceData(event.getData());
        notifyListeners(BluetoothEventType.SCAN_RECORD, notification);
    }

    @Override
    public void onTxPowerUpdate(TXPowerEvent event) {
        this.txPower = (int) event.getTxPower();
    }

    @Override
    public void onCharacteristicNotify(CharacteristicUpdateEvent event) {
        // Here it is a bit special - as the event is linked to the DBUS path, not characteristic UUID.
        // So we need to find the characteristic by its DBUS path.
        BluetoothGattCharacteristic characteristic = getDBusBlueZCharacteristicByDBusPath(event.getDbusPath());
        if (characteristic == null) {
            logger.debug("Received a notification for a characteristic not found on device.");
            return;
        }
        BluetoothCharacteristic c = getCharacteristic(UUID.fromString(characteristic.getUuid()));
        if (c != null) {
            notifyListeners(BluetoothEventType.CHARACTERISTIC_UPDATED, c, event.getData());
        }
    }

    @Override
    public void onRssiUpdate(RssiEvent event) {
        int rssiTmp = event.getRssi();
        this.rssi = rssiTmp;
        BluetoothScanNotification notification = new BluetoothScanNotification();
        notification.setRssi(rssiTmp);
        notifyListeners(BluetoothEventType.SCAN_RECORD, notification);
    }

    @Override
    public void onConnectedStatusUpdate(ConnectedEvent event) {
        if (event.isConnected() && deviceState.connectionStartRunning().get()) {
            // Reads fail until BlueZ's Connect() has returned
            logger.debug("Link to {} is up, waiting for the running connect to complete", address);
            return;
        }
        setConnectionState(event.isConnected() ? ConnectionState.CONNECTED : ConnectionState.DISCONNECTED);
    }

    @Override
    public boolean discoverServices() {
        BluetoothDevice dev = deviceState.device();
        if (dev == null) {
            return false;
        }
        // bluez-dbus caches the GATT service list: getGattServices() latches `servicesDiscovered`
        // true on its first call and never re-queries afterwards. The bridge's periodic refresh
        // calls this before the device is connected, so the cache gets latched EMPTY and stays
        // empty even after a later connect resolves the GATT. Whenever BlueZ reports the device
        // connected but our cached service list is empty, force a re-query. (We don't gate on
        // isServicesResolved(): that property is not always surfaced by the wrapper even when the
        // GATT is in fact resolved, and refreshGattServices() is a harmless no-op when it isn't.)
        try {
            if (dev.getGattServices().isEmpty() && Boolean.TRUE.equals(dev.isConnected())) {
                logger.debug("GATT service cache is empty while connected for {}; refreshing", address);
                dev.refreshGattServices();
            }
        } catch (RuntimeException ex) {
            logger.debug("Failed to refresh GATT services for {}: {}", address, ex.getMessage());
        }
        if (dev.getGattServices().size() > getServices().size()) {
            for (BluetoothGattService dBusBlueZService : dev.getGattServices()) {
                BluetoothService service = new BluetoothService(UUID.fromString(dBusBlueZService.getUuid()),
                        dBusBlueZService.isPrimary());
                for (BluetoothGattCharacteristic dBusBlueZCharacteristic : dBusBlueZService.getGattCharacteristics()) {
                    BluetoothCharacteristic characteristic = new BluetoothCharacteristic(
                            UUID.fromString(dBusBlueZCharacteristic.getUuid()), 0);
                    convertCharacteristicProperties(dBusBlueZCharacteristic, characteristic);

                    for (BluetoothGattDescriptor dBusBlueZDescriptor : dBusBlueZCharacteristic.getGattDescriptors()) {
                        BluetoothDescriptor descriptor = new BluetoothDescriptor(characteristic,
                                UUID.fromString(dBusBlueZDescriptor.getUuid()), 0);
                        characteristic.addDescriptor(descriptor);
                    }
                    service.addCharacteristic(characteristic);
                }
                addService(service);
            }
        }
        // Notify whenever the GATT is resolved with services present, not only when our list just
        // grew. On a reconnect BlueZ re-fires ServicesResolved=true while our supportedServices map
        // is already fully populated from the previous connection (it is only cleared on object
        // removal), so the "grew" check above is false. Consumers such as ConnectedBluetoothHandler
        // re-arm their notifications/polling off SERVICES_DISCOVERED, so swallowing it here leaves the
        // Thing online but silent after every reconnect. The notification is idempotent for listeners.
        if (!getServices().isEmpty()) {
            notifyListeners(BluetoothEventType.SERVICES_DISCOVERED);
        }
        return true;
    }

    /**
     * Convert the flags of BluetoothGattCharacteristic to the int bitset used by BluetoothCharacteristic.
     *
     * @param dBusBlueZCharacteristic source characteristic to read the flags from
     * @param characteristic destination characteristic to write to properties to
     */
    private void convertCharacteristicProperties(BluetoothGattCharacteristic dBusBlueZCharacteristic,
            BluetoothCharacteristic characteristic) {
        int properties = 0;

        for (String property : dBusBlueZCharacteristic.getFlags()) {
            switch (property) {
                case "broadcast":
                    properties |= BluetoothCharacteristic.PROPERTY_BROADCAST;
                    break;
                case "read":
                    properties |= BluetoothCharacteristic.PROPERTY_READ;
                    break;
                case "write-without-response":
                    properties |= BluetoothCharacteristic.PROPERTY_WRITE_NO_RESPONSE;
                    break;
                case "write":
                    properties |= BluetoothCharacteristic.PROPERTY_WRITE;
                    break;
                case "notify":
                    properties |= BluetoothCharacteristic.PROPERTY_NOTIFY;
                    break;
                case "indicate":
                    properties |= BluetoothCharacteristic.PROPERTY_INDICATE;
                    break;
            }
        }

        characteristic.setProperties(properties);
    }

    @Override
    public CompletableFuture<byte[]> readCharacteristic(BluetoothCharacteristic characteristic) {
        BluetoothDevice dev = deviceState.device();
        if (dev == null || !Boolean.TRUE.equals(dev.isConnected())) {
            return CompletableFuture
                    .failedFuture(new IllegalStateException("DBusBlueZ device is not set or not connected"));
        }

        return getDBusBlueZCharacteristicByUUID(characteristic.getUuid().toString())
                .thenCompose(c -> RetryFuture.callWithRetry(() -> {
                    try {
                        return c.readValue(null);
                    } catch (DBusException | DBusExecutionException e) {
                        // DBusExecutionException is thrown if the value cannot be read
                        logger.debug("Exception occurred when trying to read characteristic '{}': {}",
                                characteristic.getUuid(), e.getMessage());
                        throw e;
                    }
                }, scheduler));
    }

    @Override
    public boolean isNotifying(BluetoothCharacteristic characteristic) {
        BluetoothGattCharacteristic c = getDBusBlueZCharacteristicByUUIDNow(characteristic.getUuid().toString());
        if (c != null) {
            Boolean isNotifying = c.isNotifying();
            return Objects.requireNonNullElse(isNotifying, false);
        } else {
            logger.warn("Characteristic '{}' is missing on device '{}'.", characteristic.getUuid(), address);
            return false;
        }
    }

    @Override
    public CompletableFuture<@Nullable Void> disableNotifications(BluetoothCharacteristic characteristic) {
        BluetoothDevice dev = deviceState.device();
        if (dev == null || Boolean.FALSE.equals(dev.isConnected())) {
            String message;
            if (dev == null) {
                message = "DBusBlueZ device is not set";
            } else {
                message = "DBusBlueZ device is not not connected";
            }
            return CompletableFuture.failedFuture(new IllegalStateException(message));
        }
        return getDBusBlueZCharacteristicByUUID(characteristic.getUuid().toString())
                .thenCompose(c -> RetryFuture.callWithRetry(() -> {
                    try {
                        c.stopNotify();
                    } catch (DBusExecutionException e) {
                        String exceptionMessage = e.getMessage();
                        if (exceptionMessage != null && exceptionMessage.contains("Already notifying")) {
                            return null;
                        } else if (exceptionMessage != null && exceptionMessage.contains("In Progress")) {
                            // let's retry in half a second
                            throw new RetryException(500, TimeUnit.MILLISECONDS);
                        } else {
                            logger.warn("Exception occurred while deactivating notifications on '{}'", address, e);
                            throw e;
                        }
                    }
                    return null;
                }, scheduler));
    }

    @Override
    public boolean enableNotifications(BluetoothDescriptor descriptor) {
        // Not sure if it is possible to implement this
        return false;
    }

    @Override
    public boolean disableNotifications(BluetoothDescriptor descriptor) {
        // Not sure if it is possible to implement this
        return false;
    }

    /**
     * DeviceState combines the native bluetooth device and device dependent state
     */
    private record DeviceState(@Nullable BluetoothDevice device, AtomicBoolean connectionStartRunning) {

        public DeviceState(@Nullable BluetoothDevice device) {
            this(device, new AtomicBoolean());
        }
    }
}
