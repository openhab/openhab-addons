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

import java.io.IOException;
import java.net.URI;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Opens connections to the push service. The production implementation is {@link JdkApnsConnector}; tests exchange
 * frames in memory.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@FunctionalInterface
public interface ApnsConnector {

    /**
     * Opens a connection and waits until it is established, at most 10 seconds.
     *
     * @param uri the WebSocket URI
     * @param listener receives the frames and the end of the connection
     * @return the open connection
     * @throws IOException if the connection could not be established
     * @throws InterruptedException if the thread was interrupted
     */
    ApnsConnection open(URI uri, ApnsConnection.Listener listener) throws IOException, InterruptedException;
}
