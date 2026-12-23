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
package org.openhab.binding.pihole.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link PiHoleConfiguration} class contains fields mapping thing configuration parameters.
 *
 * @author Martin Grzeslowski - Initial contribution
 */
@NonNullByDefault
public class PiHoleConfiguration {
    public static final String API_V6 = "v6";
    public static final String API_V5 = "v5";

    public String hostname = "";
    public String token = "";
    public int refreshIntervalSeconds = 600;
    public int noSessionRecheckSeconds = 300;
    public String serverVersion = API_V5;
}
