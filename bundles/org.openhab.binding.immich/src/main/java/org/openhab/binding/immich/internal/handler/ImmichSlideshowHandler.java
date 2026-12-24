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

import static org.openhab.binding.immich.internal.ImmichBindingConstants.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.immich.internal.api.ImmichApiClient;
import org.openhab.binding.immich.internal.api.ImmichApiException;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.RawType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.ThingStatusInfo;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared slideshow behaviour for Immich album and memories things.
 *
 * @param <T> one photo in the slideshow pool
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public abstract class ImmichSlideshowHandler<T> extends BaseThingHandler {

    private final Logger logger = LoggerFactory.getLogger(ImmichSlideshowHandler.class);
    private final AtomicBoolean disposed = new AtomicBoolean();
    private final Object stateLock = new Object();

    private List<T> slides = List.of();
    private int index;
    private @Nullable ScheduledFuture<?> slideshowJob;

    protected ImmichSlideshowHandler(Thing thing) {
        super(thing);
    }

    /**
     * Load thing configuration. Return {@code false} when the thing cannot start (status already updated).
     */
    protected abstract boolean configure();

    /**
     * Seconds between automatic advances. {@code 0} disables the timer.
     */
    protected abstract int slideshowInterval();

    /**
     * {@code true} to pick a random photo instead of advancing in order.
     */
    protected abstract boolean shuffle();

    /**
     * Fetch the current slideshow pool from Immich.
     */
    protected abstract List<T> loadSlides(ImmichApiClient client) throws ImmichApiException;

    /**
     * Immich asset id for the given slide.
     */
    protected abstract String assetId(T slide);

    /**
     * Extra start-up guard after configuration, such as a required album id.
     */
    protected boolean isReady() {
        return true;
    }

    /**
     * Called under {@code stateLock} to decide whether advancing should reload the pool.
     */
    protected boolean shouldReloadPool() {
        return slides.isEmpty();
    }

    /**
     * Called under {@code stateLock} after a successful pool load.
     */
    protected void onPoolReloaded() {
    }

    /**
     * Called under {@code stateLock} when the handler is disposed.
     */
    protected void onPoolCleared() {
    }

    /**
     * Publish extra channels for the current slide (for example years-ago).
     */
    protected void publishCurrentExtras(T slide) {
    }

    /**
     * Clear extra channels when the pool is empty.
     */
    protected void publishEmptyExtras() {
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        if (command instanceof RefreshType) {
            scheduler.execute(this::showCurrent);
            return;
        }
        if (!CHANNEL_CONTROL.equals(channelUID.getId())) {
            return;
        }
        String action = command.toString();
        switch (action) {
            case COMMAND_NEXT -> scheduler.execute(this::showNext);
            case COMMAND_PREVIOUS -> scheduler.execute(this::showPrevious);
            case COMMAND_REFRESH -> scheduler.execute(this::refreshPoolAndShow);
            default -> logger.debug("Ignoring unknown slideshow control command {}", action);
        }
    }

    @Override
    public void initialize() {
        disposed.set(false);
        if (!configure()) {
            return;
        }
        updateStatus(ThingStatus.UNKNOWN);
        scheduler.execute(this::startSlideshow);
    }

    @Override
    public void dispose() {
        disposed.set(true);
        cancelSlideshow();
        synchronized (stateLock) {
            slides = List.of();
            onPoolCleared();
        }
    }

    @Override
    public void bridgeStatusChanged(ThingStatusInfo bridgeStatusInfo) {
        if (disposed.get()) {
            return;
        }
        if (bridgeStatusInfo.getStatus() == ThingStatus.ONLINE) {
            scheduler.execute(this::startSlideshow);
        } else if (bridgeStatusInfo.getStatus() == ThingStatus.OFFLINE) {
            cancelSlideshow();
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
        }
    }

    private void startSlideshow() {
        if (disposed.get() || !isReady()) {
            return;
        }
        ImmichApiClient client = getApiClient();
        if (client == null) {
            updateStatus(ThingStatusDetail.BRIDGE_UNINITIALIZED);
            return;
        }
        try {
            reloadPool(client, true);
            if (disposed.get()) {
                return;
            }
            updateStatus(ThingStatus.ONLINE);
            showCurrent();
        } catch (ImmichApiException e) {
            if (disposed.get()) {
                return;
            }
            logger.debug("Could not start Immich slideshow: {}", e.getMessage());
            updateStatus(statusDetail(e), statusMessage(e));
        }
        scheduleSlideshow();
    }

    private void scheduleSlideshow() {
        cancelSlideshow();
        if (disposed.get()) {
            return;
        }
        int interval = slideshowInterval();
        if (interval <= 0) {
            return;
        }
        slideshowJob = scheduler.scheduleWithFixedDelay(this::showNext, interval, interval, TimeUnit.SECONDS);
    }

    private void cancelSlideshow() {
        ScheduledFuture<?> job = slideshowJob;
        if (job != null) {
            job.cancel(false);
            slideshowJob = null;
        }
    }

    private void refreshPoolAndShow() {
        if (disposed.get()) {
            return;
        }
        ImmichApiClient client = getApiClient();
        if (client == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        try {
            reloadPool(client, true);
            if (disposed.get()) {
                return;
            }
            updateStatus(ThingStatus.ONLINE);
            showCurrent();
        } catch (ImmichApiException e) {
            if (disposed.get()) {
                return;
            }
            updateStatus(statusDetail(e), statusMessage(e));
        }
    }

    private void showNext() {
        advance(1);
    }

    private void showPrevious() {
        advance(-1);
    }

    private void advance(int delta) {
        if (disposed.get()) {
            return;
        }
        ImmichApiClient client = getApiClient();
        if (client == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }
        try {
            boolean reloadNeeded;
            synchronized (stateLock) {
                reloadNeeded = shouldReloadPool();
            }
            if (reloadNeeded) {
                reloadPool(client, true);
            }
        } catch (ImmichApiException e) {
            if (disposed.get()) {
                return;
            }
            logger.debug("Could not refresh Immich slideshow pool: {}", e.getMessage());
            updateStatus(statusDetail(e), statusMessage(e));
            return;
        }
        synchronized (stateLock) {
            if (slides.isEmpty()) {
                publishEmpty();
                return;
            }
            if (shuffle()) {
                index = ThreadLocalRandom.current().nextInt(slides.size());
            } else {
                index = Math.floorMod(index + delta, slides.size());
            }
        }
        showCurrent();
    }

    private void reloadPool(ImmichApiClient client, boolean resetIndex) throws ImmichApiException {
        List<T> nextSlides = new ArrayList<>(loadSlides(client));
        if (shuffle()) {
            Collections.shuffle(nextSlides);
        }
        synchronized (stateLock) {
            slides = List.copyOf(nextSlides);
            onPoolReloaded();
            if (resetIndex || index >= slides.size()) {
                index = 0;
            }
        }
        if (!disposed.get()) {
            updateState(CHANNEL_POOL_SIZE, new DecimalType(nextSlides.size()));
            logger.debug("Loaded {} Immich slideshow photos", nextSlides.size());
        }
    }

    private void showCurrent() {
        int remaining;
        synchronized (stateLock) {
            remaining = slides.size();
        }
        while (!disposed.get() && remaining-- > 0) {
            T slide;
            synchronized (stateLock) {
                if (slides.isEmpty()) {
                    publishEmpty();
                    updateStatus(ThingStatus.ONLINE);
                    return;
                }
                slide = slides.get(index);
            }
            ImmichApiClient client = getApiClient();
            if (client == null) {
                return;
            }
            String id = assetId(slide);
            try {
                RawType image = client.getThumbnail(id);
                if (disposed.get()) {
                    return;
                }
                updateState(CHANNEL_IMAGE, image);
                updateState(CHANNEL_ASSET_ID, new StringType(id));
                publishCurrentExtras(slide);
                updateStatus(ThingStatus.ONLINE);
                logger.debug("Showing Immich asset {}", id);
                return;
            } catch (ImmichApiException e) {
                if (disposed.get()) {
                    return;
                }
                if (e.isSkippableAsset()) {
                    logger.debug("Skipping Immich asset {} (no usable thumbnail): {}", id, e.getMessage());
                    dropCurrentSlide();
                    continue;
                }
                logger.debug("Could not load Immich thumbnail for {}: {}", id, e.getMessage());
                updateStatus(statusDetail(e), statusMessage(e));
                return;
            }
        }
        if (!disposed.get()) {
            synchronized (stateLock) {
                if (slides.isEmpty()) {
                    publishEmpty();
                }
            }
            updateStatus(ThingStatus.ONLINE);
        }
    }

    private void dropCurrentSlide() {
        int size;
        synchronized (stateLock) {
            if (slides.isEmpty()) {
                return;
            }
            List<T> remaining = new ArrayList<>(slides);
            remaining.remove(index);
            slides = List.copyOf(remaining);
            if (slides.isEmpty()) {
                index = 0;
            } else {
                index = index % slides.size();
            }
            size = slides.size();
        }
        if (!disposed.get()) {
            updateState(CHANNEL_POOL_SIZE, new DecimalType(size));
        }
    }

    private void publishEmpty() {
        updateState(CHANNEL_IMAGE, UnDefType.UNDEF);
        updateState(CHANNEL_ASSET_ID, UnDefType.UNDEF);
        updateState(CHANNEL_POOL_SIZE, DecimalType.ZERO);
        publishEmptyExtras();
    }

    /**
     * API client from the Immich server bridge, or {@code null} when the bridge is missing.
     */
    protected @Nullable ImmichApiClient getApiClient() {
        Bridge bridge = getBridge();
        if (bridge == null || !(bridge.getHandler() instanceof ImmichServerHandler serverHandler)) {
            return null;
        }
        return serverHandler.getApiClient();
    }

    protected static ThingStatusDetail statusDetail(ImmichApiException e) {
        return e.isConfigurationError() ? ThingStatusDetail.CONFIGURATION_ERROR : ThingStatusDetail.COMMUNICATION_ERROR;
    }

    /**
     * Translatable thing-status description for an Immich API failure.
     */
    protected static String statusMessage(ImmichApiException e) {
        int httpStatus = e.getHttpStatus();
        if (httpStatus > 0) {
            return "@text/offline.http-error [\"" + httpStatus + "\"]";
        }
        return "@text/offline.communication-error";
    }
}
