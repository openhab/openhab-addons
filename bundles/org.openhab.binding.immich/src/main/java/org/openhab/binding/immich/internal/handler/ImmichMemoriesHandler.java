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

import static org.openhab.binding.immich.internal.ImmichBindingConstants.CHANNEL_YEARS_AGO;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.immich.internal.api.ImmichApiClient;
import org.openhab.binding.immich.internal.api.ImmichApiException;
import org.openhab.binding.immich.internal.api.ImmichSlide;
import org.openhab.binding.immich.internal.config.ImmichMemoriesConfiguration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.Thing;
import org.openhab.core.types.UnDefType;

/**
 * Handler for an Immich on-this-day memories slideshow.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichMemoriesHandler extends ImmichSlideshowHandler<ImmichSlide> {

    private ImmichMemoriesConfiguration config = new ImmichMemoriesConfiguration();
    private @Nullable LocalDate poolDate;

    public ImmichMemoriesHandler(Thing thing) {
        super(thing);
    }

    @Override
    protected boolean configure() {
        config = getConfigAs(ImmichMemoriesConfiguration.class);
        return true;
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
    protected boolean shouldReloadPool() {
        return super.shouldReloadPool() || !today().equals(poolDate);
    }

    @Override
    protected List<ImmichSlide> loadSlides(ImmichApiClient client) throws ImmichApiException {
        return client.getOnThisDaySlides(today());
    }

    @Override
    protected void onPoolReloaded() {
        poolDate = today();
    }

    @Override
    protected void onPoolCleared() {
        poolDate = null;
    }

    @Override
    protected String assetId(ImmichSlide slide) {
        return slide.assetId();
    }

    @Override
    protected void publishCurrentExtras(ImmichSlide slide) {
        updateState(CHANNEL_YEARS_AGO, new DecimalType(slide.yearsAgo()));
    }

    @Override
    protected void publishEmptyExtras() {
        updateState(CHANNEL_YEARS_AGO, UnDefType.UNDEF);
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneId.systemDefault());
    }
}
