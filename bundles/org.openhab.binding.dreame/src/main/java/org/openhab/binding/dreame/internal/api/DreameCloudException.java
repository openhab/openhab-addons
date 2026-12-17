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
package org.openhab.binding.dreame.internal.api;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Signals an authentication, transport or response error from Dreamehome.
 *
 * @author Ronny Grun - Initial contribution
 */
@NonNullByDefault
public class DreameCloudException extends Exception {
    private static final long serialVersionUID = 1L;

    public DreameCloudException(String message) {
        super(message);
    }

    public DreameCloudException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The cloud rejected the configured credentials and limits repeated attempts. */
    public static final class CredentialsRejected extends DreameCloudException {
        private static final long serialVersionUID = 1L;

        CredentialsRejected() {
            super("Cloud rejected the configured credentials");
        }
    }
}
