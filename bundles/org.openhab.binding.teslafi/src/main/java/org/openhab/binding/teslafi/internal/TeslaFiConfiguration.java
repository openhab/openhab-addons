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
package org.openhab.binding.teslafi.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link TeslaFiConfiguration} class contains fields mapping thing configuration parameters.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class TeslaFiConfiguration {

    public String personalAccessToken = "";
    public int refreshInterval = 60;
    public int idleRefreshInterval = 120;
    public int sleepRefreshInterval = 600;
    public int cooldown = 15;
    public int staleAfter = 15;
}
