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

import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.freeathome.internal.datamodel.FreeAtHomeDeviceDescription;
import org.openhab.binding.freeathome.internal.handler.FreeAtHomeBridgeHandler;
import org.openhab.binding.freeathome.internal.util.FreeAtHomeHttpCommunicationException;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link FreeAtHomeDiscoveryService} is responsible for performing discovery of things
 *
 * @author Andras Uhrin - Initial contribution
 */
@NonNullByDefault
public class FreeAtHomeDiscoveryService extends AbstractThingHandlerDiscoveryService<FreeAtHomeBridgeHandler> {

    private final Logger logger = LoggerFactory.getLogger(FreeAtHomeDiscoveryService.class);
    private @Nullable ScheduledFuture<?> backgroundDiscoveryJob = null;

    private static final int SCAN_TIMEOUT = 90;
    private static final long BACKGROUND_DISCOVERY_DELAY = 1L;
    // The inbox receives results asynchronously, an immediate cleanup could overtake the last one
    private static final long INBOX_CLEANUP_DELAY = 5L;
    private volatile @Nullable DeviceScan currentScan;

    private class DeviceScan implements Runnable {
        @Override
        public void run() {
            Instant scanStart = getTimestampOfLastScan();
            ThingUID bridgeUID = thingHandler.getThing().getUID();

            try {
                Iterator<String> deviceIds = thingHandler.getDeviceDeviceList().iterator();
                boolean allDevicesDescribed = deviceIds.hasNext();

                while (deviceIds.hasNext() && equals(currentScan)) {
                    FreeAtHomeDeviceDescription device;
                    try {
                        device = thingHandler.getFreeatHomeDeviceDescription(deviceIds.next());
                    } catch (FreeAtHomeHttpCommunicationException e) {
                        logger.debug("Device skipped in discovery: {}", e.getMessage());
                        allDevicesDescribed = false;
                        continue;
                    }

                    ThingUID uid = new ThingUID(FreeAtHomeBindingConstants.DEVICE_TYPE_UID, bridgeUID, device.deviceId);
                    Map<String, Object> properties = new HashMap<>(1);
                    properties.put("deviceId", device.deviceId);
                    properties.put("interface", device.interfaceType);

                    String deviceLabel = device.deviceLabel;

                    DiscoveryResult discoveryResult = DiscoveryResultBuilder.create(uid).withLabel(deviceLabel)
                            .withRepresentationProperty("deviceId").withBridge(bridgeUID).withProperties(properties)
                            .build();

                    thingDiscovered(discoveryResult);

                    logger.debug("Thing discovered - DeviceId: {} - Device label: {}", device.getDeviceId(),
                            device.getDeviceLabel());
                }

                if (!deviceIds.hasNext() && allDevicesDescribed) {
                    scheduler.schedule(() -> removeOlderResults(scanStart, bridgeUID), INBOX_CLEANUP_DELAY,
                            TimeUnit.SECONDS);
                }
            } catch (FreeAtHomeHttpCommunicationException e) {
                logger.debug("Communication error in device discovery with the bridge {}: {}",
                        thingHandler.getThing().getLabel(), e.getMessage());
            } catch (RuntimeException e) {
                logger.debug("Scanning interrupted");
            } finally {
                stopScan(this);
            }
        }
    }

    public FreeAtHomeDiscoveryService(int timeout) {
        super(FreeAtHomeBridgeHandler.class, Set.of(FreeAtHomeBindingConstants.DEVICE_TYPE_UID), timeout, false);
    }

    public FreeAtHomeDiscoveryService() {
        this(SCAN_TIMEOUT);
    }

    FreeAtHomeDiscoveryService(ScheduledExecutorService scheduler) {
        super(scheduler, FreeAtHomeBridgeHandler.class, Set.of(FreeAtHomeBindingConstants.DEVICE_TYPE_UID),
                SCAN_TIMEOUT, false, null, null);
    }

    @Override
    protected synchronized void startScan() {
        if (backgroundDiscoveryJob == null) {
            DeviceScan scan = new DeviceScan();
            currentScan = scan;
            backgroundDiscoveryJob = scheduler.schedule(scan, BACKGROUND_DISCOVERY_DELAY, TimeUnit.SECONDS);
        }
    }

    private synchronized void stopScan(DeviceScan scan) {
        if (scan.equals(currentScan)) {
            stopScan();
        }
    }

    @Override
    protected synchronized void stopScan() {
        super.stopScan();

        currentScan = null;

        ScheduledFuture<?> localDiscoveryJob = backgroundDiscoveryJob;

        if (localDiscoveryJob != null) {
            localDiscoveryJob.cancel(true);
        }

        backgroundDiscoveryJob = null;
    }
}
