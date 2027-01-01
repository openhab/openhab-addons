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
package org.openhab.binding.worxlandroid.internal.api.dto;

import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonObject;

/**
 * Wrapper for {@code last_status} returned by the Positec REST API.
 *
 * @author Gaël L'hopital - Initial contribution
 * @author Pauli Anttila - Switched payload to JsonObject for Protocol 0 and Protocol 1 compatibility
 */
@NonNullByDefault
public record LastStatus(@Nullable Instant timestamp, @Nullable JsonObject payload) {
}
