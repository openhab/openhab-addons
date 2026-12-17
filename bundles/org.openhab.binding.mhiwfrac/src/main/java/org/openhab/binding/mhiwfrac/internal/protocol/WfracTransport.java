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
package org.openhab.binding.mhiwfrac.internal.protocol;

import java.io.IOException;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.JsonObject;

/**
 * Sends one command body to a WF-RAC module and returns its JSON answer.
 *
 * @author Thomas May - Initial contribution
 */
@NonNullByDefault
public interface WfracTransport {
    JsonObject post(String command, JsonObject body, int timeoutMs) throws IOException;
}
