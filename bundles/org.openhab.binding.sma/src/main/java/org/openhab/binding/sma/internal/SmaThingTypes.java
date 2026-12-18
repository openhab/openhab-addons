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
package org.openhab.binding.sma.internal;

import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link SmaThingTypes} lists the thing types with their SMA device class (30051) and channel groups.
 * <p>
 * Derived from the SMA Modbus register lists.
 *
 * @author Christian Schreiner - Initial contribution
 */
@NonNullByDefault
final class SmaThingTypes {

    /** Device class expected for the thing type and the channel group ids it declares. */
    public record ThingTypeInfo(int deviceClass, List<String> groups) {
    }

    /** Thing type id → info. */
    public static final Map<String, ThingTypeInfo> THING_TYPES = Map.ofEntries(
            Map.entry("inverter",
                    new ThingTypeInfo(8001,
                            List.of("status", "ac", "dc-a", "dc-b", "dc-c", "dc-d", "dc-e", "dc-f", "energy", "meter",
                                    "diagnostics"))),
            Map.entry("hybrid-inverter",
                    new ThingTypeInfo(8009,
                            List.of("status", "ac", "dc-a", "dc-b", "dc-c", "dc-d", "dc-e", "dc-f", "energy", "meter",
                                    "battery", "diagnostics"))),
            Map.entry("battery-inverter",
                    new ThingTypeInfo(8007, List.of("status", "ac", "energy", "meter", "battery", "diagnostics"))));

    private SmaThingTypes() {
        // constants only
    }
}
