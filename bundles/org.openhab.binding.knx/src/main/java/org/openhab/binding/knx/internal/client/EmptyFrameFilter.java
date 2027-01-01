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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.calimero.cemi.CEMI;
import io.calimero.cemi.CEMILData;

/**
 * Drops received frames which Calimero cannot handle.
 *
 * The transport layer of Calimero reads the first byte of the payload without checking its length. For a frame with an
 * empty payload, this throws an exception, and Calimero permanently removes the transport layer from the listeners of
 * the link. No group communication would be received any more until the link is established again.
 *
 * @author Kai Kreuzer - Initial contribution
 */
@NonNullByDefault
final class EmptyFrameFilter {

    private static final Logger LOGGER = LoggerFactory.getLogger(EmptyFrameFilter.class);

    private EmptyFrameFilter() {
    }

    /**
     * Checks a received frame, to be called before the frame is passed to the listeners of a link.
     *
     * @param frame the received frame
     * @return the frame, or null if it must not be passed to the listeners
     */
    static @Nullable CEMI filter(@Nullable CEMI frame) {
        if (frame instanceof CEMILData data && data.getPayload().length == 0) {
            LOGGER.debug("Ignoring frame without payload from {} to {}", data.getSource(), data.getDestination());
            return null;
        }
        return frame;
    }
}
