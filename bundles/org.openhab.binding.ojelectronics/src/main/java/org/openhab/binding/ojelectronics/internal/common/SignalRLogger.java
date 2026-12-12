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
package org.openhab.binding.ojelectronics.internal.common;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.slf4j.LoggerFactory;

import com.github.signalr4j.client.LogLevel;
import com.github.signalr4j.client.Logger;

/**
 * Logs SignalR information
 *
 * @author Christian Kittel - Initial Contribution
 * @author Arne Seime - Do not log the session id, log library information at debug level
 */
@NonNullByDefault
public class SignalRLogger implements Logger {

    // the binding only sends the session id, which must not end up in the log
    private static final String SENDING = "Sending: ";

    private final org.slf4j.Logger logger = LoggerFactory.getLogger(SignalRLogger.class);

    @Override
    public void log(@Nullable String message, @Nullable LogLevel level) {
        if (message == null || level == null) {
            return;
        }
        int sending = message.indexOf(SENDING);
        String loggedMessage = sending < 0 ? message : message.substring(0, sending + SENDING.length()) + "***";
        switch (level) {
            case Critical:
                logger.warn("Critical SignalR Message: {}", loggedMessage);
                break;
            case Information:
                logger.debug("SignalR information message: {}", loggedMessage);
                break;
            case Verbose:
            default:
                logger.trace("SignalR information message: {}", loggedMessage);
                break;
        }
    }
}
