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
package org.openhab.binding.immich.internal.config;

import static org.openhab.binding.immich.internal.ImmichBindingConstants.DEFAULT_SERVER_PORT;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Configuration for an Immich server bridge.
 *
 * @author Zachary Christiansen - Initial contribution
 */
@NonNullByDefault
public class ImmichServerConfiguration {

    public String host = "";
    public int port = DEFAULT_SERVER_PORT;
    public boolean useHttps = false;
    public String apiKey = "";
    public int refreshInterval = 60;
    public String diskUnit = "GB";

    /**
     * Leftover combined URL from the first local builds. Still accepted so an
     * already-configured thing keeps working until host and port are saved.
     */
    public String url = "";
}
