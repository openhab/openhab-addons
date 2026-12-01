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
package org.openhab.binding.netatmo.internal.api.dto;

import java.time.ZonedDateTime;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.netatmo.internal.api.data.NetatmoConstants.TrendDescription;

import com.google.gson.annotations.SerializedName;

/**
 * The {@link Dashboard} holds data returned by API call supporting the dashboard functionality.
 *
 * @author Gaël L'hopital - Initial contribution
 *
 */
@NonNullByDefault
public class Dashboard {
    @SerializedName(value = "time_utc", alternate = { "timestamp" })
    private @Nullable ZonedDateTime timeUtc;

    @SerializedName("BoilerOn")
    private int boilerOn;

    @SerializedName("BoilerOff")
    private int boilerOff;

    @SerializedName(value = "Temperature", alternate = { "temperature" })
    private double temperature;

    @SerializedName(value = "pressure_trend", alternate = { "trend_pressure" })
    private TrendDescription pressureTrend = TrendDescription.UNKNOWN;
    @SerializedName(value = "temp_trend", alternate = { "trend_temperature" })
    private TrendDescription tempTrend = TrendDescription.UNKNOWN;
    private @Nullable ZonedDateTime dateMaxTemp;
    private @Nullable ZonedDateTime dateMinTemp;
    private double minTemp;
    private double maxTemp;
    @SerializedName(value = "AbsolutePressure", alternate = { "pressure_abs" })
    private double absolutePressure;

    @SerializedName(value = "CO2", alternate = { "co2" })
    private double co2;

    @SerializedName(value = "Humidity", alternate = { "humidity" })
    private double humidity;

    @SerializedName(value = "Noise", alternate = { "noise_current" })
    private double noise;

    @SerializedName("noise_avg")
    private @Nullable Double noiseAvg;

    @SerializedName("co2_calibrating")
    private @Nullable Boolean co2Calibrating;
    @SerializedName("homekit_migrated")
    private @Nullable Boolean homekitMigrated;
    @SerializedName("homekit_paired")
    private @Nullable Boolean homekitPaired;
    @SerializedName("hw_version")
    private @Nullable Integer hardwareVersion;
    @SerializedName("rf_amb_status")
    private @Nullable Integer rfAmbientStatus;
    @SerializedName("usb_status")
    private @Nullable Boolean usbStatus;
    @SerializedName("wind_gauge_factory_calibrated")
    private @Nullable Boolean windGaugeFactoryCalibrated;
    private @NonNullByDefault({}) String id;

    @SerializedName(value = "Pressure", alternate = { "pressure", "pressure_sea" })
    private double pressure;

    @SerializedName(value = "Rain", alternate = { "rain" })
    private double rain;
    @SerializedName("sum_rain_1")
    private double sumRain1;
    @SerializedName("sum_rain_24")
    private double sumRain24;

    @SerializedName(value = "WindAngle", alternate = { "windangle" })
    private int windAngle;

    @SerializedName(value = "GustAngle", alternate = { "gustangle" })
    private int gustAngle;

    @SerializedName(value = "WindStrength", alternate = { "windspeed" })
    private int windStrength;

    private int maxWindStr;
    private @Nullable ZonedDateTime dateMaxWindStr;

    @SerializedName(value = "GustStrength", alternate = { "gustspeed" })
    private int gustStrength;

    private int healthIdx;

    public @Nullable ZonedDateTime getTimeUtc() {
        return timeUtc;
    }

    public int getBoilerOn() {
        return boilerOn;
    }

    public int getBoilerOff() {
        return boilerOff;
    }

    public double getTemperature() {
        return temperature;
    }

    public TrendDescription getTempTrend() {
        return tempTrend;
    }

    public @Nullable ZonedDateTime getDateMaxTemp() {
        return dateMaxTemp;
    }

    public @Nullable ZonedDateTime getDateMinTemp() {
        return dateMinTemp;
    }

    public double getMinTemp() {
        return minTemp;
    }

    public double getMaxTemp() {
        return maxTemp;
    }

    public double getAbsolutePressure() {
        return absolutePressure;
    }

    public double getCo2() {
        return co2;
    }

    public double getHumidity() {
        return humidity;
    }

    public double getNoise() {
        return noise;
    }

    public @Nullable Double getNoiseAvg() {
        return noiseAvg;
    }

    public @Nullable Boolean getCo2Calibrating() {
        return co2Calibrating;
    }

    public String getId() {
        return id;
    }

    public Optional<Boolean> getHomekitMigrated() {
        return Optional.ofNullable(homekitMigrated);
    }

    public Optional<Boolean> getHomekitPaired() {
        return Optional.ofNullable(homekitPaired);
    }

    public Optional<Integer> getHardwareVersion() {
        return Optional.ofNullable(hardwareVersion);
    }

    public Optional<Integer> getRfAmbientStatus() {
        return Optional.ofNullable(rfAmbientStatus);
    }

    public Optional<Boolean> getUsbStatus() {
        return Optional.ofNullable(usbStatus);
    }

    public Optional<Boolean> getWindGaugeFactoryCalibrated() {
        return Optional.ofNullable(windGaugeFactoryCalibrated);
    }

    public double getPressure() {
        return pressure;
    }

    public TrendDescription getPressureTrend() {
        return pressureTrend;
    }

    public double getRain() {
        return rain;
    }

    public double getSumRain1() {
        return sumRain1;
    }

    public double getSumRain24() {
        return sumRain24;
    }

    public double getWindAngle() {
        return windAngle;
    }

    public double getGustAngle() {
        return gustAngle;
    }

    public double getWindStrength() {
        return windStrength;
    }

    public double getMaxWindStr() {
        return maxWindStr;
    }

    public @Nullable ZonedDateTime getDateMaxWindStr() {
        return dateMaxWindStr;
    }

    public double getGustStrength() {
        return gustStrength;
    }

    public int getHealthIdx() {
        return healthIdx;
    }
}
