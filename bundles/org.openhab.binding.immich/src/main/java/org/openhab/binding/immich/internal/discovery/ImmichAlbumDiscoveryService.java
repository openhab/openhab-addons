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

import static org.openhab.binding.immich.internal.ImmichBindingConstants.CONFIG_ALBUM_ID;
import static org.openhab.binding.immich.internal.ImmichBindingConstants.THING_TYPE_ALBUM;

import java.util.List;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.immich.internal.api.ImmichApiClient;
import org.openhab.binding.immich.internal.api.ImmichApiException;
import org.openhab.binding.immich.internal.api.dto.ImmichAlbumSummary;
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
 * Discovers Immich albums as slideshow things for a configured server.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@Component(scope = ServiceScope.PROTOTYPE, service = ImmichAlbumDiscoveryService.class)
@NonNullByDefault
public class ImmichAlbumDiscoveryService extends AbstractThingHandlerDiscoveryService<ImmichServerHandler> {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_ALBUM);
    private static final int DISCOVERY_TIMEOUT_SECONDS = 10;

    private final Logger logger = LoggerFactory.getLogger(ImmichAlbumDiscoveryService.class);

    public ImmichAlbumDiscoveryService() {
        super(ImmichServerHandler.class, SUPPORTED_THING_TYPES, DISCOVERY_TIMEOUT_SECONDS, true);
    }

    @Override
    protected void startScan() {
        ImmichApiClient client = thingHandler.getApiClient();
        if (client == null) {
            logger.debug("Skipping Immich album discovery; server is not initialized");
            return;
        }

        List<ImmichAlbumSummary> albums;
        try {
            albums = client.getAlbums();
        } catch (ImmichApiException e) {
            logger.debug("Immich album discovery failed: {}", e.getMessage());
            return;
        }

        ThingUID bridgeUID = thingHandler.getThing().getUID();
        logger.debug("Immich album discovery returned {} album(s) for bridge {}", albums.size(), bridgeUID);
        for (ImmichAlbumSummary album : albums) {
            announce(bridgeUID, album);
        }
    }

    private void announce(ThingUID bridgeUID, ImmichAlbumSummary album) {
        String albumId = album.id;
        if (albumId == null || albumId.isBlank()) {
            return;
        }
        String thingId = ImmichDiscovery.sanitizeThingId(albumId);
        if (thingId.isBlank()) {
            logger.debug("Skipping Immich album with unusable id {}", albumId);
            return;
        }

        String albumName = album.albumName;
        String label = albumName != null && !albumName.isBlank() ? albumName : "Immich Album";
        ThingUID thingUID = new ThingUID(THING_TYPE_ALBUM, bridgeUID, thingId);
        logger.debug("Discovered Immich album {} ({}) for bridge {}", label, albumId, bridgeUID);
        thingDiscovered(DiscoveryResultBuilder.create(thingUID).withThingType(THING_TYPE_ALBUM).withBridge(bridgeUID)
                .withLabel(label).withProperty(CONFIG_ALBUM_ID, albumId).withRepresentationProperty(CONFIG_ALBUM_ID)
                .build());
    }
}
