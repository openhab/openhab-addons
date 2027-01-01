/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.mielecloud.internal.webservice.exception;

import java.time.Duration;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * {@link RuntimeException} indicating that a request was not sent because the binding's own request budget for the
 * Miele cloud is used up. Unlike {@link TooManyRequestsException} the cloud was not asked, so the request can be made
 * again once a slot is free.
 *
 * @author Lukas Brinias - Initial contribution
 */
@NonNullByDefault
public class RequestBudgetExhaustedException extends RuntimeException {
    private static final long serialVersionUID = -4120834962817334125L;

    private final Duration wait;

    public RequestBudgetExhaustedException(String message) {
        this(message, Duration.ZERO);
    }

    public RequestBudgetExhaustedException(String message, Duration wait) {
        super(message);
        this.wait = wait;
    }

    /** Gets the time until the budget can let the request through. */
    public Duration getWait() {
        return wait;
    }
}
