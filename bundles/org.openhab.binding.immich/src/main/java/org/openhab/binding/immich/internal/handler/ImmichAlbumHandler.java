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
package org.openhab.binding.immich.internal.handler;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.immich.internal.api.ImmichApiClient;
import org.openhab.binding.immich.internal.api.ImmichApiException;
import org.openhab.binding.immich.internal.config.ImmichAlbumConfiguration;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatusDetail;

/**
 * Handler for an Immich album slideshow.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichAlbumHandler extends ImmichSlideshowHandler<String> {

    private ImmichAlbumConfiguration config = new ImmichAlbumConfiguration();

    public ImmichAlbumHandler(Thing thing) {
        super(thing);
    }

    @Override
    protected boolean configure() {
        config = getConfigAs(ImmichAlbumConfiguration.class);
        if (config.albumId.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/offline.album-id-required");
            return false;
        }
        return true;
    }

    @Override
    protected boolean isReady() {
        return !config.albumId.isBlank();
    }

    @Override
    protected int slideshowInterval() {
        return config.slideshowInterval;
    }

    @Override
    protected boolean shuffle() {
        return config.shuffle;
    }

    @Override
    protected List<String> loadSlides(ImmichApiClient client) throws ImmichApiException {
        return client.getAlbumAssets(config.albumId);
    }

    @Override
    protected String assetId(String slide) {
        return slide;
    }
}
