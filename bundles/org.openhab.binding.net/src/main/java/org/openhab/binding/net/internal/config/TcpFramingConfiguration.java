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

/**
 * Shared TCP framing configuration for {@code tcp-server} and {@code tcp-client}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public class TcpFramingConfiguration extends AbstractSourceConfiguration {
    public String framing = "RAW";
    public String frameDelimiter = "\\n";
    public int frameLength = 16;
    public int frameIdleTimeout = 100;
    public int maxFrameSize = 65536;
    public boolean tls = false;
}
