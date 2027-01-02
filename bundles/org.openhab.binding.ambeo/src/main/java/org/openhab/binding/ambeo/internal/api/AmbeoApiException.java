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
package org.openhab.binding.ambeo.internal.api;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Signals that the soundbar could not be reached or returned an unexpected response.
 *
 * @author Alex Goll - Initial contribution
 */
@NonNullByDefault
public class AmbeoApiException extends Exception {

    private static final long serialVersionUID = 1L;

    public AmbeoApiException(String message) {
        super(message);
    }

    public AmbeoApiException(String message, Throwable cause) {
        super(message, cause);
    }
}
