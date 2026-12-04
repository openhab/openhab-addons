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
package org.openhab.binding.worxlandroid.internal.model;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidErrorCodes;
import org.openhab.binding.worxlandroid.internal.codes.WorxLandroidStatusCodes;

import com.google.gson.JsonObject;

/**
 * Immutable thread-safe snapshot of a Positec mower's full state decoded from REST API and MQTT payloads.
 * Construct via {@link #builder()} or {@link #toBuilder()}.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class MowerSnapshot {
    private final String id;
    private final String serialNumber;
    private final String uuid;
    private final String macAddress;
    private final String name;
    private final String language;
    private final String mqttEndpoint;
    private final String commandInTopic;
    private final String commandOutTopic;
    private final int protocol;
    private final ZoneId timeZone;
    private final boolean online;
    private final String firmwareVersion;
    private final @Nullable Instant lastUpdated;
    private final int lastCommand;
    private final WorxLandroidStatusCodes statusCode;
    private final WorxLandroidErrorCodes errorCode;
    private final boolean locked;
    private final @Nullable Integer rssi;
    private final BatteryState battery;
    private final OrientationState orientation;
    private final MetricsState metrics;
    private final RainState rain;
    private final ZoneState zones;
    private final ScheduleModel schedule;
    private final ModuleState modules;
    private final LocationState location;
    private final LawnState lawn;
    private final AutoScheduleState autoSchedule;
    private final FirmwareState firmware;
    private final WarrantyState warranty;
    private final Set<DeviceCapability> capabilities;
    private final @Nullable JsonObject rawCfg;
    private final @Nullable JsonObject rawDat;

    private MowerSnapshot(Builder builder) {
        this.id = builder.id;
        this.serialNumber = builder.serialNumber;
        this.uuid = builder.uuid;
        this.macAddress = builder.macAddress;
        this.name = builder.name;
        this.language = builder.language;
        this.mqttEndpoint = builder.mqttEndpoint;
        this.commandInTopic = builder.commandInTopic;
        this.commandOutTopic = builder.commandOutTopic;
        this.protocol = builder.protocol;
        this.timeZone = builder.timeZone;
        this.online = builder.online;
        this.firmwareVersion = builder.firmwareVersion;
        this.lastUpdated = builder.lastUpdated;
        this.lastCommand = builder.lastCommand;
        this.statusCode = builder.statusCode;
        this.errorCode = builder.errorCode;
        this.locked = builder.locked;
        this.rssi = builder.rssi;
        this.battery = builder.battery;
        this.orientation = builder.orientation;
        this.metrics = builder.metrics;
        this.rain = builder.rain;
        this.zones = builder.zones;
        this.schedule = builder.schedule;
        this.modules = builder.modules;
        this.location = builder.location;
        this.lawn = builder.lawn;
        this.autoSchedule = builder.autoSchedule;
        this.firmware = builder.firmware;
        this.warranty = builder.warranty;
        this.capabilities = builder.capabilities.isEmpty() ? Set.of()
                : Set.copyOf(EnumSet.copyOf(builder.capabilities));
        this.rawCfg = builder.rawCfg;
        this.rawDat = builder.rawDat;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public String id() {
        return id;
    }

    public String serialNumber() {
        return serialNumber;
    }

    public String uuid() {
        return uuid;
    }

    public String macAddress() {
        return macAddress;
    }

    public String name() {
        return name;
    }

    public String language() {
        return language;
    }

    public String mqttEndpoint() {
        return mqttEndpoint;
    }

    public String commandInTopic() {
        return commandInTopic;
    }

    public String commandOutTopic() {
        return commandOutTopic;
    }

    public int protocol() {
        return protocol;
    }

    public ZoneId timeZone() {
        return timeZone;
    }

    public boolean online() {
        return online;
    }

    public String firmwareVersion() {
        return firmwareVersion;
    }

    public @Nullable Instant lastUpdated() {
        return lastUpdated;
    }

    public int lastCommand() {
        return lastCommand;
    }

    public WorxLandroidStatusCodes statusCode() {
        return statusCode;
    }

    public WorxLandroidErrorCodes errorCode() {
        return errorCode;
    }

    public boolean locked() {
        return locked;
    }

    public @Nullable Integer rssi() {
        return rssi;
    }

    public BatteryState battery() {
        return battery;
    }

    public OrientationState orientation() {
        return orientation;
    }

    public MetricsState metrics() {
        return metrics;
    }

    public RainState rain() {
        return rain;
    }

    public ZoneState zones() {
        return zones;
    }

    public ScheduleModel schedule() {
        return schedule;
    }

    public ModuleState modules() {
        return modules;
    }

    public LocationState location() {
        return location;
    }

    public LawnState lawn() {
        return lawn;
    }

    public AutoScheduleState autoSchedule() {
        return autoSchedule;
    }

    public FirmwareState firmware() {
        return firmware;
    }

    public WarrantyState warranty() {
        return warranty;
    }

    public Set<DeviceCapability> capabilities() {
        return capabilities;
    }

    public @Nullable JsonObject rawCfg() {
        return rawCfg;
    }

    public @Nullable JsonObject rawDat() {
        return rawDat;
    }

    public boolean hasCapability(DeviceCapability capability) {
        return capabilities.contains(capability);
    }

    public int getWifiQuality() {
        Integer signal = rssi;
        if (signal == null) {
            return 0;
        }
        int value = signal;
        return value > -50 ? 4 : value > -60 ? 3 : value > -70 ? 2 : value > -85 ? 1 : 0;
    }

    public MowerSnapshot withOnline(boolean isOnline) {
        return toBuilder().online(isOnline).build();
    }

    /**
     * Fluent builder for {@link MowerSnapshot}.
     */
    public static final class Builder {
        private String id = "";
        private String serialNumber = "";
        private String uuid = "";
        private String macAddress = "";
        private String name = "";
        private String language = "";
        private String mqttEndpoint = "";
        private String commandInTopic = "";
        private String commandOutTopic = "";
        private int protocol = 0;
        private ZoneId timeZone = ZoneOffset.UTC;
        private boolean online = false;
        private String firmwareVersion = "";
        private @Nullable Instant lastUpdated;
        private int lastCommand = 0;
        private WorxLandroidStatusCodes statusCode = WorxLandroidStatusCodes.UNKNOWN;
        private WorxLandroidErrorCodes errorCode = WorxLandroidErrorCodes.UNKNOWN;
        private boolean locked = false;
        private @Nullable Integer rssi;
        private BatteryState battery = BatteryState.EMPTY;
        private OrientationState orientation = OrientationState.EMPTY;
        private MetricsState metrics = MetricsState.EMPTY;
        private RainState rain = RainState.EMPTY;
        private ZoneState zones = ZoneState.EMPTY;
        private ScheduleModel schedule = ScheduleModel.EMPTY;
        private ModuleState modules = ModuleState.EMPTY;
        private LocationState location = LocationState.EMPTY;
        private LawnState lawn = LawnState.EMPTY;
        private AutoScheduleState autoSchedule = AutoScheduleState.EMPTY;
        private FirmwareState firmware = FirmwareState.EMPTY;
        private WarrantyState warranty = WarrantyState.EMPTY;
        private Set<DeviceCapability> capabilities = Set.of();
        private @Nullable JsonObject rawCfg;
        private @Nullable JsonObject rawDat;

        private Builder() {
        }

        private Builder(MowerSnapshot source) {
            this.id = source.id;
            this.serialNumber = source.serialNumber;
            this.uuid = source.uuid;
            this.macAddress = source.macAddress;
            this.name = source.name;
            this.language = source.language;
            this.mqttEndpoint = source.mqttEndpoint;
            this.commandInTopic = source.commandInTopic;
            this.commandOutTopic = source.commandOutTopic;
            this.protocol = source.protocol;
            this.timeZone = source.timeZone;
            this.online = source.online;
            this.firmwareVersion = source.firmwareVersion;
            this.lastUpdated = source.lastUpdated;
            this.lastCommand = source.lastCommand;
            this.statusCode = source.statusCode;
            this.errorCode = source.errorCode;
            this.locked = source.locked;
            this.rssi = source.rssi;
            this.battery = source.battery;
            this.orientation = source.orientation;
            this.metrics = source.metrics;
            this.rain = source.rain;
            this.zones = source.zones;
            this.schedule = source.schedule;
            this.modules = source.modules;
            this.location = source.location;
            this.lawn = source.lawn;
            this.autoSchedule = source.autoSchedule;
            this.firmware = source.firmware;
            this.warranty = source.warranty;
            this.capabilities = source.capabilities;
            this.rawCfg = source.rawCfg;
            this.rawDat = source.rawDat;
        }

        public Builder id(String id) {
            this.id = id;
            return this;
        }

        public Builder serialNumber(String serialNumber) {
            this.serialNumber = serialNumber;
            return this;
        }

        public Builder uuid(String uuid) {
            this.uuid = uuid;
            return this;
        }

        public Builder macAddress(String macAddress) {
            this.macAddress = macAddress;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder language(String language) {
            this.language = language;
            return this;
        }

        public Builder mqttEndpoint(String mqttEndpoint) {
            this.mqttEndpoint = mqttEndpoint;
            return this;
        }

        public Builder commandInTopic(String commandInTopic) {
            this.commandInTopic = commandInTopic;
            return this;
        }

        public Builder commandOutTopic(String commandOutTopic) {
            this.commandOutTopic = commandOutTopic;
            return this;
        }

        public Builder protocol(int protocol) {
            this.protocol = protocol;
            return this;
        }

        public Builder timeZone(ZoneId timeZone) {
            this.timeZone = timeZone;
            return this;
        }

        public Builder online(boolean online) {
            this.online = online;
            return this;
        }

        public Builder firmwareVersion(String firmwareVersion) {
            this.firmwareVersion = firmwareVersion;
            return this;
        }

        public Builder lastUpdated(@Nullable Instant lastUpdated) {
            this.lastUpdated = lastUpdated;
            return this;
        }

        public Builder lastCommand(int lastCommand) {
            this.lastCommand = lastCommand;
            return this;
        }

        public Builder statusCode(WorxLandroidStatusCodes statusCode) {
            this.statusCode = statusCode;
            return this;
        }

        public Builder errorCode(WorxLandroidErrorCodes errorCode) {
            this.errorCode = errorCode;
            return this;
        }

        public Builder locked(boolean locked) {
            this.locked = locked;
            return this;
        }

        public Builder rssi(@Nullable Integer rssi) {
            this.rssi = rssi;
            return this;
        }

        public Builder battery(BatteryState battery) {
            this.battery = battery;
            return this;
        }

        public Builder orientation(OrientationState orientation) {
            this.orientation = orientation;
            return this;
        }

        public Builder metrics(MetricsState metrics) {
            this.metrics = metrics;
            return this;
        }

        public Builder rain(RainState rain) {
            this.rain = rain;
            return this;
        }

        public Builder zones(ZoneState zones) {
            this.zones = zones;
            return this;
        }

        public Builder schedule(ScheduleModel schedule) {
            this.schedule = schedule;
            return this;
        }

        public Builder modules(ModuleState modules) {
            this.modules = modules;
            return this;
        }

        public Builder location(LocationState location) {
            this.location = location;
            return this;
        }

        public Builder lawn(LawnState lawn) {
            this.lawn = lawn;
            return this;
        }

        public Builder autoSchedule(AutoScheduleState autoSchedule) {
            this.autoSchedule = autoSchedule;
            return this;
        }

        public Builder firmware(FirmwareState firmware) {
            this.firmware = firmware;
            return this;
        }

        public Builder warranty(WarrantyState warranty) {
            this.warranty = warranty;
            return this;
        }

        public Builder capabilities(Set<DeviceCapability> capabilities) {
            this.capabilities = capabilities;
            return this;
        }

        public Builder rawCfg(@Nullable JsonObject rawCfg) {
            this.rawCfg = rawCfg;
            return this;
        }

        public Builder rawDat(@Nullable JsonObject rawDat) {
            this.rawDat = rawDat;
            return this;
        }

        public MowerSnapshot build() {
            return new MowerSnapshot(this);
        }
    }
}
