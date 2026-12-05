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

/**
 * Configuration of the Snapcast server bridge.
 *
 * @author Michael Loercher - Initial contribution
 */
@NonNullByDefault
public class SnapcastServerConfiguration {

    public String hostname = "";
    public int port = 1705;
    public int reconnectInterval = 15;
}
