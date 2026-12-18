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
package org.openhab.binding.bigassfan.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.openhab.binding.bigassfan.internal.BigAssFanBindingConstants.*;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.binding.bigassfan.internal.discovery.BigAssFanDiscoveryService;
import org.openhab.binding.bigassfan.internal.handler.BigAssFanHandler;
import org.openhab.binding.bigassfan.internal.v3.BigAssFanV3Handler;
import org.openhab.core.net.NetworkAddressService;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.builder.ThingBuilder;

/**
 * Verifies that adding the firmware 3.x thing type leaves the legacy (firmware 2.x)
 * thing types, their handler and their UDP discovery unchanged.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
class BigAssFanHandlerFactoryTest {

    private final BigAssFanHandlerFactory factory = new BigAssFanHandlerFactory(mock(NetworkAddressService.class));

    @Test
    void supportsLegacyAndFirmware3ThingTypes() {
        for (ThingTypeUID type : Set.of(THING_TYPE_FAN, THING_TYPE_LIGHT, THING_TYPE_CONTROLLER, THING_TYPE_FAN_V3)) {
            assertTrue(factory.supportsThingType(type), type.toString());
        }
    }

    @Test
    void legacyThingTypesGetLegacyHandler() {
        for (ThingTypeUID type : LEGACY_THING_TYPES_UIDS) {
            ThingHandler handler = factory.createHandler(ThingBuilder.create(type, "test").build());
            assertInstanceOf(BigAssFanHandler.class, handler, type.toString());
        }
    }

    @Test
    void firmware3ThingTypeGetsV3Handler() {
        ThingHandler handler = factory.createHandler(ThingBuilder.create(THING_TYPE_FAN_V3, "test").build());
        assertInstanceOf(BigAssFanV3Handler.class, handler);
    }

    @Test
    void legacyDiscoveryOnlyReportsLegacyThingTypes() {
        assertEquals(Set.of(THING_TYPE_FAN, THING_TYPE_LIGHT, THING_TYPE_CONTROLLER),
                new BigAssFanDiscoveryService().getSupportedThingTypes());
    }
}
