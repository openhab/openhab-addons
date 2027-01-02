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
package org.openhab.binding.shelly.internal.api2.dto;

import java.util.List;

import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/**
 * {@link ShellyStorageJsonDTO} includes the structures used for the Storage component's (Shelly Camera microSD card or
 * NFS share) JSON mapping.
 *
 * @author Markus Michels - Initial contribution
 */
public class ShellyStorageJsonDTO {

    public static class Shelly2DeviceStatusStorage {
        public @Nullable Boolean present; // SD card detected or NFS share mounted
        public @Nullable Boolean active; // filesystem mounted and ready
        @SerializedName("fs_size")
        public @Nullable Long fsSize; // bytes, 0 when not active
        @SerializedName("fs_free")
        public @Nullable Long fsFree; // bytes, 0 when not active
        public @Nullable List<String> errors; // absent when there are none
    }
}
