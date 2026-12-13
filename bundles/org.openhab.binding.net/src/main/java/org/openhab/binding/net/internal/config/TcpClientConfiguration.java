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
package org.openhab.binding.net.internal.config;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Configuration for the {@code tcp-client} bridge.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class TcpClientConfiguration extends TcpFramingConfiguration {
    public String host = "";
    public int reconnectInterval = 10;
    public int connectTimeout = 5000;
    public boolean keepAlive = true;
    public boolean trustAllCertificates = false;
}
