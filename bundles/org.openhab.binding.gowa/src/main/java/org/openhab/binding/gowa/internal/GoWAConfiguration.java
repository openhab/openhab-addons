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
package org.openhab.binding.gowa.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link GoWAConfiguration} class contains fields mapping thing configuration parameters.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class GoWAConfiguration {

    public String baseUrl = "";
    public String username = "";
    public String password = "";
    public String deviceId = "";
    public String defaultRecipient = "";
    public int refreshInterval = 60;
    public int minSendInterval = 3;
}
