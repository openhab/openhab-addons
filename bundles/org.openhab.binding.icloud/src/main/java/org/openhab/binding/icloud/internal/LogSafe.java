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
package org.openhab.binding.icloud.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Helpers to keep secrets out of log output.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
final class LogSafe {

    private LogSafe() {
    }

    /**
     * Removes the values of the query parameters, so only their names remain.
     *
     * @param url URL to print
     * @return the URL with query parameter names only, for example {@code https://host/path?clientId&dsid}
     */
    static String url(String url) {
        int query = url.indexOf('?');
        if (query < 0) {
            return url;
        }
        StringBuilder result = new StringBuilder(url.substring(0, query + 1));
        String[] pairs = url.substring(query + 1).split("&");
        for (int i = 0; i < pairs.length; i++) {
            int eq = pairs[i].indexOf('=');
            if (i > 0) {
                result.append('&');
            }
            result.append(eq < 0 ? pairs[i] : pairs[i].substring(0, eq));
        }
        return result.toString();
    }
}
