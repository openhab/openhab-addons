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
package org.openhab.binding.moonraker.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingTypeUID;

/**
 * Identifies the Moonraker binding and printer Thing.
 *
 * @author Martin Grześlowski - Initial contribution
 */
@NonNullByDefault
public final class MoonrakerBindingConstants {
    public static final String BINDING_ID = "moonraker";
    public static final ThingTypeUID PRINTER = new ThingTypeUID(BINDING_ID, "printer");

    public static final String CONFIG_URL = "url";
    public static final String PROPERTY_INSTANCE_ID = "moonrakerId";

    private MoonrakerBindingConstants() {
    }
}
