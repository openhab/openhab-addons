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

import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link SmaDeviceTypes} maps SMA nameplate codes to names (registers 30051, 30053, 30055).
 * <p>
 * Derived from the SMA Modbus register lists.
 *
 * @author Christian Schreiner - Initial contribution
 */
@NonNullByDefault
final class SmaDeviceTypes {

    /** Device type (30053) → SMA model designation, used as thing property modelId. */
    public static final Map<Integer, String> MODELS = Map.ofEntries(Map.entry(9284, "STP 20000TL-30"),
            Map.entry(9285, "STP 25000TL-30"), Map.entry(9301, "SB1.5-1VL-40"), Map.entry(9302, "SB2.5-1VL-40"),
            Map.entry(9303, "SB2.0-1VL-40"), Map.entry(9326, "SBS2.5-1VL-10"), Map.entry(9336, "STP 15000TL-30"),
            Map.entry(9337, "STP 17000TL-30"), Map.entry(9344, "STP4.0-3AV-40"), Map.entry(9345, "STP5.0-3AV-40"),
            Map.entry(9346, "STP6.0-3AV-40"), Map.entry(9347, "STP8.0-3AV-40"), Map.entry(9348, "STP10.0-3AV-40"),
            Map.entry(9356, "SBS3.7-10"), Map.entry(9358, "SBS5.0-10"), Map.entry(9359, "SBS6.0-10"),
            Map.entry(9360, "SBS3.8-US-10"), Map.entry(9361, "SBS5.0-US-10"), Map.entry(9362, "SBS6.0-US-10"),
            Map.entry(9366, "STP3.0-3AV-40"), Map.entry(9401, "SB3.0-1AV-41"), Map.entry(9402, "SB3.6-1AV-41"),
            Map.entry(9403, "SB4.0-1AV-41"), Map.entry(9404, "SB5.0-1AV-41"), Map.entry(9405, "SB6.0-1AV-41"),
            Map.entry(9406, "SHP 100k-20"), Map.entry(9407, "SHP 150k-20"), Map.entry(9408, "SHP 125k-US-20"),
            Map.entry(9409, "SHP 150k-US-20"), Map.entry(9410, "SHP 100k-JP-20"), Map.entry(9411, "SHP 150k-JP-20"),
            Map.entry(9428, "STP62-US-41"), Map.entry(9429, "STP50-US-41"), Map.entry(9430, "STP33-US-41"),
            Map.entry(9431, "STP50-41"), Map.entry(9432, "STP50-JP-41"), Map.entry(19048, "STP5.0-3SE-40"),
            Map.entry(19049, "STP6.0-3SE-40"), Map.entry(19050, "STP8.0-3SE-40"), Map.entry(19051, "STP10.0-3SE-40"));

    /** Device class (30051) → name. */
    public static final Map<Integer, String> DEVICE_CLASSES = Map.ofEntries(Map.entry(8001, "Solar Inverters"),
            Map.entry(8007, "Battery Inverter"), Map.entry(8009, "Hybrid inverter"));

    /** Manufacturer (30055) → name. */
    public static final Map<Integer, String> VENDORS = Map.ofEntries(Map.entry(461, "SMA"));

    private SmaDeviceTypes() {
        // constants only
    }
}
