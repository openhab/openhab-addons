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
package org.openhab.binding.ecovacs.internal.api.impl;

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice;
import org.openhab.binding.ecovacs.internal.api.EcovacsDevice.EventListener;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.BatteryReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.ChargeInfoReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.ChargeReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.CleanReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.CleanReportV2;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.ErrorReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.MapTraceReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.MowerStateReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.PositionReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.ProtectStateReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.StatsReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.WaterInfoReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.deviceapi.json.WorkStateReport;
import org.openhab.binding.ecovacs.internal.api.impl.dto.response.portal.PortalIotCommandJsonResponse.JsonResponsePayloadWrapper;
import org.openhab.binding.ecovacs.internal.api.model.CleanMode;
import org.openhab.binding.ecovacs.internal.api.model.DeviceType;
import org.openhab.binding.ecovacs.internal.api.util.DataParsingException;
import org.slf4j.Logger;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSyntaxException;

/**
 * @author Danny Baumann - Initial contribution
 */
@NonNullByDefault
class JsonReportParser implements ReportParser {
    private final EcovacsDevice device;
    private final EventListener listener;
    private final Gson gson;
    private final Logger logger;
    private String lastFirmwareVersion = "";

    JsonReportParser(EcovacsDevice device, EventListener listener, ProtocolVersion version, Gson gson, Logger logger) {
        this.device = device;
        this.listener = listener;
        this.gson = gson;
        this.logger = logger;
    }

    @Override
    public void handleMessage(String eventName, String payload) throws DataParsingException {
        // Handle fwburypoint events separately - they have a different body structure
        // (fields directly in body, not nested in body.data)
        if (switch (eventName) {
            case "onfwburypoint-bd_task-mow-auto-stop", "onfwburypoint-bd_task-mow-schedule-stop",
                    "onfwburypoint-bd_task-mow-spotarea-stop", "onfwburypoint-bd_task-mow-border-stop" ->
                true;
            default -> false;
        }) {
            handleMowTaskStop(payload);
            return;
        }

        JsonResponsePayloadWrapper response;
        try {
            response = gson.fromJson(payload, JsonResponsePayloadWrapper.class);
        } catch (JsonSyntaxException e) {
            // The onFwBuryPoint-bd_sysinfo sends a JSON array instead of the expected JsonResponsePayloadBody object.
            // Since we don't do anything with it anyway, just ignore it
            logger.debug("{}: Got invalid JSON data ({}), ignoring payload: {}", device.getSerialNumber(),
                    e.getMessage(), payload);
            response = null;
        }
        if (response == null) {
            return;
        }
        String firmwareVersion = response.header == null ? null : response.header.firmwareVersion;
        if (firmwareVersion != null && !lastFirmwareVersion.equals(firmwareVersion)) {
            lastFirmwareVersion = firmwareVersion;
            listener.onFirmwareVersionChanged(device, lastFirmwareVersion);
        }
        if (eventName.startsWith("on")) {
            eventName = eventName.substring(2);
        } else if (eventName.startsWith("report")) {
            eventName = eventName.substring(6);
        }
        if (device.getDeviceType() == DeviceType.MOWER && ("cleaninfo".equals(eventName)
                || "cleaninfo_v2".equals(eventName) || "scheduletaskinfo".equals(eventName))) {
            MowerStateReport report = payloadAs(response, MowerStateReport.class);
            CleanMode mode = report.getMode(gson);
            if (mode != null) {
                listener.onMowerStateUpdated(device, mode, Optional.ofNullable(report.getTaskType()));
            }
            return;
        }

        switch (eventName) {
            case "battery": {
                BatteryReport report = payloadAs(response, BatteryReport.class);
                listener.onBatteryLevelUpdated(device, report.percent);
                break;
            }
            case "chargestate": {
                ChargeReport report = payloadAs(response, ChargeReport.class);
                listener.onChargingStateUpdated(device, report.isCharging != 0);
                break;
            }
            case "chargeinfo": {
                ChargeInfoReport report = payloadAs(response, ChargeInfoReport.class);
                String state = report.state;
                if ("goCharging".equals(state)) {
                    listener.onReturningToDockUpdated(device, true);
                } else if ("idle".equals(state)) {
                    listener.onReturningToDockUpdated(device, false);
                }
                break;
            }
            case "protectstate": {
                ProtectStateReport report = payloadAs(response, ProtectStateReport.class);
                var flags = report.toFlags();
                if (flags.pinRequired() != null || flags.stopLocked() != null || flags.rainDelay() != null) {
                    listener.onProtectStateUpdated(device, flags);
                }
                break;
            }
            case "cleaninfo": {
                CleanReport report = payloadAs(response, CleanReport.class);
                CleanMode mode = report.determineCleanMode(gson);
                if (mode == null) {
                    throw new DataParsingException("Could not get clean mode from response " + payload);
                }
                CleanReport.CleanStateReport cleanState = report.cleanState;
                String area = cleanState != null ? cleanState.getAreaDefinition() : null;
                handleCleanModeChange(mode, area);
                break;
            }
            case "cleaninfo_v2": {
                CleanReportV2 report = payloadAs(response, CleanReportV2.class);
                CleanMode mode = report.determineCleanMode(gson);
                if (mode == null) {
                    throw new DataParsingException("Could not get clean mode from response " + payload);
                }
                String area = report.cleanState != null && report.cleanState.content != null
                        ? report.cleanState.content.areaDefinition
                        : null;
                handleCleanModeChange(mode, area);
                break;
            }
            case "error": {
                ErrorReport report = payloadAs(response, ErrorReport.class);
                if (report.errorCodes.isEmpty()) {
                    listener.onErrorReported(device, 0);
                } else {
                    for (Integer code : report.errorCodes) {
                        listener.onErrorReported(device, code);
                    }
                }
                // Error reports have a different payload and must not reach the stats parser.
                break;
            }
            case "stats": {
                StatsReport report = payloadAs(response, StatsReport.class);
                Integer mowedArea = report.mowedArea;
                // The presence of mowedArea identifies a mower report, even when the area is zero.
                // Reports without mowedArea go to the vacuum cleaning stats callback.
                if (mowedArea != null) {
                    listener.onMowingStatsUpdated(device, mowedArea, report.timeInSeconds);
                } else {
                    listener.onCleaningStatsUpdated(device, report.area, report.timeInSeconds);
                }
                break;
            }
            case "waterinfo": {
                WaterInfoReport report = payloadAs(response, WaterInfoReport.class);
                listener.onWaterSystemPresentUpdated(device, report.waterPlatePresent != 0);
                break;
            }
            case "pos": {
                PositionReport report = payloadAs(response, PositionReport.class);
                listener.onMapPositionsUpdated(device, report.toPositions());
                break;
            }
            case "maptrace": {
                MapTraceReport report = payloadAs(response, MapTraceReport.class);
                listener.onMapTraceUpdated(device, report.toTrace());
                break;
            }
            case "workstate": {
                WorkStateReport report = payloadAs(response, WorkStateReport.class);
                CleanMode mode = report.determineCleanMode(gson);
                if (mode == null) {
                    throw new DataParsingException("Could not get clean mode from response " + payload);
                }
                handleCleanModeChange(mode, null);
                break;
            }
            // more possible events (unused for now):
            // - "evt" -> EventReport
            // - "lifespan" -> ComponentLifeSpanReport
            // - "speed" -> SpeedReport
            default:
                logger.trace("{}: Ignoring unhandled event '{}': {}", device.getSerialNumber(), eventName, payload);
                break;
        }
    }

    private void handleCleanModeChange(CleanMode mode, @Nullable String areaDefinition) {
        if (mode == CleanMode.CUSTOM_AREA) {
            logger.debug("{}: Custom area cleaning stated with area definition {}", device.getSerialNumber(),
                    areaDefinition);
        }
        listener.onCleaningModeUpdated(device, mode, Optional.ofNullable(areaDefinition));
    }

    private <T> T payloadAs(JsonResponsePayloadWrapper response, Class<T> clazz) throws DataParsingException {
        @Nullable
        T payload = gson.fromJson(response.body.payload, clazz);
        if (payload == null) {
            throw new DataParsingException("Null payload in response " + response);
        }
        return payload;
    }

    private void handleMowTaskStop(String payload) {
        try {
            JsonObject root = gson.fromJson(payload, JsonObject.class);
            JsonElement bodyElement = root != null ? root.get("body") : null;
            if (bodyElement == null || !bodyElement.isJsonObject()) {
                return;
            }
            JsonObject body = bodyElement.getAsJsonObject();
            JsonElement area = body.has("mowedArea") ? body.get("mowedArea") : body.get("cuttedArea");
            JsonElement time = body.get("time");
            JsonElement timestamp = body.get("ts");
            if (area == null || !area.isJsonPrimitive() || time == null || !time.isJsonPrimitive() || timestamp == null
                    || !timestamp.isJsonPrimitive()) {
                return;
            }
            double mowedAreaSqCm = area.getAsDouble() * 10000;
            double seconds = time.getAsDouble();
            long start = timestamp.getAsLong() / 1000;
            if (start > 0 && Double.isFinite(seconds) && seconds >= 0 && seconds <= Integer.MAX_VALUE
                    && Double.isFinite(mowedAreaSqCm) && mowedAreaSqCm >= 0 && mowedAreaSqCm <= Integer.MAX_VALUE) {
                listener.onMowingSessionFinished(device, start, (int) Math.round(seconds),
                        (int) Math.round(mowedAreaSqCm));
            }
        } catch (JsonParseException | NumberFormatException e) {
            logger.debug("{}: Could not parse mow task stop event: {}", device.getSerialNumber(), e.getMessage());
        }
    }
}
