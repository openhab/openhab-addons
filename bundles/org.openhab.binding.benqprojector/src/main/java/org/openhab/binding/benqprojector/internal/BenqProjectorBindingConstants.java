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
package org.openhab.binding.benqprojector.internal;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link BenqProjectorBindingConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author Michael Lobstein - Initial contribution
 */
@NonNullByDefault
public class BenqProjectorBindingConstants {

    private static final String BINDING_ID = "benqprojector";
    public static final int DEFAULT_PORT = 8000;

    // List of all Thing Type UIDs
    public static final ThingTypeUID THING_TYPE_PROJECTOR_SERIAL = new ThingTypeUID(BINDING_ID, "projector-serial");
    public static final ThingTypeUID THING_TYPE_PROJECTOR_TCP = new ThingTypeUID(BINDING_ID, "projector-tcp");

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_PROJECTOR_SERIAL,
            THING_TYPE_PROJECTOR_TCP);

    // All Channel types
    public static final String CHANNEL_TYPE_ASPECTRATIO = "aspectratio";
    public static final String CHANNEL_TYPE_BLANK = "blank";
    public static final String CHANNEL_TYPE_DIRECTCMD = "directcmd";
    public static final String CHANNEL_TYPE_FREEZE = "freeze";
    public static final String CHANNEL_TYPE_LAMPTIME = "lamptime";
    public static final String CHANNEL_TYPE_PICTUREMODE = "picturemode";
    public static final String CHANNEL_TYPE_POWER = "power";
    public static final String CHANNEL_TYPE_SOURCE = "source";

    // Config properties
    public static final String THING_PROPERTY_HOST = "host";
    public static final String THING_PROPERTY_PORT = "port";

    // Unsupported item response
    public static final String UNSUPPORTED_ITM = "Unsupported item";
}
