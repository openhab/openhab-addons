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

package org.openhab.binding.tedee.internal.handler;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.tedee.internal.api.TedeeApiException;
import org.openhab.binding.tedee.internal.api.TedeeClient;

import com.google.gson.JsonObject;

/**
 * Provides Tedee operations to child handlers through a bridge handler.
 *
 * @author Alex Goll - Initial contribution
 * @author Alexander Goll - PIN creation support
 */
@NonNullByDefault
public interface TedeeTransportProvider extends TedeeClient {

    boolean ready();

    @Override
    void createPin(int id, JsonObject pin) throws TedeeApiException;
}
