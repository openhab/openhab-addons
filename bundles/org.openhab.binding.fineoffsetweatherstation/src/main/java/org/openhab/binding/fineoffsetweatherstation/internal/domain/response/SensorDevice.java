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
package org.openhab.binding.fineoffsetweatherstation.internal.domain.response;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.fineoffsetweatherstation.internal.domain.SensorGatewayBinding;

/**
 * HHolds all available information of a sensor device.
 *
 * @author Andreas Berger - Initial contribution
 */
@NonNullByDefault
public class SensorDevice {
    private final int id;
    private final SensorGatewayBinding sensorGatewayBinding;
    private final BatteryStatus batteryStatus;
    private final int signal;
    private final @Nullable String name;

    public SensorDevice(int id, SensorGatewayBinding sensorGatewayBinding, BatteryStatus batteryStatus, int signal) {
        this(id, sensorGatewayBinding, batteryStatus, signal, null);
    }

    private SensorDevice(int id, SensorGatewayBinding sensorGatewayBinding, BatteryStatus batteryStatus, int signal,
            @Nullable String name) {
        this.id = id;
        this.sensorGatewayBinding = sensorGatewayBinding;
        this.batteryStatus = batteryStatus;
        this.signal = signal;
        this.name = name;
    }

    /**
     * @return this sensor with the name the user gave it on the gateway
     */
    public SensorDevice withName(@Nullable String name) {
        return new SensorDevice(id, sensorGatewayBinding, batteryStatus, signal, name);
    }

    /**
     * @return the name the user gave the sensor on the gateway, or {@code null} if none is known
     */
    public @Nullable String getName() {
        return name;
    }

    public int getId() {
        return id;
    }

    public SensorGatewayBinding getSensorGatewayBinding() {
        return sensorGatewayBinding;
    }

    public BatteryStatus getBatteryStatus() {
        return batteryStatus;
    }

    public int getSignal() {
        return signal;
    }

    @Override
    public String toString() {
        return "SensorDevice{" + "id=" + id + ", sensor=" + sensorGatewayBinding + ", batteryStatus=" + batteryStatus
                + ", signal=" + signal + '}';
    }
}
