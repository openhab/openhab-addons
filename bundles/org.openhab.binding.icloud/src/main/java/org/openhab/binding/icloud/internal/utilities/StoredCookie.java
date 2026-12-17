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
package org.openhab.binding.icloud.internal.utilities;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A cookie as received from Apple and persisted with the session. The value is kept exactly as received, including
 * surrounding quotes.
 *
 * @param name cookie name
 * @param value cookie value, verbatim
 * @param domain domain the cookie belongs to, lower case, without leading dot
 * @param path path the cookie belongs to
 * @param expiresEpochSeconds expiry as epoch seconds, {@code 0} for a session cookie
 * @param secure send only over https
 * @param httpOnly informational, the binding is not a script environment
 * @param hostOnly {@code true} if the cookie was set without {@code Domain} and matches only the exact host
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public record StoredCookie(String name, String value, String domain, String path, long expiresEpochSeconds,
        boolean secure, boolean httpOnly, boolean hostOnly) {
}
