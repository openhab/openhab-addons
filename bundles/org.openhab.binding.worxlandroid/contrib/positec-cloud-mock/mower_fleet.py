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
"""Virtual Positec mower fleet (Protocol 0 Worx, Protocol 1 Vision, Protocol 1 Kress RTKn)."""

from __future__ import annotations

import copy
import json
import logging
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

LOGGER = logging.getLogger("positec.fleet")

VISION_FIXTURE = (
    Path(__file__).resolve().parent.parent.parent
    / "src"
    / "test"
    / "resources"
    / "fixtures"
    / "mqtt_response_vision.json"
)


class VirtualMower:
    def __init__(self, product_item: dict[str, Any], cloud: str) -> None:
        self.cloud = cloud
        self.item: dict[str, Any] = copy.deepcopy(product_item)
        self.firmware_upgrade: dict[str, Any] = {
            "has_ota_upgrade": True,
            "mandatory": False,
            "upgrade_failed": False,
            "product": {"version": "3.36.0+1", "released_at": "2026-05-01"},
        }

    @property
    def serial_number(self) -> str:
        return self.item["serial_number"]

    @property
    def protocol(self) -> int:
        return int(self.item.get("protocol", 0))

    @property
    def command_in(self) -> str:
        return self.item["mqtt_topics"]["command_in"]

    @property
    def command_out(self) -> str:
        return self.item["mqtt_topics"]["command_out"]

    @property
    def payload(self) -> dict[str, Any]:
        return self.item["last_status"]["payload"]

    def touch_timestamp(self) -> None:
        now = datetime.now(timezone.utc)
        self.item["last_status"]["timestamp"] = now.strftime("%Y-%m-%d %H:%M:%S")
        if self.protocol == 0:
            self.payload["cfg"]["dt"] = now.strftime("%d/%m/%Y")
            self.payload["cfg"]["tm"] = now.strftime("%H:%M:%S")
        else:
            self.payload["dat"]["tm"] = now.strftime("%Y-%m-%dT%H:%M:%S.%f")[:-3] + "Z"

    def apply_mqtt_command(self, cmd_data: dict[str, Any]) -> dict[str, Any]:
        cfg = self.payload.setdefault("cfg", {})
        dat = self.payload.setdefault("dat", {})

        if "id" in cmd_data:
            cfg["id"] = cmd_data["id"]

        if "cmd" in cmd_data:
            cmd = int(cmd_data["cmd"])
            cfg["cmd"] = cmd
            if cmd == 1:  # START
                dat["ls"] = 7
                dat["le"] = 0
                dat.setdefault("bt", {})["c"] = 0
            elif cmd == 2:  # STOP / PAUSE
                dat["ls"] = 34
            elif cmd in (3, 9):  # HOME / SAFE_HOME
                dat["ls"] = 1
                dat.setdefault("bt", {})["c"] = 1
            elif cmd == 4:  # ZONE TRAINING
                dat["ls"] = 31
            elif cmd == 5:  # LOCK
                dat["lk"] = 1
                self.item["locked"] = True
            elif cmd == 6:  # UNLOCK
                dat["lk"] = 0
                self.item["locked"] = False
            elif cmd == 7:  # RESTART
                dat["ls"] = 1
            elif cmd == 101:  # P1 EDGE CUT
                dat["ls"] = 32

        # Protocol 0 flat fields
        if "rd" in cmd_data:
            cfg["rd"] = int(cmd_data["rd"])
        if "tq" in cmd_data:
            cfg["tq"] = int(cmd_data["tq"])
        if "mz" in cmd_data:
            cfg["mz"] = cmd_data["mz"]
        if "mzv" in cmd_data:
            cfg["mzv"] = cmd_data["mzv"]

        # Protocol 1 wrapped cfg
        if isinstance(cmd_data.get("cfg"), dict):
            sub_cfg = cmd_data["cfg"]
            if "rd" in sub_cfg:
                cfg["rd"] = int(sub_cfg["rd"])
            if "tq" in sub_cfg:
                cfg["tq"] = int(sub_cfg["tq"])

        # Schedule updates
        if isinstance(cmd_data.get("sc"), dict):
            sc = cfg.setdefault("sc", {})
            for key, value in cmd_data["sc"].items():
                sc[key] = value
            if "ots" in cmd_data["sc"]:
                ots = cmd_data["sc"]["ots"]
                if ots.get("wtm", 0) > 0:
                    dat["ls"] = 7
                elif ots.get("bc") == 1:
                    dat["ls"] = 32
            if "once" in cmd_data["sc"]:
                once = cmd_data["sc"]["once"]
                if once.get("time", 0) > 0:
                    dat["ls"] = 7

        # Modules (ACS, Off-Limits, Position Light, Cutting Height)
        if isinstance(cmd_data.get("modules"), dict):
            mods = cfg.setdefault("modules", {})
            for mod_key, mod_val in cmd_data["modules"].items():
                if isinstance(mod_val, dict):
                    mods.setdefault(mod_key, {}).update(mod_val)

        # Protocol 1 border cut & RTK zone cutting height
        if isinstance(cmd_data.get("cut"), dict):
            cfg.setdefault("cut", {}).update(cmd_data["cut"])
        if isinstance(cmd_data.get("zs"), list):
            cfg.setdefault("rtk", {})["zs"] = cmd_data["zs"]

        self.touch_timestamp()
        return copy.deepcopy(self.payload)

    def apply_rest_put(self, updates: dict[str, Any]) -> dict[str, Any]:
        for key in ("auto_schedule", "firmware_auto_upgrade", "lawn_size", "lawn_perimeter"):
            if key in updates:
                self.item[key] = updates[key]
        if isinstance(updates.get("auto_schedule_settings"), dict):
            target = self.item.setdefault("auto_schedule_settings", {})
            for k, v in updates["auto_schedule_settings"].items():
                if isinstance(v, dict) and isinstance(target.get(k), dict):
                    target[k].update(v)
                else:
                    target[k] = v
        return copy.deepcopy(self.item)

    def reset_blade_counter(self) -> None:
        total = int(self.payload.get("dat", {}).get("st", {}).get("b", 0))
        self.item["blade_work_time_reset"] = total

    def reset_battery_counter(self) -> None:
        total = int(self.payload.get("dat", {}).get("bt", {}).get("nr", 0))
        self.item["battery_charge_cycles_reset"] = total

    def tick(self) -> bool:
        """Advances simulated battery/metrics/rain when mowing or raining. Returns True if changed."""
        if not self.item.get("online", True):
            return False
        dat = self.payload.get("dat", {})
        bt = dat.get("bt", {})
        st = dat.get("st", {})
        rain = dat.get("rain", {})
        changed = False

        if dat.get("ls") in (7, 32):  # MOWING / BORDER_CUT
            pct = int(bt.get("p", 100))
            if pct > 10:
                bt["p"] = pct - 1
                st["b"] = int(st.get("b", 0)) + 1
                st["wt"] = int(st.get("wt", 0)) + 1
                st["d"] = int(st.get("d", 0)) + 15
                changed = True
            else:
                dat["ls"] = 1
                bt["c"] = 1
                changed = True
        elif dat.get("ls") == 1 and int(bt.get("p", 100)) < 100:
            bt["c"] = 1
            bt["p"] = min(100, int(bt.get("p", 100)) + 2)
            if bt["p"] == 100:
                bt["c"] = 0
            changed = True

        if rain.get("s") == 1 and int(rain.get("cnt", 0)) > 0:
            step = 60 if self.cloud == "kress" else 1
            rain["cnt"] = max(0, int(rain["cnt"]) - step)
            if rain["cnt"] == 0:
                rain["s"] = 0
            changed = True

        if changed:
            self.touch_timestamp()
        return changed


def build_default_fleet(mqtt_uri: str, user_id: str = "10001") -> dict[str, VirtualMower]:
    now_str = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%S")
    today_dt = datetime.now(timezone.utc).strftime("%d/%m/%Y")
    now_tm = datetime.now(timezone.utc).strftime("%H:%M:%S")

    # 1. Protocol 0 Worx Landroid (WR147E)
    p0_item = {
        "id": "101",
        "uuid": "11111111-2222-3333-4444-555555555551",
        "product_id": 70,
        "user_id": user_id,
        "serial_number": "2020WORXP00001",
        "mac_address": "AA11BB22CC33",
        "name": "Landroid WR147E (P0)",
        "locked": False,
        "firmware_version": "3.32.0+1",
        "firmware_auto_upgrade": True,
        "online": True,
        "mqtt_endpoint": mqtt_uri,
        "protocol": 0,
        "capabilities": [
            "lock",
            "rain_delay",
            "rain_delay_start",
            "multi_zone",
            "one_time_scheduler",
            "scheduler_two_slots",
        ],
        "mqtt_topics": {
            "command_in": "WX/MW/AA11BB22CC33/v1/commandIn",
            "command_out": "WX/MW/AA11BB22CC33/v1/commandOut",
        },
        "warranty_registered": True,
        "warranty_expires_at": "2028-06-01T00:00:00Z",
        "time_zone": "Europe/Helsinki",
        "lawn_size": 650,
        "lawn_perimeter": 120,
        "auto_schedule": True,
        "auto_schedule_settings": {
            "boost": 1,
            "irrigation": False,
            "exclusion_scheduler": {"exclude_nights": True},
        },
        "blade_work_time": 1200,
        "blade_work_time_reset": 200,
        "battery_charge_cycles": 85,
        "battery_charge_cycles_reset": 15,
        "last_status": {
            "timestamp": now_str,
            "payload": {
                "cfg": {
                    "id": 1024,
                    "lg": "en",
                    "tm": now_tm,
                    "dt": today_dt,
                    "sc": {
                        "m": 1,
                        "distm": 0,
                        "p": 0,
                        "d": [
                            ["09:00", 60, 1],
                            ["09:00", 90, 0],
                            ["00:00", 0, 0],
                            ["09:00", 90, 1],
                            ["00:00", 0, 0],
                            ["09:00", 60, 0],
                            ["00:00", 0, 0],
                        ],
                        "dd": [
                            ["00:00", 0, 0],
                            ["15:00", 45, 0],
                            ["00:00", 0, 0],
                            ["15:00", 45, 0],
                            ["00:00", 0, 0],
                            ["00:00", 0, 0],
                            ["00:00", 0, 0],
                        ],
                        "ots": {"bc": 0, "wtm": 0},
                    },
                    "cmd": 0,
                    "mz": [10, 35, 60, 0],
                    "mzv": [0, 1, 2, 0, 1, 2, 0, 1, 0, 1],
                    "rd": 180,
                    "tq": 0,
                    "modules": {
                        "US": {"enabled": 1},
                        "DF": {"cut": 1, "fh": 0},
                    },
                    "sn": "2020WORXP00001",
                },
                "dat": {
                    "mac": "AA11BB22CC33",
                    "fw": "3.32.0+1",
                    "bt": {"t": 23.4, "v": 19.9, "p": 94, "nr": 85, "c": 0},
                    "dmp": [0.4, -0.8, 145.0],
                    "st": {"b": 1200, "d": 18500, "wt": 1420},
                    "ls": 1,
                    "le": 0,
                    "lz": 1,
                    "rsi": -56,
                    "lk": 0,
                    "rain": {"s": 0, "cnt": 0},
                    "modules": {
                        "4G": {"gps": {"coo": [60.1699, 24.9384]}},
                    },
                },
            },
        },
    }

    # 2. Protocol 1 Worx Vision (WR208E) loaded from test Vision fixture
    if VISION_FIXTURE.exists():
        vision_payload = json.loads(VISION_FIXTURE.read_text(encoding="utf-8"))
    else:
        vision_payload = {"cfg": {"id": 0, "sc": {"enabled": 1, "slots": []}, "rd": 0, "tq": 0}, "dat": {"ls": 1, "le": 0}}
    p1_vision = {
        "id": "102",
        "uuid": "988b3a46-1341-4002-92fa-548102a78918",
        "product_id": 110,
        "user_id": user_id,
        "serial_number": "2024VISION0001",
        "mac_address": "B48C9D4884D1",
        "name": "Landroid Vision WR208E (P1)",
        "locked": False,
        "firmware_version": "3.30.0+2",
        "firmware_auto_upgrade": False,
        "online": True,
        "mqtt_endpoint": mqtt_uri,
        "protocol": 1,
        "capabilities": ["lock", "border_cut", "rain_delay", "rain_delay_start"],
        "mqtt_topics": {
            "command_in": "WX/MW/B48C9D4884D1/v1/commandIn",
            "command_out": "WX/MW/B48C9D4884D1/v1/commandOut",
        },
        "warranty_registered": True,
        "warranty_expires_at": "2029-05-01T00:00:00Z",
        "time_zone": "Europe/Berlin",
        "lawn_size": 800,
        "lawn_perimeter": 150,
        "auto_schedule": False,
        "blade_work_time": 2747,
        "blade_work_time_reset": 0,
        "battery_charge_cycles": 56,
        "battery_charge_cycles_reset": 0,
        "last_status": {"timestamp": now_str, "payload": vision_payload},
    }

    # 3. Protocol 1 Kress RTKn (KR172E)
    p1_kress = {
        "id": "103",
        "uuid": "22222222-3333-4444-5555-666666666663",
        "product_id": 210,
        "user_id": user_id,
        "serial_number": "2025KRESSRTK01",
        "mac_address": "CC44DD55EE66",
        "name": "Kress Mission RTKn (P1)",
        "locked": False,
        "firmware_version": "3.35.0+1",
        "firmware_auto_upgrade": True,
        "online": True,
        "mqtt_endpoint": mqtt_uri,
        "protocol": 1,
        "capabilities": ["lock", "border_cut", "rain_delay", "rain_delay_start"],
        "mqtt_topics": {
            "command_in": "KR/MW/CC44DD55EE66/v1/commandIn",
            "command_out": "KR/MW/CC44DD55EE66/v1/commandOut",
        },
        "warranty_registered": True,
        "warranty_expires_at": "2030-01-01T00:00:00Z",
        "time_zone": "Europe/Helsinki",
        "lawn_size": 2000,
        "lawn_perimeter": 300,
        "auto_schedule": True,
        "auto_schedule_settings": {"boost": 0, "irrigation": True},
        "blade_work_time": 600,
        "blade_work_time_reset": 0,
        "battery_charge_cycles": 20,
        "battery_charge_cycles_reset": 0,
        "last_status": {
            "timestamp": now_str,
            "payload": {
                "cfg": {
                    "id": 1,
                    "lg": "en",
                    "cmd": 0,
                    "rd": 120,
                    "tq": 10,
                    "sc": {
                        "enabled": 1,
                        "paused": 0,
                        "once": {"time": 0, "cfg": {"cut": {"b": 0, "z": []}}},
                        "slots": [
                            {"e": 1, "d": 1, "s": 540, "t": 120, "cfg": {"cut": {"b": 1, "z": [1]}}},
                            {"e": 1, "d": 3, "s": 600, "t": 90, "cfg": {"cut": {"b": 0, "z": [2]}}},
                        ],
                    },
                    "rtk": {
                        "zs": [
                            {"id": 1, "cfg": {"modules": {"EA": {"h": 40}}}},
                            {"id": 2, "cfg": {"modules": {"EA": {"h": 55}}}},
                        ]
                    },
                    "modules": {"EA": {"h": 40}, "PL": {"enabled": 1}},
                },
                "dat": {
                    "uuid": "22222222-3333-4444-5555-666666666663",
                    "mac": "CC44DD55EE66",
                    "tm": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.000Z"),
                    "fw": "3.35.0+1",
                    "ls": 1,
                    "le": 0,
                    "bt": {"t": 21.0, "v": 20.1, "p": 100, "nr": 20, "c": 0},
                    "dmp": [0.1, 0.2, 90.0],
                    "st": {"b": 600, "d": 11000, "wt": 650},
                    "rsi": -62,
                    "lk": 0,
                    "rain": {"s": 0, "cnt": 0},
                    "cut": {"z": 1},
                    "rtk": {"pos": [60.2055, 24.6559]},
                    "modules": {"EA": {"h": 40}},
                },
            },
        },
    }

    mowers = [
        VirtualMower(p0_item, "worx"),
        VirtualMower(p1_vision, "worx"),
        VirtualMower(p1_kress, "kress"),
    ]
    for m in mowers:
        m.touch_timestamp()
    return {m.serial_number: m for m in mowers}
