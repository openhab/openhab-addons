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
package org.openhab.binding.churchtoolsheating.internal;

import java.util.HashMap;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.config.discovery.AbstractDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link ChurchToolsDiscoveryService} discovers rooms from ChurchTools resources.
 *
 * @author itseogo - Initial contribution
 */
@NonNullByDefault
public class ChurchToolsDiscoveryService extends AbstractDiscoveryService {

    private final Logger logger = LoggerFactory.getLogger(ChurchToolsDiscoveryService.class);
    private final ChurchToolsAPI api;
    private final ThingUID bridgeUID;
    private final @Nullable Integer filterTypeId;

    public ChurchToolsDiscoveryService(ThingUID bridgeUID, ChurchToolsAPI api, @Nullable Integer filterTypeId) {
        super(Set.of(ChurchToolsHeatingBindingConstants.THING_TYPE_ROOM_HEATER), 10, true);
        this.api = api;
        this.bridgeUID = bridgeUID;
        this.filterTypeId = filterTypeId;
    }

    public void start() {
        super.activate(new HashMap<>());
    }

    public void stop() {
        super.deactivate();
    }

    public void triggerScan() {
        startScan();
    }

    @Override
    protected void startScan() {
        try {
            List<ChurchToolsAPI.Resource> resources = api.getResources(filterTypeId);
            for (ChurchToolsAPI.Resource res : resources) {
                ThingUID uid = new ThingUID(ChurchToolsHeatingBindingConstants.THING_TYPE_ROOM_HEATER, bridgeUID,
                        String.valueOf(res.id));
                DiscoveryResult result = DiscoveryResultBuilder.create(uid).withProperty("resourceId", res.id)
                        .withLabel("Raum: " + res.name).withBridge(bridgeUID).build();
                thingDiscovered(result);
            }
        } catch (Exception e) {
            logger.warn("Failed to discover ChurchTools resources: {}", e.getMessage(), e);
        }
    }
}
