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
package org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json;

import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * @author Stefan Höhn - Initial contribution
 */
public class ProtectStateReport {
    // Not every protect state report contains every flag
    // Set while the mower waits for its PIN, e.g. after power-on
    @SerializedName("isPinCode")
    public @Nullable Integer isPinCode;
    // Set after the STOP button was pressed, until the task is continued on the mower
    @SerializedName("isLocked")
    public @Nullable Integer isLocked;
    // Set while the mower waits for the configured delay after the rain sensor dried
    @SerializedName("isRainDelay")
    public @Nullable Integer isRainDelay;

    public Flags toFlags() {
        return new Flags(asFlag(isPinCode), asFlag(isLocked), asFlag(isRainDelay));
    }

    private static @Nullable Boolean asFlag(@Nullable Integer value) {
        return value != null ? value != 0 : null;
    }

    public record Flags(@Nullable Boolean pinRequired, @Nullable Boolean stopLocked, @Nullable Boolean rainDelay) {
    }
}
