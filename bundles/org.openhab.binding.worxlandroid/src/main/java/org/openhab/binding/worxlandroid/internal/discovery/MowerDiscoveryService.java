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
package org.openhab.binding.worxlandroid.internal.discovery;

import static org.openhab.binding.worxlandroid.internal.WorxLandroidBindingConstants.*;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.worxlandroid.internal.WorxLandroidBindingConstants;
import org.openhab.binding.worxlandroid.internal.api.WebApiException;
import org.openhab.binding.worxlandroid.internal.api.dto.ProductItemStatus;
import org.openhab.binding.worxlandroid.internal.handler.WorxLandroidBridgeHandler;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link MowerDiscoveryService} automatically discovers mowers from the Positec cloud account
 * as soon as the bridge comes online, and also supports manual scans.
 *
 * @author Nils Billing - Initial contribution
 * @author Gaël L'hopital - Added representation property and serialNumber configuration element
 * @author Pauli Anttila - Migrated to AbstractThingHandlerDiscoveryService with automatic bridge push
 */
@Component(scope = ServiceScope.PROTOTYPE, service = MowerDiscoveryService.class)
@NonNullByDefault
public class MowerDiscoveryService extends AbstractThingHandlerDiscoveryService<WorxLandroidBridgeHandler> {
    private static final int SEARCH_TIME_SEC = 20;

    private final Logger logger = LoggerFactory.getLogger(MowerDiscoveryService.class);

    public MowerDiscoveryService() {
        super(WorxLandroidBridgeHandler.class, WorxLandroidBindingConstants.SUPPORTED_THING_TYPES, SEARCH_TIME_SEC,
                true);
    }

    @Override
    public void initialize() {
        thingHandler.setDiscoveryListener(this::discoverMowers);
        super.initialize();
        List<ProductItemStatus> cached = thingHandler.getCachedDevices();
        if (!cached.isEmpty()) {
            discoverMowers(cached);
        }
    }

    @Override
    public void dispose() {
        thingHandler.setDiscoveryListener(null);
        super.dispose();
    }

    public void discoverMowers(List<ProductItemStatus> devices) {
        ThingUID bridgeUID = thingHandler.getThing().getUID();
        String vendor = thingHandler.getCloudType().getVendorName();
        for (ProductItemStatus mower : devices) {
            String serial = mower.serialNumber != null ? mower.serialNumber : "";
            String thingId = mower.id != null && !mower.id.isBlank() ? mower.id : serial;
            if (serial.isBlank() || thingId.isBlank()) {
                continue;
            }
            String label = mower.name != null && !mower.name.isBlank() ? mower.name : vendor + " " + serial;
            DiscoveryResultBuilder builder = DiscoveryResultBuilder
                    .create(new ThingUID(THING_TYPE_MOWER, bridgeUID, thingId))
                    .withRepresentationProperty(SERIAL_NUMBER).withLabel(label).withProperty(SERIAL_NUMBER, serial)
                    .withProperty(Thing.PROPERTY_VENDOR, vendor).withBridge(bridgeUID);
            if (mower.macAddress != null && !mower.macAddress.isBlank()) {
                builder.withProperty(Thing.PROPERTY_MAC_ADDRESS, mower.macAddress);
            }
            DiscoveryResult discoveryResult = builder.build();
            thingDiscovered(discoveryResult);
            logger.debug("Discovered mower '{}' (serial={})", label, serial);
        }
    }

    @Override
    protected void startScan() {
        if (thingHandler.getThing().getStatus() != ThingStatus.ONLINE) {
            logger.debug("Skipping mower scan because bridge {} is not ONLINE", thingHandler.getThing().getUID());
            return;
        }
        try {
            discoverMowers(thingHandler.retrieveAllDevices());
        } catch (WebApiException exception) {
            logger.warn("Error scanning for mowers: {}", exception.getMessage());
        }
    }

    @Override
    protected void startBackgroundDiscovery() {
        List<ProductItemStatus> cached = thingHandler.getCachedDevices();
        if (!cached.isEmpty()) {
            discoverMowers(cached);
        } else if (thingHandler.getThing().getStatus() == ThingStatus.ONLINE) {
            startScan();
        }
    }
}
