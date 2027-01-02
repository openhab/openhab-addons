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

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.openhab.core.items.events.ItemStateChangedEvent;

public class ChurchToolsHandlerFactoryTest {

    @Test
    public void testFactorySupportsThingTypes() {
        ChurchToolsHandlerFactory factory = new ChurchToolsHandlerFactory();

        assertTrue(factory.supportsThingType(ChurchToolsHeatingBindingConstants.THING_TYPE_API));
        assertTrue(factory.supportsThingType(ChurchToolsHeatingBindingConstants.THING_TYPE_ROOM_HEATER));
    }

    @Test
    public void testEventSubscriberListensStrictlyToStateChangedEvent() {
        ChurchToolsHandlerFactory factory = new ChurchToolsHandlerFactory();

        Set<String> subscribed = factory.getSubscribedEventTypes();
        assertNotNull(subscribed);
        assertEquals(1, subscribed.size(),
                "Factory must subscribe ONLY to ItemStateChangedEvent to prevent command feedback loops!");
        assertTrue(subscribed.contains(ItemStateChangedEvent.TYPE));
    }
}
