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
package org.openhab.binding.ecoflow.internal.discovery;

import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.THING_TYPE_DELTA2;
import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.THING_TYPE_DELTA2MAX;
import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.THING_TYPE_POWERSTREAM;
import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.THING_TYPE_STREAM_AC;
import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.THING_TYPE_STREAM_MAX;
import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.THING_TYPE_STREAM_MICROINVERTER;
import static org.openhab.binding.ecoflow.internal.EcoflowBindingConstants.THING_TYPE_STREAM_PRO_ULTRA;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecoflow.internal.api.EcoflowApi;
import org.openhab.binding.ecoflow.internal.api.EcoflowApiException;
import org.openhab.binding.ecoflow.internal.api.dto.response.DeviceListResponseEntry;
import org.openhab.binding.ecoflow.internal.handler.EcoflowApiHandler;
import org.openhab.binding.ecoflow.internal.util.SchedulerTask;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link EcoflowDeviceDiscoveryService} is used for discovering devices registered in the cloud account.
 *
 * @author Danny Baumann - Initial contribution
 * @author Thomas Foks - Discovery of devices without product name
 */
@NonNullByDefault
@Component(scope = ServiceScope.PROTOTYPE, service = DiscoveryService.class, configurationPid = "discovery.ecoflow")
public class EcoflowDeviceDiscoveryService extends AbstractThingHandlerDiscoveryService<EcoflowApiHandler> {
    private final Logger logger = LoggerFactory.getLogger(EcoflowDeviceDiscoveryService.class);

    private static final int DISCOVER_TIMEOUT_SECONDS = 10;

    private static final Map<String, ThingTypeUID> PRODUCT_NAME_TO_THING_TYPE = Map.ofEntries(
            Map.entry("DELTA 2", THING_TYPE_DELTA2), Map.entry("DELTA 2 Max", THING_TYPE_DELTA2MAX),
            Map.entry("PowerStream", THING_TYPE_POWERSTREAM),
            Map.entry("STREAM Microinverter", THING_TYPE_STREAM_MICROINVERTER),
            Map.entry("STREAM AC", THING_TYPE_STREAM_AC), Map.entry("STREAM Max", THING_TYPE_STREAM_MAX),
            Map.entry("STREAM Pro", THING_TYPE_STREAM_PRO_ULTRA),
            Map.entry("STREAM AC Pro", THING_TYPE_STREAM_PRO_ULTRA),
            Map.entry("STREAM Ultra", THING_TYPE_STREAM_PRO_ULTRA),
            Map.entry("STREAM Ultra (US)", THING_TYPE_STREAM_PRO_ULTRA),
            Map.entry("STREAM Ultra X", THING_TYPE_STREAM_PRO_ULTRA));

    // Serial number prefixes for devices whose device list entry lacks a product name. BK01 was observed on a micro
    // inverter and BK41 is shown for the STREAM Max in the EcoFlow developer documentation. The others are used
    // consistently by several community projects, e.g. ecoflow-energy-ha (documentation/entities/stream.md).
    private static final Map<String, String> SERIAL_PREFIX_TO_PRODUCT_NAME = Map.of("BK01", "STREAM Microinverter",
            "BK11", "STREAM Ultra", "BK12", "STREAM Pro", "BK31", "STREAM AC Pro", "BK41", "STREAM Max", "BK51",
            "STREAM AC", "BK61", "STREAM Ultra X");

    private @Nullable EcoflowApi api = null;
    private final SchedulerTask onDemandScanTask = new SchedulerTask(scheduler, logger, "OnDemandScan",
            this::scanForDevices);
    private final SchedulerTask backgroundScanTask = new SchedulerTask(scheduler, logger, "BackgroundScan",
            this::scanForDevices);

    public EcoflowDeviceDiscoveryService() {
        super(EcoflowApiHandler.class, Set.copyOf(PRODUCT_NAME_TO_THING_TYPE.values()), DISCOVER_TIMEOUT_SECONDS,
                false);
    }

    @Override
    public void initialize() {
        thingHandler.setDiscoveryService(this);
        super.initialize();
    }

    @Override
    protected synchronized void startBackgroundDiscovery() {
        stopBackgroundDiscovery();
        backgroundScanTask.scheduleRecurring(1, TimeUnit.MINUTES, true);
    }

    @Override
    protected synchronized void stopBackgroundDiscovery() {
        backgroundScanTask.cancel();
    }

    public synchronized void startScanningWithApi(EcoflowApi api) {
        this.api = api;
        onDemandScanTask.cancel();
        startScan();
    }

    @Override
    public synchronized void startScan() {
        logger.debug("Starting Ecoflow discovery scan");
        onDemandScanTask.submit();
    }

    @Override
    public synchronized void stopScan() {
        logger.debug("Stopping Ecoflow discovery scan");
        onDemandScanTask.cancel();
        super.stopScan();
    }

    private void scanForDevices() {
        final EcoflowApi api = this.api;
        if (api == null) {
            return;
        }
        Instant timestampOfLastScan = getTimestampOfLastScan();
        try {
            List<DeviceListResponseEntry> devices = api.getDeviceList();
            logger.debug("Ecoflow discovery found {} devices", devices.size());
            for (DeviceListResponseEntry device : devices) {
                deviceDiscovered(device);
            }
            for (Thing thing : thingHandler.getThing().getThings()) {
                String serial = thing.getUID().getId();
                if (!devices.stream().anyMatch(d -> serial.equals(d.serialNumber))) {
                    thingRemoved(thing.getUID());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (EcoflowApiException e) {
            logger.debug("Could not retrieve devices from Ecoflow API", e);
        } finally {
            removeOlderResults(timestampOfLastScan);
        }
    }

    private void deviceDiscovered(DeviceListResponseEntry device) {
        Optional<String> productName = resolveProductName(device);
        ThingTypeUID thingTypeUID = productName.map(PRODUCT_NAME_TO_THING_TYPE::get).orElse(null);
        if (thingTypeUID == null) {
            logger.debug("Found device {} named {} with unhandled product type {}", device.serialNumber,
                    device.deviceName, device.productName);
            return;
        }

        final String deviceName = device.deviceName;
        String label = deviceName != null ? deviceName : productName.get();
        ThingUID thingUID = new ThingUID(thingTypeUID, thingHandler.getThing().getUID(), device.serialNumber);
        DiscoveryResult discoveryResult = DiscoveryResultBuilder.create(thingUID)
                .withBridge(thingHandler.getThing().getUID()).withLabel(label)
                .withProperty(Thing.PROPERTY_SERIAL_NUMBER, device.serialNumber)
                .withProperty(Thing.PROPERTY_MODEL_ID, productName.get())
                .withRepresentationProperty(Thing.PROPERTY_SERIAL_NUMBER).build();
        thingDiscovered(discoveryResult);
    }

    /**
     * Determines the product name of a device. Newer devices (e.g. the STREAM series) report no product name or an
     * empty one in the device list, so fall back to the serial number prefix and then to the device name. The device
     * name is localized by the EcoFlow app (e.g. 'STREAM Mikro-Wechselrichter-2013' for German accounts) and can be
     * changed by the user, so it is only used if the serial number prefix is unknown.
     */
    private Optional<String> resolveProductName(DeviceListResponseEntry device) {
        final String productName = device.productName;
        if (productName != null && !productName.isBlank()) {
            return Optional.of(productName);
        }
        Optional<String> bySerial = SERIAL_PREFIX_TO_PRODUCT_NAME.entrySet().stream()
                .filter(e -> device.serialNumber.startsWith(e.getKey())).map(Map.Entry::getValue).findFirst();
        if (bySerial.isPresent()) {
            return bySerial;
        }
        final String deviceName = device.deviceName;
        if (deviceName != null) {
            // Use the longest matching prefix, so e.g. 'STREAM AC Pro' wins over 'STREAM AC'
            return PRODUCT_NAME_TO_THING_TYPE.keySet().stream().filter(deviceName::startsWith)
                    .max(Comparator.comparingInt(String::length));
        }
        return Optional.empty();
    }
}
