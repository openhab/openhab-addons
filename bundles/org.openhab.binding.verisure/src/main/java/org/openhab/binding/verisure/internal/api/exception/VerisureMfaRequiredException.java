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
package org.openhab.binding.verisure.internal.api.exception;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Exception thrown when the Verisure account requires multi-factor authentication (MFA / step-up).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class VerisureMfaRequiredException extends VerisureAuthException {

    private static final long serialVersionUID = 1L;

    private final boolean awaitingCode;

    public VerisureMfaRequiredException(String message, boolean awaitingCode) {
        super(message);
        this.awaitingCode = awaitingCode;
    }

    public boolean isAwaitingCode() {
        return awaitingCode;
    }
}
