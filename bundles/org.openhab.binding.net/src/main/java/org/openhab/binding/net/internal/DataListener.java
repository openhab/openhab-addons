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
package org.openhab.binding.net.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.thing.ThingUID;

/**
 * Listener interface implemented by parser things subscribed to a data source bridge.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public interface DataListener {

    /**
     * Called when a bridge receives a data frame.
     *
     * @param bridgeUID the UID of the bridge that received the frame
     * @param frame the received data frame
     */
    void onDataReceived(ThingUID bridgeUID, ReceivedFrame frame);
}
