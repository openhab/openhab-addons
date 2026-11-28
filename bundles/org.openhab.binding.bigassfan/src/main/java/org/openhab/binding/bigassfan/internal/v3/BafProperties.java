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
package org.openhab.binding.bigassfan.internal.v3;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Property field numbers of the firmware 3.x protocol, as far as they are understood.
 *
 * @author Uli Joergens - Initial contribution
 */
@NonNullByDefault
final class BafProperties {

    static final int NAME = 1;
    static final int MODEL = 2;
    static final int FIRMWARE_VERSION = 7;
    static final int MAC_ADDRESS = 8;
    /** Same value the device announces as {@code uuid} over mDNS. */
    static final int UUID = 10;
    static final int CAPABILITIES = 17;

    /** 0 = off, 1 = on, 2 = auto. */
    static final int FAN_MODE = 43;
    /** 0 = forward, 1 = reverse. */
    static final int FAN_DIRECTION = 44;
    /** Speed level, 0 to {@link #MAX_FAN_SPEED}. */
    static final int FAN_SPEED = 46;
    static final int WHOOSH = 58;
    static final int FAN_RPM = 64;
    static final int ECO_MODE = 65;
    static final int FAN_OCCUPANCY = 66;
    /** 0 = off, 1 = on, 2 = auto. */
    static final int LIGHT_MODE = 68;
    static final int LIGHT_BRIGHTNESS = 69;
    /** Kelvin. */
    static final int LIGHT_COLOR_TEMPERATURE = 71;
    static final int LIGHT_DIM_TO_WARM = 77;
    /** Which light the light properties refer to: 0 = all, 1 = downlight, 2 = uplight. */
    static final int LIGHT_TARGET = 82;
    /** Hundredths of a degree Celsius. */
    static final int TEMPERATURE = 86;
    /** Hundredths of a percent. */
    static final int HUMIDITY = 87;
    static final int UVC = 172;

    static final int MODE_OFF = 0;
    static final int MODE_ON = 1;
    static final int MODE_AUTO = 2;

    static final int MAX_FAN_SPEED = 7;

    /** Fields of the capabilities message (property 17). */
    static final int CAP_TEMPERATURE = 1;
    static final int CAP_HUMIDITY = 2;
    static final int CAP_OCCUPANCY = 3;
    static final int CAP_DOWNLIGHT = 4;
    static final int CAP_COLOR_TEMPERATURE = 6;
    static final int CAP_FAN = 7;
    static final int CAP_UPLIGHT = 11;
    static final int CAP_UVC = 12;
    static final int CAP_ECO_MODE = 14;

    private BafProperties() {
    }
}
