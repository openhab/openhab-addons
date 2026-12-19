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
package org.openhab.binding.ecovacs.internal.api.model;

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.annotations.SerializedName;

/**
 * @author Danny Baumann - Initial contribution
 */
@NonNullByDefault
public enum DeviceCapability {
    @SerializedName("mopping_system")
    MOPPING_SYSTEM,
    @SerializedName("main_brush")
    MAIN_BRUSH,
    @SerializedName("voice_reporting")
    VOICE_REPORTING,
    @SerializedName("spot_area_cleaning")
    SPOT_AREA_CLEANING,
    @SerializedName("free_clean_command")
    FREE_CLEAN_FOR_SPOT_AREA,
    @SerializedName("custom_area_cleaning")
    CUSTOM_AREA_CLEANING,
    @SerializedName("single_room_cleaning")
    SINGLE_ROOM_CLEANING,
    @SerializedName("scenario_cleaning")
    SCENARIO_CLEANING,
    @SerializedName("clean_speed_control")
    CLEAN_SPEED_CONTROL,
    @SerializedName("mapping")
    MAPPING,
    @SerializedName("auto_empty_station")
    AUTO_EMPTY_STATION,
    @SerializedName("read_network_info")
    READ_NETWORK_INFO,
    @SerializedName("true_detect_3d")
    TRUE_DETECT_3D,
    @SerializedName("unit_care_lifespan")
    UNIT_CARE_LIFESPAN,
    @SerializedName("uses_clean_results_log_api")
    USES_CLEAN_RESULTS_LOG_API,
    @SerializedName("uses_work_state_query")
    USES_WORK_STATE_QUERY,
    @SerializedName("round_mop_lifespan")
    ROUND_MOP_LIFESPAN,
    @SerializedName("air_drying")
    AIR_DRYING,
    @SerializedName("custom_water_amount")
    CUSTOM_WATER_AMOUNT,
    @SerializedName("map_outlines")
    MAP_OUTLINES,
    @SerializedName("mowing")
    MOWING,
    @SerializedName("zone_mowing")
    ZONE_MOWING,
    @SerializedName("edge_mowing")
    EDGE_MOWING,
    @SerializedName("cutting_height")
    CUTTING_HEIGHT,
    @SerializedName("remote_cutting_height")
    REMOTE_CUTTING_HEIGHT,
    @SerializedName("rain_detection")
    RAIN_DETECTION,
    @SerializedName("safe_protect")
    SAFE_PROTECT,
    @SerializedName("child_lock")
    CHILD_LOCK,
    @SerializedName("moveup_warning")
    MOVEUP_WARNING,
    // implicit capabilities added in code
    EDGE_CLEANING,
    SPOT_CLEANING,
    EXTENDED_CLEAN_SPEED_CONTROL,
    EXTENDED_CLEAN_LOG_RECORD,
    DEFAULT_CLEAN_COUNT_SETTING
}
