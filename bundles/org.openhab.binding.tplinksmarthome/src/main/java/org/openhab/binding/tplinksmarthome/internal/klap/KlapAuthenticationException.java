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
package org.openhab.binding.tplinksmarthome.internal.klap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.tplinksmarthome.internal.transport.TransportAuthenticationException;

/**
 * The device rejected every candidate KLAP credential, or none was available.
 *
 * @author Christopher Smith - Initial contribution
 */
@NonNullByDefault
public class KlapAuthenticationException extends TransportAuthenticationException {

    private static final long serialVersionUID = 1L;

    public KlapAuthenticationException(String message) {
        super(message);
    }
}
