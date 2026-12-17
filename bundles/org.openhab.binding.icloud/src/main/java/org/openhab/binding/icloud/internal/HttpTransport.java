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

import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Sends one HTTP request. The production implementation uses the JDK {@link java.net.http.HttpClient}; tests replace
 * it with a scripted transport.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
@FunctionalInterface
public interface HttpTransport {

    /**
     * Sends the request and returns the response with the body as {@link String}.
     *
     * @param request the request to send
     * @return the response
     * @throws IOException if an I/O error occurred
     * @throws InterruptedException if the request was interrupted
     */
    HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException;
}
