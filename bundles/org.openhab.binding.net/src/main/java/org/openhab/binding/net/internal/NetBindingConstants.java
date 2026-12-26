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
package org.openhab.binding.net.internal;

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * The {@link NetBindingConstants} class defines common constants used across the binding.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class NetBindingConstants {

    public static final String BINDING_ID = "net";

    // Bridge Thing Type UIDs
    public static final ThingTypeUID THING_TYPE_UDP_SERVER = new ThingTypeUID(BINDING_ID, "udp-server");
    public static final ThingTypeUID THING_TYPE_TCP_SERVER = new ThingTypeUID(BINDING_ID, "tcp-server");
    public static final ThingTypeUID THING_TYPE_TCP_CLIENT = new ThingTypeUID(BINDING_ID, "tcp-client");
    public static final ThingTypeUID THING_TYPE_HTTP_SERVER = new ThingTypeUID(BINDING_ID, "http-server");

    // Parser Thing Type UID
    public static final ThingTypeUID THING_TYPE_DATA_HANDLER = new ThingTypeUID(BINDING_ID, "data-handler");

    public static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_UDP_SERVER,
            THING_TYPE_TCP_SERVER, THING_TYPE_TCP_CLIENT, THING_TYPE_HTTP_SERVER, THING_TYPE_DATA_HANDLER);

    // Bridge Channels
    public static final String CHANNEL_DATA_RECEIVED = "data-received";
    public static final String CHANNEL_LAST_SENDER = "last-sender";

    // Protocol identifiers
    public static final String PROTOCOL_UDP = "UDP";
    public static final String PROTOCOL_TCP = "TCP";
    public static final String PROTOCOL_HTTP = "HTTP";
    public static final String PROTOCOL_ACTION = "ACTION";
}
