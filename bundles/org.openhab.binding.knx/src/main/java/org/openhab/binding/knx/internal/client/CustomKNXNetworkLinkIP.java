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
import io.calimero.knxnetip.KNXnetIPConnection;
import io.calimero.link.KNXNetworkLinkIP;
import io.calimero.link.medium.KNXMediumSettings;

/**
 * Subclass of {@link KNXNetworkLinkIP} which exposes the protected constructor in order to work-around
 * https://github.com/calimero-project/calimero-core/issues/57
 * It also drops received frames without payload, see {@link EmptyFrameFilter}.
 *
 * @author Simon Kaufmann - initial contribution and API
 *
 */
@NonNullByDefault
public class CustomKNXNetworkLinkIP extends KNXNetworkLinkIP {

    public static final int TunnelingV1 = KNXNetworkLinkIP.TunnelingV1;
    public static final int TunnelingV2 = KNXNetworkLinkIP.TunnelingV2;
    public static final int ROUTING = KNXNetworkLinkIP.ROUTING;

    CustomKNXNetworkLinkIP(final int serviceMode, KNXnetIPConnection conn, KNXMediumSettings settings)
            throws KNXException, InterruptedException {
        super(serviceMode, conn, settings);
    }

    @Override
    protected @Nullable CEMI onReceive(@Nullable FrameEvent e) throws KNXFormatException {
        return EmptyFrameFilter.filter(super.onReceive(e));
    }
}
