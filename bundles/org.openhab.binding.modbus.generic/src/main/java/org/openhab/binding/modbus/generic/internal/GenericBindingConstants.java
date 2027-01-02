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
package org.openhab.binding.modbus.generic.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Constants of the Modbus Generic binding. Like the other Modbus extensions it shares the binding id {@code modbus}
 * and runs on the existing {@code modbus:tcp} and {@code modbus:serial} bridges.
 *
 * @author Robert Danzmayr - Initial contribution
 */
@NonNullByDefault
public class GenericBindingConstants {

    public static final String BINDING_ID = "modbus";

    public static final ThingTypeUID THING_TYPE_GENERIC = new ThingTypeUID(BINDING_ID, "generic");

    public static final String CHANNEL_TYPE_NUMBER = "number";

    public static final String PROPERTY_BLOCKS = "blocks";
    public static final String PROPERTY_REQUESTS_PER_MINUTE = "requestsPerMinute";
}
