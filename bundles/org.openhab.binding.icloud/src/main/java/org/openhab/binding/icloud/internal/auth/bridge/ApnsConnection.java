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
package org.openhab.binding.icloud.internal.auth.bridge;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * An open connection to the push service.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public interface ApnsConnection {

    /** Receives what happens on the connection. Methods are called on a thread of the connection and must not block. */
    interface Listener {
        /**
         * @param frame a complete binary frame
         */
        void onFrame(byte[] frame);

        /**
         * @param code close code
         */
        void onClosed(int code);

        /**
         * @param error the failure that ended the connection
         */
        void onError(Throwable error);
    }

    /**
     * Sends a binary frame. Sends are serialized, the call does not wait for the frame to leave.
     *
     * @param frame the frame
     */
    void sendBinary(byte[] frame);

    /**
     * Closes the connection. Idempotent and never blocks.
     */
    void close();
}
