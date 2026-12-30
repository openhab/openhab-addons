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
package org.openhab.binding.zendure.internal.api;

import java.util.List;

import com.google.gson.annotations.SerializedName;

/**
 * The {@link ZendureReportDTO} is the answer of a device to a request of <code>/properties/report</code>.
 * Fields that are not part of the answer are <code>null</code>, as the properties differ between models and firmware
 * versions.
 *
 * @author Michael Haener - Initial contribution
 */
public class ZendureReportDTO {

    public String sn;
    public String product;
    public Properties properties;
    public List<Pack> packData;

    /**
     * Properties of the whole device.
     */
    public static class Properties {
        public Integer electricLevel;
        public Integer packState;
        public Integer socLimit;
        public Integer socStatus;
        public Integer heatState;
        @SerializedName("BatVolt")
        public Integer batVolt;

        public Integer gridInputPower;
        public Integer outputHomePower;
        /** Power into the battery, despite its name. */
        public Integer outputPackPower;
        /** Power out of the battery, despite its name. */
        public Integer packInputPower;
        public Integer solarInputPower;
        public Integer gridOffPower;

        public Integer acMode;
        public Integer inputLimit;
        public Integer outputLimit;
        public Integer chargeMaxLimit;
        public Integer inverseMaxPower;
        public Integer minSoc;
        public Integer socSet;
        public Integer smartMode;

        public Integer hyperTmp;
        public Integer rssi;
        @SerializedName("is_error")
        public Integer isError;
        public Integer faultLevel;
    }

    /**
     * Properties of a single battery pack.
     */
    public static class Pack {
        public String sn;
        public Integer socLevel;
        public Integer state;
        public Integer power;
        public Integer maxTemp;
        public Integer totalVol;
        public Integer batcur;
        public Integer minVol;
        public Integer maxVol;
        public Integer heatState;
    }
}
