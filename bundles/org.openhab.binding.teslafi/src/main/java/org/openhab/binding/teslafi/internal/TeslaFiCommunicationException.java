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
package org.openhab.binding.teslafi.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Thrown when TeslaFi cannot be reached or its answer cannot be used.
 *
 * @author Hakan Tandogan - Initial contribution
 */
@NonNullByDefault
public class TeslaFiCommunicationException extends Exception {
    private static final long serialVersionUID = 1L;

    public TeslaFiCommunicationException(String message) {
        super(message);
    }

    public TeslaFiCommunicationException(String message, Throwable cause) {
        super(message, cause);
    }
}
