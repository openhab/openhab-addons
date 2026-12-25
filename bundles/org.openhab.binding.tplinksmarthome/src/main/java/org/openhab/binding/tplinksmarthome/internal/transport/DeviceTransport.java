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
package org.openhab.binding.tplinksmarthome.internal.transport;

import java.io.IOException;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Carries an opaque JSON payload to a device over one of TP-Link's secured local protocols and returns the device's
 * decrypted answer. The transport logs in on first use and again when the device drops the session.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public interface DeviceTransport {

    /**
     * Sends a payload and returns the device's decrypted response.
     *
     * @throws TransportAuthenticationException if the device rejects the credentials
     * @throws IOException on any other communication failure
     */
    String exchange(String payload) throws IOException;

    /**
     * Changes the device address and drops the current session.
     */
    void setHost(String host);

    /**
     * Drops the current session and retires the transport, without waiting for an exchange in progress. Every later
     * request to the device, including one by an exchange in progress, fails with a
     * {@link org.openhab.binding.tplinksmarthome.internal.ConnectionClosedException}.
     */
    void close();
}
