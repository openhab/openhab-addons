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
package org.openhab.io.unifiedpush.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link UnifiedPushConfiguration} holds the add-on configuration, see {@code OH-INF/config/config.xml}.
 *
 * @author Dominik Heidinger - Initial contribution
 */
@NonNullByDefault
public class UnifiedPushConfiguration {
    public String vapidSubject = "https://www.openhab.org";
    public int ttl = 86400;
    public int maxDevicesPerUser = 20;
    public int historySize = 100;
    public int historyMaxAgeDays = 30;
    public boolean allowHttpEndpoints = false;
    public boolean allowPrivateEndpoints = false;
    public int deviceExpiryDays = 180;

    @Override
    public String toString() {
        return "UnifiedPushConfiguration [vapidSubject=" + vapidSubject + ", ttl=" + ttl + ", maxDevicesPerUser="
                + maxDevicesPerUser + ", historySize=" + historySize + ", historyMaxAgeDays=" + historyMaxAgeDays
                + ", allowHttpEndpoints=" + allowHttpEndpoints + ", allowPrivateEndpoints=" + allowPrivateEndpoints
                + ", deviceExpiryDays=" + deviceExpiryDays + "]";
    }
}
