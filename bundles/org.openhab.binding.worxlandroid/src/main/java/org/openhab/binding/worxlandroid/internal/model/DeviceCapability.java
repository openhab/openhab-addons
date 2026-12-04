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
package org.openhab.binding.worxlandroid.internal.model;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Capabilities detected from the Positec REST API and live mower MQTT payloads.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public enum DeviceCapability {
    LOCK,
    RAIN_DELAY,
    RAIN_SENSOR,
    MULTI_ZONE,
    TWO_SLOT_SCHEDULE,
    ONE_TIME_SCHEDULE,
    EDGE_CUT,
    PARTY_MODE,
    TORQUE,
    OFF_LIMITS,
    ACS,
    CUTTING_HEIGHT,
    POSITION_LIGHT,
    GPS,
    AUTO_SCHEDULE,
    BORDER_CUT_SETTINGS
}
