/*
 * Copyright (c) 2010-2027 Contributors to the openHAB project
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
package org.openhab.binding.unifi.internal.protect.api.priv.dto.system;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.openhab.binding.unifi.internal.protect.api.priv.dto.base.UniFiProtectModel;
import org.openhab.binding.unifi.internal.protect.api.priv.dto.types.EventType;
import org.openhab.binding.unifi.internal.protect.api.priv.dto.types.SmartDetectObjectType;

import com.google.gson.annotations.SerializedName;

/**
 * Event model for UniFi Protect
 *
 * @author Dan Cunningham - Initial contribution
 */
public class Event extends UniFiProtectModel {

    public EventType type;
    public Instant start;
    public Instant end;
    public Integer score;
    @SerializedName(value = "heatmap", alternate = { "heatmapId" })
    public String heatmapId;
    @SerializedName(value = "camera", alternate = { "cameraId" })
    public String cameraId;
    public List<SmartDetectObjectType> smartDetectTypes;
    public List<String> smartDetectEventIds;
    @SerializedName(value = "thumbnail", alternate = { "thumbnailId" })
    public String thumbnailId;
    public String userId;
    public Instant timestamp;
    public EventMetadata metadata;
    public Instant deletedAt;
    public String deletionType;
    public String category;
    public String subCategory;
    public Boolean isFavorite;
    public List<String> favoriteObjectIds;
    public String partition;
    public String description;

    /**
     * Event metadata containing additional context information
     */
    public static class EventMetadata {
        public String clientPlatform;
        public String reason;
        public String appUpdate;
        public String lightId;
        public String lightName;
        public String type;
        public String sensorId;
        public String sensorName;
        public String sensorType;
        public String doorlockId;
        public String doorlockName;
        public String fromValue;
        public String toValue;
        public String mountType;
        public String status;
        public String alarmType;
        public String deviceId;
        public String mac;
        public List<EventDetectedThumbnail> detectedThumbnails;
        /** Smart detect line status by line id */
        public Map<String, EventLineStatus> linesStatus;
    }

    /**
     * Detected thumbnail information (e.g., license plate recognition)
     */
    public static class EventDetectedThumbnail {
        public Instant clockBestWall;
        public String type;
        public String name;
        public EventThumbnailAttributes attributes;
        public List<EventThumbnailGroup> groups;
    }

    /**
     * Attributes of a detected thumbnail
     */
    public static class EventThumbnailAttributes {
        /** Recognized license plate (vehicles) or name (faces), empty if unknown */
        public String matchedName;
    }

    /**
     * Status of a smart detect line, crossings are counted per event
     */
    public static class EventLineStatus {
        public EventLineCrossings person;
        public EventLineCrossings vehicle;
        public EventLineCrossings animal;
    }

    /**
     * Number of crossings of a smart detect line by direction
     */
    public static class EventLineCrossings {
        public Integer crosslineA2B;
        public Integer crosslineB2A;
    }

    /**
     * Group information for detected thumbnails
     */
    public static class EventThumbnailGroup {
        public String id;
        public String name;
        public String matchedName;
        public Integer confidence;
    }
}
