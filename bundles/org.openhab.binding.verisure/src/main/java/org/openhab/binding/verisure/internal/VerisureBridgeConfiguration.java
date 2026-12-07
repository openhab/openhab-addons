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
package org.openhab.binding.verisure.internal;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

/**
 * Configuration class for VerisureBridgeHandler bridge used to connect to the
 * Verisure MyPage.
 *
 * @author Jarle Hjortland - Initial contribution
 * @author Pauli Anttila - Added MFA configuration parameters
 */
@NonNullByDefault
public class VerisureBridgeConfiguration {
    public String username = "";
    public String password = "";
    public int refresh = 600;
    public int climateRefresh = 0;
    public @Nullable String pin;
    public String mfaMethod = "auto";
    public @Nullable String mfaCode;

    @Override
    public String toString() {
        String localMfaCode = mfaCode;
        return "VerisureBridgeConfiguration [username=" + username + ", password=***, refresh=" + refresh
                + ", climateRefresh=" + climateRefresh + ", pin=" + (pin != null ? "***" : "null") + ", mfaMethod="
                + mfaMethod + ", mfaCode=" + (localMfaCode != null && !localMfaCode.isBlank() ? "***" : "null") + "]";
    }
}
