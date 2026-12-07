#
# Copyright (c) 2010-2026 Contributors to the openHAB project
#
# See the NOTICE file(s) distributed with this work for additional
# information.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0
#
# SPDX-License-Identifier: EPL-2.0
#
"""In-memory Verisure installation state for the local cloud mock server."""

from __future__ import annotations

from datetime import datetime, timezone
import threading
import uuid


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.000Z")


class InstallationState:
    """Thread-safe simulated Verisure installation supporting all openHAB Thing types."""

    def __init__(self, giid: str = "1234567890", alias: str = "Home", pin: str = "1234") -> None:
        self._lock = threading.Lock()
        self.giid = giid
        self.alias = alias
        self.pin = pin
        self.arm_status = "DISARMED"
        self.arm_changed_by = "Mock User"
        self.arm_changed_via = "APP"
        self.arm_date = utc_now_iso()

        self.smart_locks = {
            "LOCK 1234": {
                "deviceLabel": "LOCK 1234",
                "area": "Front Door",
                "lockStatus": "LOCKED",
                "eventTime": utc_now_iso(),
                "secureMode": False,
                "lockMethod": "APP",
                "user": {"name": "Mock User"},
                "autoLockEnabled": True,
                "voiceLevel": "NORMAL",
                "volume": "LOW",
            }
        }
        self.smart_plugs = {
            "PLUG 1111": {
                "deviceLabel": "PLUG 1111",
                "area": "Living Room",
                "currentState": "OFF",
                "icon": "LAMP",
                "isHazardous": False,
            }
        }
        self.climates = [
            {
                "device": {
                    "deviceLabel": "SMOKE 1111",
                    "area": "Hallway",
                    "gui": {"label": "SMOKE2", "__typename": "DeviceGui"},
                    "__typename": "Device",
                },
                "humidityEnabled": True,
                "humidityTimestamp": utc_now_iso(),
                "humidityValue": 45.5,
                "temperatureTimestamp": utc_now_iso(),
                "temperatureValue": 21.4,
                "thresholds": [
                    {
                        "sensorType": "TEMPERATURE",
                        "min": 15.0,
                        "max": 30.0,
                        "minActive": True,
                        "maxActive": False,
                        "__typename": "ClimateThreshold",
                    }
                ],
                    "__typename": "Climate",
                },
                {
                    "device": {
                        "deviceLabel": "WATER 3333",
                        "area": "Kitchen Sink",
                        "gui": {"label": "WATER1", "__typename": "DeviceGui"},
                        "__typename": "Device",
                    },
                    "humidityEnabled": False,
                    "humidityTimestamp": None,
                    "humidityValue": 0.0,
                    "temperatureTimestamp": utc_now_iso(),
                    "temperatureValue": 19.8,
                    "thresholds": [],
                    "__typename": "Climate",
                },
                {
                    "device": {
                        "deviceLabel": "SIREN 5555",
                        "area": "Living Room",
                        "gui": {"label": "SIREN1", "__typename": "DeviceGui"},
                        "__typename": "Device",
                    },
                    "humidityEnabled": True,
                    "humidityTimestamp": utc_now_iso(),
                    "humidityValue": 43.0,
                    "temperatureTimestamp": utc_now_iso(),
                    "temperatureValue": 22.1,
                    "thresholds": [],
                    "__typename": "Climate",
                },
                {
                    "device": {
                        "deviceLabel": "NIGHT 6666",
                        "area": "Bedroom",
                        "gui": {"label": "VOICEBOX1", "__typename": "DeviceGui"},
                        "__typename": "Device",
                    },
                    "humidityEnabled": False,
                    "humidityTimestamp": None,
                    "humidityValue": 0.0,
                    "temperatureTimestamp": utc_now_iso(),
                    "temperatureValue": 20.5,
                    "thresholds": [],
                    "__typename": "Climate",
                },
            ]
        self.door_windows = [
            {
                "device": {"deviceLabel": "DW 2222", "area": "Kitchen Window", "__typename": "Device"},
                "area": "Kitchen Window",
                "type": "WINDOW",
                "state": "CLOSED",
                "wired": False,
                "reportTime": utc_now_iso(),
                "__typename": "DoorWindow",
            }
        ]
        self.dry_run_transactions: dict[str, dict] = {}
        self.camera_request_seq = 1000
        self.cameras = {
            "CAM 4444": {
                "deviceLabel": "CAM 4444",
                "area": "Living Room",
                "visibleOnCard": True,
                "initiallyConfigured": True,
                "imageCaptureAllowed": True,
                "imageCaptureAllowedByArmstate": True,
                "mediaId": "img-1",
                "mediaFile": "img-1.png",
                "contentType": "image/png",
                "captureTime": utc_now_iso(),
                "width": 320,
                "height": 180,
            }
        }
        self.events = [
            {
                "device": {
                    "deviceLabel": "LOCK 1234",
                    "area": "Front Door",
                    "gui": {"label": "YALE", "__typename": "DeviceGui"},
                    "__typename": "Device",
                },
                "gatewayArea": "Hallway",
                "eventType": "LM",
                "eventCategory": "LOCK",
                "eventSource": "APP",
                "eventId": "100001",
                "eventTime": utc_now_iso(),
                "userName": "Mock User",
                "armState": self.arm_status,
                "userType": "OWNER",
                "climateValue": None,
                "sensorType": None,
                "eventCount": 1,
                "__typename": "EventLogEntry",
            }
        ]

    def handle_graphql(
        self, operation_name: str, variables: dict, base_url: str = "http://127.0.0.1:8081"
    ) -> dict:
        with self._lock:
            if operation_name == "fetchAllInstallations":
                return {
                    "data": {
                        "account": {
                            "installations": [
                                {
                                    "giid": self.giid,
                                    "alias": self.alias,
                                    "customerType": "RESIDENTIAL",
                                    "dealerId": "SE",
                                    "subsidiary": "SE",
                                    "locale": "sv_SE",
                                    "pinCodeLength": len(self.pin),
                                    "address": {
                                        "street": "Mockgatan 1",
                                        "city": "Stockholm",
                                        "postalNumber": "11122",
                                    },
                                    "__typename": "Installation",
                                }
                            ],
                            "__typename": "Account",
                        }
                    }
                }

            if operation_name == "ArmState":
                return {
                    "data": {
                        "installation": {
                            "armState": {
                                "type": "ARM_STATE",
                                "statusType": self.arm_status,
                                "date": self.arm_date,
                                "name": self.arm_changed_by,
                                "changedVia": self.arm_changed_via,
                                "__typename": "ArmState",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name in ("armStateArmAway", "armStateArmHome", "armStateDisarm"):
                if variables.get("code") != self.pin:
                    return {"errors": [{"message": "Invalid PIN", "data": {"errorCode": "VAL_00001"}}]}
                mapping = {
                    "armStateArmAway": "ARMED_AWAY",
                    "armStateArmHome": "ARMED_HOME",
                    "armStateDisarm": "DISARMED",
                }
                self.arm_status = mapping[operation_name]
                self.arm_date = utc_now_iso()
                return {"data": {operation_name: True}}

            if operation_name == "armCheck":
                return {
                    "data": {
                        "installation": {
                            "armCheck": {
                                "allowed": True,
                                "allowedForFirstLine": True,
                                "errorCodes": [],
                                "__typename": "ArmCheck",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "ArmStateDryRun":
                tx_id = str(uuid.uuid4())
                self.dry_run_transactions[tx_id] = {"status": "DONE", "violations": []}
                return {"data": {"armStateDryRun": tx_id}}

            if operation_name == "ArmStateDryRunStatus":
                tx = self.dry_run_transactions.get(variables.get("transactionId", ""), {"status": "DONE", "violations": []})
                return {
                    "data": {
                        "installation": {
                            "armState": {
                                "dryRunStatus": {
                                    "status": {"status": tx["status"]},
                                    "result": {"deviceViolations": tx["violations"]},
                                }
                            }
                        }
                    }
                }

            if operation_name == "Camera":
                cams = []
                for cam in self.cameras.values():
                    cams.append(
                        {
                            "visibleOnCard": cam["visibleOnCard"],
                            "initiallyConfigured": cam["initiallyConfigured"],
                            "imageCaptureAllowed": cam["imageCaptureAllowed"],
                            "imageCaptureAllowedByArmstate": cam["imageCaptureAllowedByArmstate"],
                            "device": {
                                "deviceLabel": cam["deviceLabel"],
                                "area": cam["area"],
                                "__typename": "Device",
                            },
                            "latestCameraSeries": {
                                "image": {
                                    "imageId": cam["mediaId"],
                                    "imageStatus": "AVAILABLE",
                                    "captureTime": cam["captureTime"],
                                    "url": f"{base_url}/media/{cam['mediaFile']}",
                                }
                            },
                        }
                    )
                return {"data": {"installation": {"cameras": cams, "__typename": "Installation"}}}

            if operation_name == "CamerasLastImage":
                latest = []
                for cam in self.cameras.values():
                    media_url = f"{base_url}/media/{cam['mediaFile']}"
                    latest.append(
                        {
                            "deviceLabel": cam["deviceLabel"],
                            "mediaId": cam["mediaId"],
                            "contentType": cam["contentType"],
                            "contentUrl": media_url,
                            "timestamp": cam["captureTime"],
                            "duration": 0,
                            "thumbnailUrl": media_url,
                            "bitRate": 0,
                            "width": cam["width"],
                            "height": cam["height"],
                            "codec": "JPEG",
                        }
                    )
                return {
                    "data": {
                        "installation": {
                            "cameraContentProvider": {"latestImage": latest},
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "cccp":
                label = variables.get("deviceLabel", "")
                cam = self.cameras.get(label)
                if cam is None:
                    return {"errors": [{"message": f"Unknown camera {label}", "data": {"errorCode": "VAL_00002"}}]}
                self.camera_request_seq += 1
                req_id = self.camera_request_seq
                cam["mediaId"] = f"img-{req_id}"
                cam["mediaFile"] = f"img-{req_id}.png"
                cam["captureTime"] = utc_now_iso()
                return {"data": {"ContentProviderCaptureImageRequest": {"requestId": req_id}}}

            if operation_name == "queryCaptureImageRequestStatus":
                return {
                    "data": {
                        "installation": {
                            "cameraContentProvider": {
                                "captureImageRequestStatus": {"mediaRequestStatus": "SUCCESS"}
                            }
                        }
                    }
                }

            if operation_name == "SmartLock":
                locks = []
                for lock in self.smart_locks.values():
                    locks.append(
                        {
                            "device": {
                                "deviceLabel": lock["deviceLabel"],
                                "area": lock["area"],
                                "__typename": "Device",
                            },
                            "lockStatus": lock["lockStatus"],
                            "eventTime": lock["eventTime"],
                            "secureMode": lock["secureMode"],
                            "lockMethod": lock["lockMethod"],
                            "user": lock["user"],
                            "__typename": "SmartLock",
                        }
                    )
                return {"data": {"installation": {"smartLocks": locks, "__typename": "Installation"}}}

            if operation_name == "DoorLockConfiguration":
                configs = []
                for lock in self.smart_locks.values():
                    configs.append(
                        {
                            "device": {"deviceLabel": lock["deviceLabel"], "__typename": "Device"},
                            "configuration": {
                                "autoLockEnabled": lock["autoLockEnabled"],
                                "voiceLevel": lock["voiceLevel"],
                                "volume": lock["volume"],
                                "__typename": "YaleLockConfiguration",
                            },
                            "__typename": "SmartLock",
                        }
                    )
                return {"data": {"installation": {"smartLocks": configs, "__typename": "Installation"}}}

            if operation_name in ("DoorLock", "DoorUnlock"):
                code = (variables.get("input") or {}).get("code")
                if code != self.pin:
                    return {"errors": [{"message": "Invalid PIN", "data": {"errorCode": "VAL_00001"}}]}
                label = variables.get("deviceLabel")
                if label in self.smart_locks:
                    self.smart_locks[label]["lockStatus"] = "LOCKED" if operation_name == "DoorLock" else "UNLOCKED"
                    self.smart_locks[label]["eventTime"] = utc_now_iso()
                    return {"data": {operation_name: True}}
                return {"errors": [{"message": "Unknown lock", "data": {"errorCode": "DEV_00001"}}]}

            if operation_name == "DoorLockUpdateConfig":
                label = variables.get("deviceLabel")
                inp = variables.get("input") or {}
                if label in self.smart_locks:
                    for key in ("autoLockEnabled", "voiceLevel", "volume"):
                        if key in inp:
                            self.smart_locks[label][key] = inp[key]
                    return {"data": {"DoorLockUpdateConfig": True}}
                return {"errors": [{"message": "Unknown lock", "data": {"errorCode": "DEV_00001"}}]}

            if operation_name in ("Climate", "ClimateThresholds"):
                return {"data": {"installation": {"climates": self.climates, "__typename": "Installation"}}}

            if operation_name == "DoorWindow":
                return {"data": {"installation": {"doorWindows": self.door_windows, "__typename": "Installation"}}}

            if operation_name == "SmartPlug":
                plugs = [
                    {
                        "device": {"deviceLabel": p["deviceLabel"], "area": p["area"], "__typename": "Device"},
                        "currentState": p["currentState"],
                        "icon": p["icon"],
                        "isHazardous": p["isHazardous"],
                        "__typename": "SmartPlug",
                    }
                    for p in self.smart_plugs.values()
                ]
                return {"data": {"installation": {"smartplugs": plugs, "__typename": "Installation"}}}

            if operation_name == "UpdateState":
                label = variables.get("deviceLabel")
                if label in self.smart_plugs:
                    self.smart_plugs[label]["currentState"] = "ON" if variables.get("state") else "OFF"
                    return {"data": {"SmartPlugSetState": True}}
                return {"errors": [{"message": "Unknown smart plug", "data": {"errorCode": "DEV_00001"}}]}

            if operation_name == "Broadband":
                return {
                    "data": {
                        "installation": {
                            "broadband": {
                                "testDate": utc_now_iso(),
                                "isBroadbandConnected": True,
                                "__typename": "Broadband",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "userTrackings":
                return {
                    "data": {
                        "installation": {
                            "userTrackings": [
                                {
                                    "isCallingUser": True,
                                    "webAccount": "mock@example.com",
                                    "status": "ACTIVE",
                                    "xbnContactId": "1",
                                    "currentLocationName": "Home",
                                    "deviceId": "phone-1",
                                    "name": "Mock User",
                                    "currentLocationTimestamp": utc_now_iso(),
                                    "deviceName": "iPhone",
                                    "currentLocationId": "HOME",
                                    "__typename": "UserTracking",
                                }
                            ],
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "EventLog":
                return {
                    "data": {
                        "installation": {
                            "eventLog": {
                                "moreDataAvailable": False,
                                "pagedList": self.events,
                                "__typename": "EventLog",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "Firmware":
                return {
                    "data": {
                        "installation": {
                            "firmware": {
                                "status": {
                                    "latestFirmware": "2.4.0",
                                    "gateways": [
                                        {
                                            "deviceLabel": "GW 9999",
                                            "reportedRunningFirmware": "2.4.0",
                                            "__typename": "GatewayFirmware",
                                        }
                                    ],
                                    "__typename": "FirmwareStatus",
                                },
                                "__typename": "Firmware",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "VacationMode":
                return {
                    "data": {
                        "installation": {
                            "vacationMode": {
                                "active": False,
                                "fromDate": None,
                                "toDate": None,
                                "__typename": "VacationMode",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "communicationState":
                now = utc_now_iso()
                return {
                    "data": {
                        "installation": {
                            "communicationState": [
                                {
                                    "hardwareCarrierType": "ETH",
                                    "result": "OK",
                                    "mediaType": "UDP",
                                    "device": {
                                        "deviceLabel": "GW 9999",
                                        "area": "Hallway",
                                        "gui": {"label": "GW-VBOX", "__typename": "DeviceGui"},
                                        "__typename": "Device",
                                    },
                                    "testDate": now,
                                    "__typename": "CommunicationState",
                                },
                                {
                                    "hardwareCarrierType": "GSM",
                                    "result": "OK",
                                    "mediaType": "SMS",
                                    "device": {
                                        "deviceLabel": "GW 9999",
                                        "area": "Hallway",
                                        "gui": {"label": "GW-VBOX", "__typename": "DeviceGui"},
                                        "__typename": "Device",
                                    },
                                    "testDate": now,
                                    "__typename": "CommunicationState",
                                },
                            ],
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name == "Mouse":
                return {"data": {"installation": {"mice": [], "__typename": "Installation"}}}

            if operation_name == "SystemHealth":
                return {"data": {"installation": {"systemHealthAlerts": [], "__typename": "Installation"}}}

            if operation_name == "BatteryStatus":
                return {
                    "data": {
                        "installation": {
                            "deviceBatteryLifeCycle": {
                                "devices": [
                                    {
                                        "device": {"deviceLabel": "LOCK 1234", "__typename": "Device"},
                                        "status": "OK",
                                        "predictionData": {"estimatedBatteryPercentage": 85, "__typename": "Prediction"},
                                        "__typename": "BatteryDevice",
                                    }
                                ],
                                "__typename": "BatteryLifeCycle",
                            },
                            "__typename": "Installation",
                        }
                    }
                }

            if operation_name in ("updateThresholdsSettings", "RefreshClimateSensorValues"):
                return {"data": {operation_name: True}}

            return {"errors": [{"message": f"Unsupported operation: {operation_name}", "data": {"errorCode": "GRAPHQL_VALIDATION_FAILED"}}]}
