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

import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.immich.internal.handler.ImmichServerHandler;
import org.openhab.core.config.discovery.AbstractThingHandlerDiscoveryService;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Shared background-scan lifecycle for Immich things discovered from a server bridge.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
abstract class ImmichBridgeDiscoveryService extends AbstractThingHandlerDiscoveryService<ImmichServerHandler> {

    static final int BACKGROUND_INITIAL_DELAY_SECONDS = 5;
    static final int BACKGROUND_INTERVAL_SECONDS = 300;

    private @Nullable ScheduledFuture<?> backgroundJob;

    protected ImmichBridgeDiscoveryService(Set<ThingTypeUID> supportedThingTypes, int timeout) {
        super(ImmichServerHandler.class, supportedThingTypes, timeout, true);
    }

    @Override
    protected void startBackgroundDiscovery() {
        ScheduledFuture<?> job = backgroundJob;
        if (job == null || job.isCancelled()) {
            backgroundJob = scheduler.scheduleWithFixedDelay(this::discover, BACKGROUND_INITIAL_DELAY_SECONDS,
                    BACKGROUND_INTERVAL_SECONDS, TimeUnit.SECONDS);
        }
    }

    @Override
    protected void stopBackgroundDiscovery() {
        ScheduledFuture<?> job = backgroundJob;
        if (job != null) {
            job.cancel(true);
            backgroundJob = null;
        }
    }

    @Override
    protected void startScan() {
        discover();
    }

    protected abstract void discover();
}
