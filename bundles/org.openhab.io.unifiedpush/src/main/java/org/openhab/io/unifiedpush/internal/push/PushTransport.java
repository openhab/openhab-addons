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
package org.openhab.io.unifiedpush.internal.push;

import java.net.URI;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Sends the HTTP POST of a WebPush request. Separated from {@link WebPushSender} so the status handling can be
 * tested without network access.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public interface PushTransport {

    /**
     * Posts the body to the endpoint without following redirects.
     *
     * @return the response; completes exceptionally on network errors and timeouts
     */
    CompletableFuture<Response> post(URI endpoint, Map<String, String> headers, byte[] body);

    /**
     * @param status the HTTP status
     * @param retryAfter the value of the {@code Retry-After} header, if present
     */
    record Response(int status, @Nullable String retryAfter) {
    }
}
