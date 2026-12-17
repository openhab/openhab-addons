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
package org.openhab.binding.icloud.internal.auth;

import java.util.Locale;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * How the 2-FA code is delivered, as configured at the account Thing.
 *
 * @author Simon Spielmann - Initial contribution
 */
@NonNullByDefault
public enum TwoFactorMethod {
    /** The binding chooses among the routes the account offers: push to the Apple devices, SMS, trusted device. */
    AUTO,
    /** SMS only. */
    SMS;

    /**
     * @param value value of the configuration parameter
     * @return the method, {@link #AUTO} for a missing, blank or unknown value
     */
    public static TwoFactorMethod fromConfig(@Nullable String value) {
        if (value != null && "sms".equals(value.trim().toLowerCase(Locale.ROOT))) {
            return SMS;
        }
        return AUTO;
    }
}
