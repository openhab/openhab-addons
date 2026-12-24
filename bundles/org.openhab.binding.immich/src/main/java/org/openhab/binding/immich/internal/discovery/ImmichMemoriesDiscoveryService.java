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
package org.openhab.binding.immich.internal.discovery;

import static org.openhab.binding.immich.internal.ImmichBindingConstants.MEMORIES_THING_ID;
import static org.openhab.binding.immich.internal.ImmichBindingConstants.THING_TYPE_MEMORIES;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.immich.internal.handler.ImmichServerHandler;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.ServiceScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Discovers the on-this-day memories thing for a configured Immich server.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = ImmichMemoriesDiscoveryService.class)
@NonNullByDefault
public class ImmichMemoriesDiscoveryService extends AbstractThingHandlerDiscoveryService<ImmichServerHandler> {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_MEMORIES);
    private static final int DISCOVERY_TIMEOUT_SECONDS = 5;

    private final Logger logger = LoggerFactory.getLogger(ImmichMemoriesDiscoveryService.class);

    public ImmichMemoriesDiscoveryService() {
        super(ImmichServerHandler.class, SUPPORTED_THING_TYPES, DISCOVERY_TIMEOUT_SECONDS, true);
    }

    @Override
    protected void startScan() {
        ThingUID bridgeUID = thingHandler.getThing().getUID();
        ThingUID thingUID = new ThingUID(THING_TYPE_MEMORIES, bridgeUID, MEMORIES_THING_ID);
        logger.debug("Discovered Immich memories thing for bridge {}", bridgeUID);
        thingDiscovered(DiscoveryResultBuilder.create(thingUID).withThingType(THING_TYPE_MEMORIES).withBridge(bridgeUID)
                .withLabel("Immich Memories").build());
    }
}
