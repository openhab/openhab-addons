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
 * Whether the device vacuums, mops or both.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public enum WorkMode {
    VACUUM_AND_MOP(0),
    VACUUM(1),
    MOP(2),
    MOP_AFTER_VACUUM(3);

    private final int jsonValue;

    WorkMode(int jsonValue) {
        this.jsonValue = jsonValue;
    }

    public int toJsonValue() {
        return jsonValue;
    }

    public static WorkMode fromJsonValue(int value) throws IllegalArgumentException {
        for (WorkMode mode : values()) {
            if (mode.jsonValue == value) {
                return mode;
            }
        }
        throw new IllegalArgumentException("Unknown work mode " + value);
    }
}
