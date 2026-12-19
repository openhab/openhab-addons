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
package org.openhab.binding.homekit.internal.discovery;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Network endpoint of a HomeKit accessory as announced via mDNS.
 *
 * @param ipAddress the IPv4 address and port in the form {@code 192.168.1.2:51827}
 * @param hostName the value for the HTTP 'Host' header, e.g. {@code my\032accessory.local:51827}
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault
public record HomekitEndpoint(String ipAddress, String hostName) {
}
