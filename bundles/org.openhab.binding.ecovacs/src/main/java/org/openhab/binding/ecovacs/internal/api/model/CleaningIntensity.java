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
 * How thoroughly the device cleans: in the standard way, quickly or deeply.
 *
 * @author Andreas Rothstein - Initial contribution
 */
@NonNullByDefault
public enum CleaningIntensity {
    STANDARD(0),
    DEEP(1),
    QUICK(2);

    private final int jsonValue;

    CleaningIntensity(int jsonValue) {
        this.jsonValue = jsonValue;
    }

    public int toJsonValue() {
        return jsonValue;
    }

    public static CleaningIntensity fromJsonValue(int value) throws IllegalArgumentException {
        for (CleaningIntensity intensity : values()) {
            if (intensity.jsonValue == value) {
                return intensity;
            }
        }
        throw new IllegalArgumentException("Unknown cleaning intensity " + value);
    }
}
