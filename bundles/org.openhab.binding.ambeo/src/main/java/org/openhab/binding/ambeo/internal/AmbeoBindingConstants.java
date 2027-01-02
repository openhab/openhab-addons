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
package org.openhab.binding.ambeo.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link AmbeoBindingConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public class AmbeoBindingConstants {

    private static final String BINDING_ID = "ambeo";

    public static final ThingTypeUID THING_TYPE_SOUNDBAR = new ThingTypeUID(BINDING_ID, "soundbar");

    public static final String CHANNEL_POWER = "power";
    public static final String CHANNEL_VOLUME = "volume";
    public static final String CHANNEL_MUTE = "mute";
    public static final String CHANNEL_SOURCE = "source";
    public static final String CHANNEL_CONTROL = "control";

    public static final String PROPERTY_DEVICE_NAME = "deviceName";
    public static final String VENDOR = "Sennheiser";
}
