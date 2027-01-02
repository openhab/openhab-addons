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
package org.openhab.binding.net.internal.config;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Configuration for the {@code http-server} bridge.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class HttpServerConfiguration extends AbstractSourceConfiguration {
    public HttpServerConfiguration() {
        this.port = 8085;
        this.encoding = "UTF-8";
    }

    public String path = "/";
    public String methods = "POST,PUT";
    public @Nullable String authToken;
    public boolean tls = false;
    public @Nullable String keystorePath;
    public @Nullable String keystorePassword;
}
