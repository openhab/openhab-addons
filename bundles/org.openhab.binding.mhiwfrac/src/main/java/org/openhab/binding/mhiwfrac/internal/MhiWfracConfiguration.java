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
package org.openhab.binding.mhiwfrac.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Configuration of an aircon thing.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public class MhiWfracConfiguration {
    public String host = "";
    public int port = MhiWfracBindingConstants.DEFAULT_PORT;
    /** Poll interval in seconds. */
    public int refreshInterval = 30;
    /** Request timeout in seconds. */
    public int timeout = 10;
    /** Optional fixed operator ID. */
    public String operatorId = "";
}
