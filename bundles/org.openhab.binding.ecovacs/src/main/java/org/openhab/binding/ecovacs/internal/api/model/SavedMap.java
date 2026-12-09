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
package org.openhab.binding.ecovacs.internal.api.model;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * A map saved on the device, e.g. for a floor of the house.
 *
 * @param angle rotation of the map in degrees, as set in the Ecovacs app
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public record SavedMap(String id, String name, boolean active, int angle) {
}
