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
package org.openhab.binding.mhiwfrac.internal;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Binding-wide constants.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public final class MhiWfracBindingConstants {
    public static final String BINDING_ID = "mhiwfrac";
    public static final ThingTypeUID THING_TYPE_AIRCON = new ThingTypeUID(BINDING_ID, "aircon");
    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES = Set.of(THING_TYPE_AIRCON);

    public static final int DEFAULT_PORT = 51443;

    /** mDNS service type the WF-RAC modules announce themselves with (host name {@code <mac>.local}). */
    public static final String MDNS_SERVICE_TYPE = "_beaver._tcp.local.";

    // config parameters
    public static final String CONFIG_HOST = "host";
    public static final String CONFIG_PORT = "port";

    // channels
    public static final String CH_POWER = "power";
    public static final String CH_HVAC_MODE = "hvac-mode";
    public static final String CH_MODE = "mode";
    public static final String CH_TARGET_TEMPERATURE = "target-temperature";
    public static final String CH_FAN = "fan";
    public static final String CH_VANE_VERTICAL = "vane-vertical";
    public static final String CH_VANE_HORIZONTAL = "vane-horizontal";
    public static final String CH_AUTO_3D = "auto-3d";
    public static final String CH_INDOOR_TEMPERATURE = "indoor-temperature";
    public static final String CH_OUTDOOR_TEMPERATURE = "outdoor-temperature";
    public static final String CH_ENERGY_RUN = "energy-run";
    public static final String CH_ERROR_CODE = "error-code";

    private MhiWfracBindingConstants() {
    }
}
