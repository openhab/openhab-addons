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
package org.openhab.binding.nuki.internal.configuration;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Configuration for Nuki Bridge
 *
 * @author Jan Vybíral - Initial contribution
 */
@NonNullByDefault
public class NukiBridgeConfiguration {
    @Nullable
    public String ip;
    @Nullable
    public Integer port;
    @Nullable
    public String apiToken;
    public boolean manageCallbacks = true;
    public boolean secureToken = true;
    public int timeout = 30;
}
