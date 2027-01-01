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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * Immutable lawn configuration snapshot (area in m² and perimeter in m).
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public record LawnState(double sizeSqm, double perimeterMeters) {
    public static final LawnState EMPTY = new LawnState(0.0, 0.0);
}
