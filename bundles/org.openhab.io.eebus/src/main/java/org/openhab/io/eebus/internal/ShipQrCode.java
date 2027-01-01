/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.io.eebus.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Builds the text of the installation QR code defined in section 3.1 of the EEBUS "SHIP Requirements for Installation
 * Process" 1.0.0. A pairing partner's installer scans it instead of typing in the SKI.
 *
 * @author Stamate Viorel - Initial contribution
 */
@NonNullByDefault
public final class ShipQrCode {

    private ShipQrCode() {
    }

    /**
     * The values must be the ones announced over mDNS and must not contain a semicolon or whitespace.
     */
    public static String text(String ski, String shipId, String brand, String type, String model) {
        String groupedSki = ski.replaceAll("(.{4})(?=.)", "$1 ");
        return "SHIP;SKI:%s;ID:%s;BRAND:%s;TYPE:%s;MODEL:%s;ENDSHIP;".formatted(groupedSki, shipId, brand, type, model);
    }
}
