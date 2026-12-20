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

package org.openhab.binding.gowa.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.gowa.internal.handler.GoWAHandler;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Tests {@link GoWAHandlerFactory}.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
class GoWAHandlerFactoryTest {

    private final GoWAHandlerFactory factory = new GoWAHandlerFactory(mock(HttpClientFactory.class));

    @Test
    void supportsOnlyTheGatewayThingType() {
        assertTrue(factory.supportsThingType(GoWABindingConstants.THING_TYPE_GATEWAY));
        assertFalse(factory.supportsThingType(new ThingTypeUID("gowa", "other")));
    }

    @Test
    void createsAHandlerForTheGateway() {
        Thing thing = ThingBuilder.create(GoWABindingConstants.THING_TYPE_GATEWAY, new ThingUID("gowa", "gateway", "t"))
                .build();
        assertInstanceOf(GoWAHandler.class, factory.createHandler(thing));
    }

    @Test
    void createsNoHandlerForOtherThingTypes() {
        Thing thing = ThingBuilder.create(new ThingTypeUID("gowa", "other"), new ThingUID("gowa", "other", "t"))
                .build();
        assertNull(factory.createHandler(thing));
    }
}
