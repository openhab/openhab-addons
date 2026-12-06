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
package org.openhab.binding.nadavr.internal.connector;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.nadavr.internal.nadcp.NadMessage;

/**
 * The {@link NadEventListener} receives the messages from a NAD receiver and connection errors.
 *
 * @author Dave J Schoepel - Initial contribution
 */
@NonNullByDefault
public interface NadEventListener {

    /**
     * The receiver sent a message.
     */
    void receivedMessage(NadMessage msg);

    /**
     * The connection failed and was closed.
     */
    void connectionError(@Nullable String errorMsg);
}
