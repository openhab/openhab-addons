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
package org.openhab.binding.mielecloud.internal.auth;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Indicates that refreshing the access token failed in a way that does not say anything about the validity of the
 * stored credentials, so retrying later may succeed.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public class TransientOAuthException extends OAuthException {
    private static final long serialVersionUID = 4115365269105587318L;

    public TransientOAuthException(final String message) {
        super(message);
    }

    public TransientOAuthException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
