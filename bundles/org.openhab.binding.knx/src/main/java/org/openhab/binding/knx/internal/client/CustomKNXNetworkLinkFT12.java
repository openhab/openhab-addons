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
package org.openhab.binding.knx.internal.client;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import io.calimero.FrameEvent;
import io.calimero.KNXException;
import io.calimero.KNXFormatException;
import io.calimero.cemi.CEMI;
import io.calimero.link.KNXNetworkLinkFT12;
import io.calimero.link.medium.KNXMediumSettings;
import io.calimero.serial.FT12Connection;

/**
 * Subclass of {@link KNXNetworkLinkFT12} for devices using cEMI, which drops received frames without payload, see
 * {@link EmptyFrameFilter}. This is not needed for the EMI frame format, as its frames always have a payload.
 *
 * @author Kai Kreuzer - Initial contribution
 */
@NonNullByDefault
public class CustomKNXNetworkLinkFT12 extends KNXNetworkLinkFT12 {

    private static final int BAUD_RATE = 19200;

    /**
     * Creates a link using cEMI, like {@link KNXNetworkLinkFT12#newCemiLink(String, KNXMediumSettings)}.
     */
    CustomKNXNetworkLinkFT12(final String portId, final KNXMediumSettings settings)
            throws KNXException, InterruptedException {
        this(new FT12Connection(portId, BAUD_RATE, true), settings);
    }

    CustomKNXNetworkLinkFT12(final FT12Connection conn, final KNXMediumSettings settings) throws KNXException {
        super(conn, settings, true);
    }

    @Override
    protected @Nullable CEMI onReceive(@Nullable FrameEvent e) throws KNXFormatException {
        return EmptyFrameFilter.filter(super.onReceive(e));
    }
}
