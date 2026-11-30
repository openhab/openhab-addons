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
package org.openhab.binding.snapcast.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link SnapcastBindingConstants} class defines common constants, which are
 * used across the whole binding.
 *
 * @author Michael Loercher - Initial contribution
 */
@NonNullByDefault
public class SnapcastBindingConstants {

    public static final String BINDING_ID = "snapcast";

    // Thing types
    public static final ThingTypeUID THING_TYPE_SERVER = new ThingTypeUID(BINDING_ID, "server");
    public static final ThingTypeUID THING_TYPE_GROUP = new ThingTypeUID(BINDING_ID, "group");
    public static final ThingTypeUID THING_TYPE_CLIENT = new ThingTypeUID(BINDING_ID, "client");

    // Server channels
    public static final String CHANNEL_SERVER_VERSION = "version";
    public static final String CHANNEL_SERVER_HOST_NAME = "host-name";
    public static final String CHANNEL_SERVER_STREAMS = "streams";

    // Group channels
    public static final String CHANNEL_GROUP_NAME = "name";
    public static final String CHANNEL_GROUP_STREAM = "stream";
    public static final String CHANNEL_GROUP_MUTE = "mute";

    // Client channels
    public static final String CHANNEL_CLIENT_NAME = "name";
    public static final String CHANNEL_CLIENT_CONNECTED = "connected";
    public static final String CHANNEL_CLIENT_MUTE = "mute";
    public static final String CHANNEL_CLIENT_VOLUME = "volume";
    public static final String CHANNEL_CLIENT_LATENCY = "latency";
    public static final String CHANNEL_CLIENT_GROUP = "group";
    public static final String CHANNEL_CLIENT_IP = "ip";
    public static final String CHANNEL_CLIENT_VERSION = "version";
    public static final String CHANNEL_CLIENT_LAST_SEEN = "last-seen";

    // Client properties
    public static final String PROPERTY_HOST_NAME = "hostName";
    public static final String PROPERTY_MAC = "mac";
    public static final String PROPERTY_OS = "os";
    public static final String PROPERTY_ARCH = "arch";
}
