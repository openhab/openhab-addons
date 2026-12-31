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
package org.openhab.binding.shelly.internal.util;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.shelly.internal.handler.ShellyThingInterface;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;

/**
 * Tests for {@link ShellyChannelCache}.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault
public class ShellyChannelCacheTest {
    private static final String RELAY_OUTPUT = "relay#output";
    private static final String METER_POWER = "meter#currentPower";

    private final ShellyThingInterface thingHandler = mock(ShellyThingInterface.class);
    private @NonNullByDefault({}) ShellyChannelCache cache;

    @BeforeEach
    void setUp() {
        when(thingHandler.getThingName()).thenReturn("test");
        cache = new ShellyChannelCache(thingHandler);
    }

    /**
     * Until the cache is enabled every update must be published, including an unchanged OnOffType. Otherwise a
     * relay state whose first publish could not be delivered (channel not created or linked yet) stays NULL until
     * the relay switches.
     */
    @Test
    void unchangedOnOffIsRepublishedWhileCacheIsDisabled() {
        assertTrue(cache.updateChannel(RELAY_OUTPUT, OnOffType.ON));
        assertTrue(cache.updateChannel(RELAY_OUTPUT, OnOffType.ON));
        assertTrue(cache.updateChannel(RELAY_OUTPUT, OnOffType.ON));

        verify(thingHandler, times(3)).publishState(RELAY_OUTPUT, OnOffType.ON);
    }

    @Test
    void unchangedOnOffIsFilteredOnceCacheIsEnabled() {
        cache.updateChannel(RELAY_OUTPUT, OnOffType.ON);
        cache.enable();

        assertFalse(cache.updateChannel(RELAY_OUTPUT, OnOffType.ON));
        verify(thingHandler, times(1)).publishState(RELAY_OUTPUT, OnOffType.ON);
    }

    @Test
    void changedOnOffIsPublishedOnceCacheIsEnabled() {
        cache.updateChannel(RELAY_OUTPUT, OnOffType.ON);
        cache.enable();

        assertTrue(cache.updateChannel(RELAY_OUTPUT, OnOffType.OFF));
        verify(thingHandler).publishState(RELAY_OUTPUT, OnOffType.OFF);
    }

    @Test
    void forcedUpdateRepublishesUnchangedOnOffOnceCacheIsEnabled() {
        cache.updateChannel(RELAY_OUTPUT, OnOffType.ON);
        cache.enable();

        assertTrue(cache.updateChannel(RELAY_OUTPUT, OnOffType.ON, true));
        verify(thingHandler, times(2)).publishState(RELAY_OUTPUT, OnOffType.ON);
    }

    @Test
    void unchangedNumberIsFilteredOnceCacheIsEnabled() {
        DecimalType power = new DecimalType(1850);
        assertTrue(cache.updateChannel(METER_POWER, power));
        assertTrue(cache.updateChannel(METER_POWER, power));
        cache.enable();

        assertFalse(cache.updateChannel(METER_POWER, power));
        verify(thingHandler, times(2)).publishState(METER_POWER, power);
    }

    @Test
    void disableClearsCacheSoNextValueIsPublished() {
        cache.updateChannel(RELAY_OUTPUT, OnOffType.ON);
        cache.enable();
        cache.disable();

        assertFalse(cache.isEnabled());
        assertTrue(cache.updateChannel(RELAY_OUTPUT, OnOffType.ON));
        verify(thingHandler, times(2)).publishState(RELAY_OUTPUT, OnOffType.ON);
    }
}
