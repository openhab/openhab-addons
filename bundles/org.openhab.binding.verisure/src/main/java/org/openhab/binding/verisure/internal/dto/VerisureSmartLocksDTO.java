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
package org.openhab.binding.verisure.internal.dto;

import static org.openhab.binding.verisure.internal.VerisureBindingConstants.THING_TYPE_SMARTLOCK;

import java.util.Objects;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.verisure.internal.dto.VerisureSmartLockConfigurationDTO.Configuration;
import org.openhab.core.thing.ThingTypeUID;

import com.google.gson.annotations.SerializedName;

/**
 * The smart locks of the Verisure System.
 *
 * @author Jan Gustafsson - Initial contribution
 * @author Pauli Anttila - Updated for smartLocks schema
 */
@NonNullByDefault
public class VerisureSmartLocksDTO extends VerisureBaseThingDTO {

    private @Nullable Configuration configuration;

    public @Nullable Configuration getConfiguration() {
        return configuration;
    }

    public void setConfiguration(@Nullable Configuration configuration) {
        this.configuration = configuration;
    }

    @Override
    public ThingTypeUID getThingTypeUID() {
        return THING_TYPE_SMARTLOCK;
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), configuration);
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) {
            return true;
        }
        if (!super.equals(obj)) {
            return false;
        }
        if (!(obj instanceof VerisureSmartLocksDTO other)) {
            return false;
        }
        return Objects.equals(configuration, other.configuration);
    }

    @Override
    public String toString() {
        return "VerisureSmartLocksDTO [deviceId=" + deviceId + ", configuration=" + configuration + "]";
    }

    public static class LockUser {
        private @Nullable String name;

        public @Nullable String getName() {
            return name;
        }

        @Override
        public int hashCode() {
            return Objects.hash(name);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof LockUser other)) {
                return false;
            }
            return Objects.equals(name, other.name);
        }

        @Override
        public String toString() {
            return "LockUser [name=" + name + "]";
        }
    }

    public static class Doorlock {

        @SerializedName("__typename")
        private @Nullable String typename;
        @SerializedName(value = "lockStatus", alternate = { "currentLockState" })
        private @Nullable String currentLockState;
        private @Nullable String eventTime;
        @SerializedName(value = "lockMethod", alternate = { "method" })
        private @Nullable String method;
        private @Nullable String userString;
        private @Nullable LockUser user;
        private Device device = new Device();
        private @Nullable Boolean motorJam;
        @SerializedName(value = "secureMode", alternate = { "secureModeActive" })
        private boolean secureModeActive;

        public @Nullable String getTypename() {
            return typename;
        }

        public @Nullable String getCurrentLockState() {
            return currentLockState;
        }

        public Device getDevice() {
            return device;
        }

        public @Nullable String getEventTime() {
            return eventTime;
        }

        public @Nullable String getMethod() {
            return method;
        }

        public @Nullable Boolean getMotorJam() {
            return motorJam;
        }

        public boolean isMotorJam() {
            return Boolean.TRUE.equals(motorJam);
        }

        public boolean getSecureModeActive() {
            return secureModeActive;
        }

        public @Nullable String getUserString() {
            LockUser localUser = user;
            if (localUser != null && localUser.getName() != null) {
                return localUser.getName();
            }
            return userString;
        }

        @Override
        public int hashCode() {
            return Objects.hash(currentLockState, device, eventTime, method, motorJam, secureModeActive, typename,
                    userString, user);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof Doorlock other)) {
                return false;
            }
            return Objects.equals(currentLockState, other.currentLockState) && Objects.equals(device, other.device)
                    && Objects.equals(eventTime, other.eventTime) && Objects.equals(method, other.method)
                    && Objects.equals(motorJam, other.motorJam) && secureModeActive == other.secureModeActive
                    && Objects.equals(typename, other.typename) && Objects.equals(userString, other.userString)
                    && Objects.equals(user, other.user);
        }

        @Override
        public String toString() {
            return "Doorlock [typename=" + typename + ", lockStatus=" + currentLockState + ", eventTime=" + eventTime
                    + ", lockMethod=" + method + ", user=" + getUserString() + ", device=" + device + ", motorJam="
                    + motorJam + ", secureMode=" + secureModeActive + "]";
        }
    }
}
