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
package org.openhab.binding.unifi.internal.network.api;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link UniFiServerException} signals that the controller answered a request with a server error (HTTP 5xx).
 * Such errors are often transient, so an idempotent request may be retried.
 *
 * @author Arne Seime - Initial contribution
 */
@NonNullByDefault
public class UniFiServerException extends UniFiException {

    private static final long serialVersionUID = 4529196352389764313L;

    private final int status;

    public UniFiServerException(final int status) {
        super("Unknown HTTP status code " + status + " returned by the controller");
        this.status = status;
    }

    public int getStatus() {
        return status;
    }
}
