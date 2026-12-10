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
package org.openhab.binding.netatmo.internal.handler.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.openhab.binding.netatmo.internal.api.dto.NAError;
import org.openhab.binding.netatmo.internal.api.dto.NAObject;
import org.openhab.binding.netatmo.internal.handler.ApiBridgeHandler;
import org.openhab.binding.netatmo.internal.handler.CommonInterface;
import org.openhab.binding.netatmo.internal.servlet.WebhookServlet;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;

@ExtendWith(MockitoExtension.class)
@NonNullByDefault
class WebhookListenerCapabilityTest {
    private static final ThingTypeUID WEATHER_STATION = new ThingTypeUID("netatmo", "weather-station");
    private static final ThingUID STATION = new ThingUID(WEATHER_STATION, "station");

    private @Mock @NonNullByDefault({}) CommonInterface handler;
    private @Mock @NonNullByDefault({}) Thing thing;
    private @Mock @NonNullByDefault({}) ApiBridgeHandler accountHandler;
    private @Mock @NonNullByDefault({}) WebhookServlet webhookServlet;
    private @Mock @NonNullByDefault({}) WebhookServlet replacementServlet;
    private @Mock @NonNullByDefault({}) NAObject data;
    private @Mock @NonNullByDefault({}) NAError error;
    private @NonNullByDefault({}) WebhookListenerCapability capability;

    @BeforeEach
    void setUp() {
        Thing localThing = Objects.requireNonNull(thing);
        CommonInterface localHandler = Objects.requireNonNull(handler);
        when(localThing.getUID()).thenReturn(STATION);
        when(localThing.getThingTypeUID()).thenReturn(WEATHER_STATION);
        when(localHandler.getThing()).thenReturn(localThing);
        capability = new WebhookListenerCapability(localHandler);
    }

    @Test
    void pullReadingsContinueUntilHookIsInstalledAndAfterDeletion() {
        CommonInterface localHandler = Objects.requireNonNull(handler);
        CapabilityMap capabilities = new CapabilityMap();
        capabilities.put(Objects.requireNonNull(capability));
        capabilities.put(new Capability(localHandler) {
            @Override
            public List<NAObject> updateReadings() {
                return List.of(Objects.requireNonNull(data));
            }
        });
        when(localHandler.getCapabilities()).thenReturn(capabilities);
        doCallRealMethod().when(localHandler).updateReadings();
        when(localHandler.getAccountHandler()).thenReturn(Objects.requireNonNull(accountHandler));
        when(accountHandler.getWebhookServlet()).thenReturn(Objects.requireNonNull(webhookServlet));

        capability.setNewData(data);
        assertEquals(List.of(data), localHandler.updateReadings());
    }
}
