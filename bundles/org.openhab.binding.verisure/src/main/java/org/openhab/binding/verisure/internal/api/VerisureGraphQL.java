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
package org.openhab.binding.verisure.internal.api;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Factory for Verisure GraphQL queries and mutations aligned with the Verisure automation API.
 *
 * @author Pauli Anttila - Initial contribution
 */
@NonNullByDefault
public final class VerisureGraphQL {

    public static final String OP_FETCH_ALL_INSTALLATIONS = "fetchAllInstallations";
    public static final String OP_ARM_STATE = "ArmState";
    public static final String OP_SMART_LOCK = "SmartLock";
    public static final String OP_SMART_LOCK_CONFIGURATION = "DoorLockConfiguration";
    public static final String OP_CLIMATE = "Climate";
    public static final String OP_CLIMATE_THRESHOLDS = "ClimateThresholds";
    public static final String OP_DOOR_WINDOW = "DoorWindow";
    public static final String OP_SMART_PLUG = "SmartPlug";
    public static final String OP_BROADBAND = "Broadband";
    public static final String OP_USER_TRACKINGS = "userTrackings";
    public static final String OP_EVENT_LOG = "EventLog";
    public static final String OP_FIRMWARE = "Firmware";
    public static final String OP_VACATION_MODE = "VacationMode";
    public static final String OP_COMMUNICATION_STATE = "communicationState";
    public static final String OP_MOUSE = "Mouse";
    public static final String OP_SYSTEM_HEALTH = "SystemHealth";
    public static final String OP_BATTERY_STATUS = "BatteryStatus";
    public static final String OP_ARM_STATE_ARM_AWAY = "armStateArmAway";
    public static final String OP_ARM_STATE_ARM_HOME = "armStateArmHome";
    public static final String OP_ARM_STATE_DISARM = "armStateDisarm";
    public static final String OP_DOOR_LOCK = "DoorLock";
    public static final String OP_DOOR_UNLOCK = "DoorUnlock";
    public static final String OP_DOOR_LOCK_CHANGE_CONFIG = "DoorLockUpdateConfig";
    public static final String OP_SMART_PLUG_STATE = "UpdateState";
    public static final String OP_ARM_STATE_DRY_RUN = "ArmStateDryRun";
    public static final String OP_ARM_STATE_DRY_RUN_STATUS = "ArmStateDryRunStatus";
    public static final String OP_UPDATE_THRESHOLDS = "updateThresholdsSettings";
    public static final String OP_REFRESH_CLIMATE = "RefreshClimateSensorValues";
    public static final String OP_CAMERA = "Camera";
    public static final String OP_CAMERAS_LAST_IMAGE = "CamerasLastImage";
    public static final String OP_CAMERA_CAPTURE_REQUEST = "cccp";
    public static final String OP_CAMERA_CAPTURE_STATUS = "queryCaptureImageRequestStatus";

    public static final List<String> DEFAULT_EVENT_CATEGORIES = List.of("INTRUSION", "FIRE", "SOS", "WATER", "ANIMAL",
            "TECHNICAL", "WARNING", "ARM", "DISARM", "LOCK", "UNLOCK", "PICTURE", "CLIMATE", "CAMERA_SETTINGS",
            "DOORWINDOW_STATE_OPENED", "DOORWINDOW_STATE_CLOSED", "USERTRACKING");

    private VerisureGraphQL() {
    }

    /**
     * Typed GraphQL operation payload.
     */
    public record GraphQLOperation(String operationName, JsonObject variables, String query) {

        public JsonObject toJsonObject() {
            JsonObject obj = new JsonObject();
            obj.addProperty("operationName", operationName);
            obj.add("variables", variables);
            obj.addProperty("query", query);
            return obj;
        }
    }

    public static GraphQLOperation fetchAllInstallations(String email) {
        JsonObject vars = new JsonObject();
        vars.addProperty("email", email);
        String query = """
                query fetchAllInstallations($email: String!) {
                  account(email: $email) {
                    installations {
                      giid
                      alias
                      customerType
                      dealerId
                      subsidiary
                      locale
                      pinCodeLength
                      address {
                        street
                        city
                        postalNumber
                      }
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_FETCH_ALL_INSTALLATIONS, vars, query);
    }

    public static GraphQLOperation armState(String giid) {
        String query = """
                query ArmState($giid: String!) {
                  installation(giid: $giid) {
                    armState {
                      type
                      statusType
                      date
                      name
                      changedVia
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_ARM_STATE, giidVars(giid), query);
    }

    public static GraphQLOperation smartLocks(String giid) {
        String query = """
                query SmartLock($giid: String!) {
                  installation(giid: $giid) {
                    smartLocks {
                      device {
                        deviceLabel
                        area
                        __typename
                      }
                      lockStatus
                      eventTime
                      secureMode
                      lockMethod
                      user {
                        name
                      }
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_SMART_LOCK, giidVars(giid), query);
    }

    public static GraphQLOperation smartLockConfiguration(String giid) {
        String query = """
                query DoorLockConfiguration($giid: String!) {
                  installation(giid: $giid) {
                    smartLocks {
                      device {
                        deviceLabel
                        __typename
                      }
                      configuration {
                        ... on YaleLockConfiguration {
                          autoLockEnabled
                          voiceLevel
                          volume
                          __typename
                        }
                        __typename
                      }
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_SMART_LOCK_CONFIGURATION, giidVars(giid), query);
    }

    public static GraphQLOperation climates(String giid) {
        String query = """
                query Climate($giid: String!) {
                  installation(giid: $giid) {
                    climates {
                      device {
                        deviceLabel
                        area
                        gui {
                          label
                          __typename
                        }
                        __typename
                      }
                      humidityEnabled
                      humidityTimestamp
                      humidityValue
                      temperatureTimestamp
                      temperatureValue
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_CLIMATE, giidVars(giid), query);
    }

    public static GraphQLOperation climateThresholds(String giid) {
        String query = """
                query ClimateThresholds($giid: String!) {
                  installation(giid: $giid) {
                    climates {
                      device {
                        deviceLabel
                        __typename
                      }
                      thresholds {
                        sensorType
                        min
                        max
                        minActive
                        maxActive
                        __typename
                      }
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_CLIMATE_THRESHOLDS, giidVars(giid), query);
    }

    public static GraphQLOperation doorWindows(String giid) {
        String query = """
                query DoorWindow($giid: String!) {
                  installation(giid: $giid) {
                    doorWindows {
                      device {
                        deviceLabel
                        __typename
                      }
                      area
                      type
                      state
                      wired
                      reportTime
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_DOOR_WINDOW, giidVars(giid), query);
    }

    public static GraphQLOperation smartPlugs(String giid) {
        String query = """
                query SmartPlug($giid: String!) {
                  installation(giid: $giid) {
                    smartplugs {
                      device {
                        deviceLabel
                        area
                        __typename
                      }
                      currentState
                      icon
                      isHazardous
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_SMART_PLUG, giidVars(giid), query);
    }

    public static GraphQLOperation broadband(String giid) {
        String query = """
                query Broadband($giid: String!) {
                  installation(giid: $giid) {
                    broadband {
                      testDate
                      isBroadbandConnected
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_BROADBAND, giidVars(giid), query);
    }

    public static GraphQLOperation userTrackings(String giid) {
        String query = """
                query userTrackings($giid: String!) {
                  installation(giid: $giid) {
                    userTrackings {
                      isCallingUser
                      webAccount
                      status
                      xbnContactId
                      currentLocationName
                      deviceId
                      name
                      currentLocationTimestamp
                      deviceName
                      currentLocationId
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_USER_TRACKINGS, giidVars(giid), query);
    }

    public static GraphQLOperation eventLog(String giid, int offset, int pagesize, List<String> eventCategories) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("offset", offset);
        vars.addProperty("pagesize", pagesize);
        JsonArray categories = new JsonArray();
        for (String category : eventCategories) {
            categories.add(category);
        }
        vars.add("eventCategories", categories);
        String query = """
                query EventLog($giid: String!, $offset: Int!, $pagesize: Int!, $eventCategories: [String], $fromDate: String, $toDate: String, $eventContactIds: [String]) {
                  installation(giid: $giid) {
                    eventLog(offset: $offset, pagesize: $pagesize, eventCategories: $eventCategories, eventContactIds: $eventContactIds, fromDate: $fromDate, toDate: $toDate) {
                      moreDataAvailable
                      pagedList {
                        device {
                          deviceLabel
                          area
                          gui {
                            label
                            __typename
                          }
                          __typename
                        }
                        gatewayArea
                        eventType
                        eventCategory
                        eventSource
                        eventId
                        eventTime
                        userName
                        armState
                        userType
                        climateValue
                        sensorType
                        eventCount
                        __typename
                      }
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_EVENT_LOG, vars, query);
    }

    public static GraphQLOperation firmware(String giid) {
        String query = """
                query Firmware($giid: String!) {
                  installation(giid: $giid) {
                    firmware {
                      status {
                        latestFirmware
                        gateways {
                          deviceLabel
                          reportedRunningFirmware
                          __typename
                        }
                        __typename
                      }
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_FIRMWARE, giidVars(giid), query);
    }

    public static GraphQLOperation vacationMode(String giid) {
        String query = """
                query VacationMode($giid: String!) {
                  installation(giid: $giid) {
                    vacationMode {
                      active
                      fromDate
                      toDate
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_VACATION_MODE, giidVars(giid), query);
    }

    public static GraphQLOperation communicationState(String giid) {
        String query = """
                query communicationState($giid: String!) {
                  installation(giid: $giid) {
                    communicationState {
                      hardwareCarrierType
                      result
                      mediaType
                      device {
                        deviceLabel
                        area
                        gui {
                          label
                          __typename
                        }
                        __typename
                      }
                      testDate
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_COMMUNICATION_STATE, giidVars(giid), query);
    }

    public static GraphQLOperation mice(String giid) {
        String query = """
                query Mouse($giid: String!) {
                  installation(giid: $giid) {
                    mice {
                      device {
                        deviceLabel
                        area
                        gui {
                          support
                          __typename
                        }
                        __typename
                      }
                      type
                      detections {
                        count
                        gatewayTime
                        nodeTime
                        duration
                        __typename
                      }
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_MOUSE, giidVars(giid), query);
    }

    public static GraphQLOperation systemHealth(String giid) {
        String query = """
                query SystemHealth($giid: String!) {
                  installation(giid: $giid) {
                    systemHealthAlerts {
                      urgencyType
                      alertType
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_SYSTEM_HEALTH, giidVars(giid), query);
    }

    public static GraphQLOperation batteryStatus(String giid) {
        String query = """
                query BatteryStatus($giid: String!) {
                  installation(giid: $giid) {
                    deviceBatteryLifeCycle {
                      devices {
                        device {
                          deviceLabel
                          __typename
                        }
                        status
                        predictionData {
                          estimatedBatteryPercentage
                          __typename
                        }
                        __typename
                      }
                      __typename
                    }
                    __typename
                  }
                }
                """;
        return new GraphQLOperation(OP_BATTERY_STATUS, giidVars(giid), query);
    }

    public static GraphQLOperation armAway(String giid, String code) {
        return armAway(giid, code, false);
    }

    public static GraphQLOperation armAway(String giid, String code, boolean forceArm) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("code", code);
        vars.addProperty("forceArm", forceArm);
        String query = """
                mutation armStateArmAway($giid: String!, $code: String!, $forceArm: Boolean) {
                  armStateArmAway(giid: $giid, code: $code, forceArm: $forceArm)
                }
                """;
        return new GraphQLOperation(OP_ARM_STATE_ARM_AWAY, vars, query);
    }

    public static GraphQLOperation armHome(String giid, String code) {
        return armHome(giid, code, false);
    }

    public static GraphQLOperation armHome(String giid, String code, boolean forceArm) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("code", code);
        vars.addProperty("forceArm", forceArm);
        String query = """
                mutation armStateArmHome($giid: String!, $code: String!, $forceArm: Boolean) {
                  armStateArmHome(giid: $giid, code: $code, forceArm: $forceArm)
                }
                """;
        return new GraphQLOperation(OP_ARM_STATE_ARM_HOME, vars, query);
    }

    public static GraphQLOperation disarm(String giid, String code) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("code", code);
        String query = """
                mutation armStateDisarm($giid: String!, $code: String!) {
                  armStateDisarm(giid: $giid, code: $code)
                }
                """;
        return new GraphQLOperation(OP_ARM_STATE_DISARM, vars, query);
    }

    public static GraphQLOperation doorLock(String giid, String deviceLabel, String code) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("deviceLabel", deviceLabel);
        JsonObject input = new JsonObject();
        input.addProperty("code", code);
        vars.add("input", input);
        String query = """
                mutation DoorLock($giid: String!, $deviceLabel: String!, $input: LockDoorInput!) {
                  DoorLock(giid: $giid, deviceLabel: $deviceLabel, input: $input)
                }
                """;
        return new GraphQLOperation(OP_DOOR_LOCK, vars, query);
    }

    public static GraphQLOperation doorUnlock(String giid, String deviceLabel, String code) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("deviceLabel", deviceLabel);
        JsonObject input = new JsonObject();
        input.addProperty("code", code);
        vars.add("input", input);
        String query = """
                mutation DoorUnlock($giid: String!, $deviceLabel: String!, $input: LockDoorInput!) {
                  DoorUnlock(giid: $giid, deviceLabel: $deviceLabel, input: $input)
                }
                """;
        return new GraphQLOperation(OP_DOOR_UNLOCK, vars, query);
    }

    public static GraphQLOperation doorLockChangeConfig(String giid, String deviceLabel,
            @Nullable Boolean autoLockEnabled, @Nullable String voiceLevel, @Nullable String volume) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("deviceLabel", deviceLabel);
        JsonObject input = new JsonObject();
        if (autoLockEnabled != null) {
            input.addProperty("autoLockEnabled", autoLockEnabled);
        }
        if (voiceLevel != null) {
            input.addProperty("voiceLevel", voiceLevel);
        }
        if (volume != null) {
            input.addProperty("volume", volume);
        }
        vars.add("input", input);
        String query = """
                mutation DoorLockUpdateConfig($giid: String!, $deviceLabel: String!, $input: DoorLockUpdateConfigInput!) {
                  DoorLockUpdateConfig(giid: $giid, deviceLabel: $deviceLabel, input: $input)
                }
                """;
        return new GraphQLOperation(OP_DOOR_LOCK_CHANGE_CONFIG, vars, query);
    }

    public static GraphQLOperation smartPlugState(String giid, String deviceLabel, boolean state) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("deviceLabel", deviceLabel);
        vars.addProperty("state", state);
        String query = """
                mutation UpdateState($giid: String!, $deviceLabel: String!, $state: Boolean!) {
                  SmartPlugSetState(giid: $giid, input: [{deviceLabel: $deviceLabel, state: $state}])
                }
                """;
        return new GraphQLOperation(OP_SMART_PLUG_STATE, vars, query);
    }

    public static GraphQLOperation armStateDryRun(String giid) {
        String query = """
                mutation ArmStateDryRun($giid: String!) {
                  armStateDryRun(giid: $giid)
                }
                """;
        return new GraphQLOperation(OP_ARM_STATE_DRY_RUN, giidVars(giid), query);
    }

    public static GraphQLOperation armStateDryRunStatus(String giid, String transactionId) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("transactionId", transactionId);
        String query = """
                query ArmStateDryRunStatus($giid: String!, $transactionId: String!) {
                  installation(giid: $giid) {
                    armState {
                      dryRunStatus(transactionId: $transactionId) {
                        status {
                          status
                        }
                        result {
                          deviceViolations {
                            deviceLabel
                            violation
                          }
                        }
                      }
                    }
                  }
                }
                """;
        return new GraphQLOperation(OP_ARM_STATE_DRY_RUN_STATUS, vars, query);
    }

    public static GraphQLOperation updateClimateThresholds(String giid, String deviceLabel, JsonArray input) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("deviceLabel", deviceLabel);
        vars.add("input", input);
        String query = """
                mutation updateThresholdsSettings($giid: String!, $deviceLabel: String!, $input: [ClimateUpdateDeviceSensorThresholdInput]!) {
                  ClimateUpdateDeviceSensorThreshold(giid: $giid, deviceLabel: $deviceLabel, input: $input)
                }
                """;
        return new GraphQLOperation(OP_UPDATE_THRESHOLDS, vars, query);
    }

    public static GraphQLOperation refreshClimateSensorValues(String giid) {
        String query = """
                mutation RefreshClimateSensorValues($giid: String!) {
                  ClimateRefreshSensorValues(giid: $giid)
                }
                """;
        return new GraphQLOperation(OP_REFRESH_CLIMATE, giidVars(giid), query);
    }

    public static GraphQLOperation cameras(String giid) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("all", true);
        String query = """
                query Camera($giid: String!, $all: Boolean!) {
                  installation(giid: $giid) {
                    cameras(allCameras: $all) {
                      visibleOnCard
                      initiallyConfigured
                      imageCaptureAllowed
                      imageCaptureAllowedByArmstate
                      device {
                        deviceLabel
                        area
                        __typename
                      }
                      latestCameraSeries {
                        image {
                          imageId
                          imageStatus
                          captureTime
                          url
                        }
                      }
                    }
                  }
                }
                """;
        return new GraphQLOperation(OP_CAMERA, vars, query);
    }

    public static GraphQLOperation camerasLastImage(String giid) {
        String query = """
                query CamerasLastImage($giid: String!) {
                  installation(giid: $giid) {
                    cameraContentProvider {
                      latestImage {
                        deviceLabel
                        mediaId
                        contentType
                        contentUrl
                        timestamp
                        duration
                        thumbnailUrl
                        bitRate
                        width
                        height
                        codec
                      }
                    }
                  }
                }
                """;
        return new GraphQLOperation(OP_CAMERAS_LAST_IMAGE, giidVars(giid), query);
    }

    public static GraphQLOperation cameraCaptureRequest(String giid, String deviceLabel, String resolution) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("deviceLabel", deviceLabel);
        vars.addProperty("resolution", resolution);
        vars.addProperty("deviceIdentifier", "openHAB");
        String query = """
                mutation cccp($giid: String!, $deviceLabel: String!, $resolution: String!, $deviceIdentifier: String) {
                  ContentProviderCaptureImageRequest(giid: $giid, deviceLabel: $deviceLabel, resolution: $resolution, deviceIdentifier: $deviceIdentifier) {
                    requestId
                  }
                }
                """;
        return new GraphQLOperation(OP_CAMERA_CAPTURE_REQUEST, vars, query);
    }

    public static GraphQLOperation cameraCaptureStatus(String giid, String deviceLabel, long requestId) {
        JsonObject vars = giidVars(giid);
        vars.addProperty("deviceLabel", deviceLabel);
        vars.addProperty("requestId", requestId);
        String query = """
                query queryCaptureImageRequestStatus($giid: String!, $deviceLabel: String!, $requestId: BigInt!) {
                  installation(giid: $giid) {
                    cameraContentProvider {
                      captureImageRequestStatus(deviceLabel: $deviceLabel, requestId: $requestId) {
                        mediaRequestStatus
                      }
                    }
                  }
                }
                """;
        return new GraphQLOperation(OP_CAMERA_CAPTURE_STATUS, vars, query);
    }

    private static JsonObject giidVars(String giid) {
        JsonObject vars = new JsonObject();
        vars.addProperty("giid", giid);
        return vars;
    }
}
