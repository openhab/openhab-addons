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
package org.openhab.binding.worxlandroid.internal.model;

import java.time.Instant;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Immutable warranty metadata snapshot.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record WarrantyState(boolean registered, @Nullable Instant expiresAt, @Nullable Boolean expired) {
    public static final WarrantyState EMPTY = new WarrantyState(false, null, null);
}
