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
 * How fast or thoroughly the device cleans.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public enum CleaningSpeed {
    STANDARD(0),
    DEEP(1),
    FAST(2);

    private final int jsonValue;

    CleaningSpeed(int jsonValue) {
        this.jsonValue = jsonValue;
    }

    public int toJsonValue() {
        return jsonValue;
    }

    public static CleaningSpeed fromJsonValue(int value) throws IllegalArgumentException {
        for (CleaningSpeed speed : values()) {
            if (speed.jsonValue == value) {
                return speed;
            }
        }
        throw new IllegalArgumentException("Unknown cleaning speed " + value);
    }
}
