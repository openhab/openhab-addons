"""Export pinned Sunsynk definitions without installing Home Assistant dependencies.

Only definition modules and their dataclasses are loaded. Network clients are not
imported. The small adapters below replace table rendering and MQTT constants,
not register conversion or profile logic. No Python is required by the binding.
Zero masks and false writable flags use the existing Java defaults.
"""

import argparse
import ast
import copy
import importlib
import json
import re
import sys
import subprocess
import types
from collections import Counter
from pathlib import Path

from profile_resources import write_json


def presentation(sensor_id, name):
    short = {
        "battery_absorption_voltage": "Absorption Voltage",
        "battery_capacity_current": "Capacity Current",
        "battery_cell_temperature_max": "Cell Temp. Max.",
        "battery_cell_temperature_min": "Cell Temp. Min.",
        "battery_cell_voltage_max": "Cell Voltage Max.",
        "battery_cell_voltage_min": "Cell Voltage Min.",
        "battery_charge_efficiency": "Charge Efficiency",
        "battery_charge_limit_current": "Charge Current Limit",
        "battery_charging_voltage": "Charge Voltage",
        "battery_discharge_limit_current": "Discharge Limit",
        "battery_equalization_days": "Equalization Days",
        "battery_equalization_hours": "Equalization Hours",
        "battery_equalization_voltage": "Equalization Voltage",
        "battery_max_charge_current": "Max. Charge Current",
        "battery_max_discharge_current": "Max. Discharge Current",
        "battery_restart_capacity": "Restart Capacity",
        "battery_restart_voltage": "Restart Voltage",
        "battery_shutdown_capacity": "Shutdown Capacity",
        "battery_shutdown_voltage": "Shutdown Voltage",
        "communication_board_version": "Comm. Board Version",
        "configured_grid_frequency": "Configured Frequency",
        "dc_transformer_temperature": "DC Transformer Temp.",
        "date_time": "Device Clock",
        "environment_temperature": "Environment Temp.",
        "force_on_generator_as_load_function": "Force Gen. Load",
        "gen_peak_shaving_power": "Gen. Shaving Power",
        "generator_ac_couple_frz_high": "Gen. High Frequency",
        "generator_charge_battery_current": "Gen. Charge Current",
        "generator_charge_enabled": "Gen. Charge Enable",
        "generator_charge_start_battery_soc": "Gen. Start SoC",
        "generator_charge_start_battery_voltage": "Gen. Start Voltage",
        "generator_connected_to_grid_input": "Gen. Grid Input",
        "generator_max_operating_time": "Gen. Max. Runtime",
        "grid_charge_battery_current": "Grid Charge Current",
        "grid_charge_start_battery_soc": "Grid Start SoC",
        "grid_charge_start_battery_voltage": "Grid Start Voltage",
        "grid_give_power_to_relay_status": "Grid Power Relay",
        "grid_peak_shaving_power": "Grid Shaving Power",
        "grid_side___inside_total_apparent_power": "Inside Apparent Power",
        "grid_trickle_feed_power": "Grid Trickle Power",
        "lithium_battery_loss_warning": "Lithium Loss Warning",
        "lithium_hv_bms_protocol": "HV BMS Protocol",
        "loss_of_lithium_battery_report_fault": "Lithium Loss Fault",
        "microinverter_export_to_grid_cutoff": "Micro Export Cutoff",
        "min_pv_power_for_gen_start": "Gen. Min. PV",
        "on_grid_always_on": "Grid Always On",
        "parallel_battery_1_and_2": "Parallel Batteries",
        "parallel_bat1&bat2": "Parallel B1/B2",
        "parallel_communication_quality_warning": "Parallel Comm. Warning",
        "prog_time_of_use_enabled": "Time-of-Use Enable",
        "system_zero_export_power": "Zero Export Power",
        "total_active_power_from_side_to_side_of_the_grid": "Grid Total Active",
        "total_battery_discharge": "Total Bat. Discharge",
        "undefined_load_relay_status": "Undefined Load Relay",
        "ups_load_total_power": "UPS Total Power",
        "us_version_grounding_fault": "US Grounding Fault",
    }
    label = short.get(sensor_id, name.title())
    label = re.sub(r"\b(Soc|Soh|Ah|Id|Pv\d*|Bms|Ct|Ac|Dc|Aux|Ups|Hv|Lv|Us|Mppt|Gfdi|Rsd|Am|Pm)\b",
                   lambda m: {"Soc": "SoC", "Soh": "SoH", "Ah": "Ah"}.get(m[0], m[0].upper()), label)
    bms = re.fullmatch(r"battery_([12])_bms_(.+)", sensor_id)
    if bms:
        suffix = {
            "charging_current_limit": "Charge Limit", "discharging_current_limit": "Discharge Limit",
            "charging_voltage": "Charge Voltage", "discharging_voltage": "Discharge Voltage",
            "max_charge_current_limit": "Max. Charge", "max_discharge_current_limit": "Max. Discharge",
            "hardware_version": "HW Version", "software_version": "SW Version", "rated_ah": "Rated Ah",
            "alarm_flag": "Alarm", "fault_flag": "Fault", "temperature": "Temperature",
            "other_flag___battery_1_force_charge": "B1 Charge",
            "other_flag___battery_2_force_charge": "B2 Charge", "other_flag___battery_1_sleep": "B1 Sleep",
            "soc": "SoC", "soh": "SoH",
        }.get(bms[2], bms[2].replace('_', ' ').title())
        label = "BMS" + bms[1] + " " + suffix
    label = re.sub(r"\bWake Up\b", "Wake-Up", label)
    label = re.sub(r"\bProg(\d+)\b", r"Program \1", label)
    label = re.sub(r"\bBat(\d+)\b", r"Battery \1", label)
    if re.fullmatch(r"grid_ct_l[123]_power", sensor_id):
        label = "CT " + sensor_id.split('_')[2].upper() + " Power"
    if re.fullmatch(r"grid_l[123]_inner_side_power", sensor_id):
        label = "Inner " + sensor_id.split('_')[1].upper() + " Power"
    if re.fullmatch(r"ups_load_l[123]_power", sensor_id):
        label = "UPS " + sensor_id.split('_')[2].upper() + " Power"
    assert len(label) < 23, (sensor_id, label)
    result = {"name": label}
    if (sensor_id in short or bms or re.fullmatch(r"(?:grid_ct_l[123]_power|grid_l[123]_inner_side_power|ups_load_l[123]_power)", sensor_id)
            or label != name.title() and re.search(r"\b(SOC|SOH)\b", name, re.I)):
        description = re.sub(r"\bSOC\b", "state of charge", name, flags=re.I)
        description = re.sub(r"\bSOH\b", "state of health", description, flags=re.I)
        description = re.sub(r"\bBMS\b", "battery management system", description)
        description = re.sub(r"Battery ([12]) battery management system", r"Battery \1 management system", description)
        description = re.sub(r"\bAH\b", "ampere-hours", description, flags=re.I)
        description = re.sub(r"\bProg(\d+)\b", r"Program \1", description, flags=re.I)
        description = re.sub(r"\bProg\b", "Program", description, flags=re.I)
        description = re.sub(r"\bBat(\d+)\b", r"Battery \1", description, flags=re.I)
        description = re.sub(r"\bGen\b", "Generator", description, flags=re.I)
        description = re.sub(r"\bMin\b", "Minimum", description, flags=re.I)
        description = re.sub(r"\bMax\b", "Maximum", description, flags=re.I)
        description = description.lower()
        description = re.sub(r"\b(ac|dc|ups|hv|lv|us|pv\d*|l[123])\b", lambda m: m[0].upper(), description)
        result["description"] = description[0].upper() + description[1:] + "."
    descriptions = {
        "battery_cell_voltage_max": "Battery cell maximum voltage.",
        "battery_cell_voltage_min": "Battery cell minimum voltage.",
        "battery_cell_temperature_max": "Battery cell maximum temperature.",
        "battery_cell_temperature_min": "Battery cell minimum temperature.",
        "generator_ac_couple_frz_high": "High frequency for generator AC coupling.",
        "date_time": "Date and time of the inverter clock.",
        "parallel_bat1&bat2": "Parallel battery 1 and battery 2.",
        "force_on_generator_as_load_function": "Force-on flag for the generator-as-load function.",
        "grid_give_power_to_relay_status": "Power-supply status of the grid relay.",
        "total_active_power_from_side_to_side_of_the_grid": "Total active power between the grid sides.",
        "grid_side___inside_total_apparent_power": "Total apparent power on the inner grid side.",
    }
    if sensor_id in descriptions:
        result["description"] = descriptions[sensor_id]
    if bms:
        forced = re.fullmatch(r"other_flag___battery_([12])_force_charge", bms[2])
        if forced:
            result["description"] = f"Battery {bms[1]} management system flag for forced charging of battery {forced[1]}."
        if bms[2] == "other_flag___battery_1_sleep":
            result["description"] = f"Battery {bms[1]} management system sleep flag for battery 1."
    if sensor_id == "undefined_load_relay_status":
        result.pop("description", None)
    return result



def package(name, path=None):
    module = types.ModuleType(name)
    if path is not None:
        module.__path__ = [str(path)]
    sys.modules[name] = module
    return module


def group_fixtures(fixtures):
    grouped = {}
    for fixture in fixtures:
        vector = {key: value for key, value in fixture.items() if key not in ("profile", "sensor")}
        key = json.dumps(vector, sort_keys=True, ensure_ascii=True)
        if key not in grouped:
            grouped[key] = dict(vector, profiles={})
        grouped[key]["profiles"].setdefault(fixture["profile"], []).append(fixture["sensor"])
    return list(grouped.values())


def export(source, destination):
    git = ["git", "--no-optional-locks", "-c", "safe.directory=" + source.as_posix(), "-C", str(source)]
    revision = subprocess.check_output(git + ["rev-parse", "HEAD"], text=True).strip()
    if revision != "f1ecbc28e3ccf2b9f87b1ccee85a41628567da43":
        raise ValueError("The source checkout does not match the pinned Sunsynk revision")
    subprocess.run(git + ["diff", "--quiet", "HEAD", "--", "src/sunsynk"], check=True)
    lib = source / "src/sunsynk"
    root = package("sunsynk", lib)
    for name, value in {"AMPS": "A", "CELSIUS": "°C", "HZ": "Hz", "KWH": "kWh", "VOLT": "V", "WATT": "W"}.items():
        setattr(root, name, value)
    utilities = package("sunsynk.utils")
    utilities.import_module = importlib.import_module
    utilities.table_data = lambda data: ([], [])
    utilities.pretty_table = lambda *args: types.SimpleNamespace(get_string=lambda: "")
    package("mqtt_entity", source)
    mqtt = package("mqtt_entity.utils")
    mqtt.BOOL_ON, mqtt.BOOL_OFF = "ON", "OFF"
    sensors = importlib.import_module("sunsynk.sensors")
    root.SensorDefinitions = sensors.SensorDefinitions
    rw = importlib.import_module("sunsynk.rwsensors")
    faults = {}
    tree = ast.parse((lib / "sensors.py").read_text(encoding="utf-8"))
    for node in tree.body:
        if isinstance(node, ast.ClassDef) and node.name in ("FaultSensor", "HVFaultSensor"):
            for item in ast.walk(node):
                if isinstance(item, ast.Assign) and any(isinstance(t, ast.Name) and t.id == "faults" for t in item.targets):
                    faults[node.name] = ast.literal_eval(item.value)
    profiles = {}
    oracle = []
    write_oracle = []
    for name in ["single_phase", "single_phase_16kw", "three_phase_lv", "three_phase_hv", "micro_hybrid_ess"]:
        definitions = importlib.import_module("sunsynk.definitions." + name).SENSORS
        result = []
        for sensor in definitions.all.values():
            item = {"id": sensor.id, "name": sensor.name, "kind": type(sensor).__name__, "registers": sensor.address,
                    "unit": sensor.unit, "factor": sensor.factor, "mask": sensor.bitmask,
                    "writable": isinstance(sensor, rw.RWSensor)}
            item.update(presentation(sensor.id, sensor.name))
            for attribute in ["min", "max", "on", "off", "offset", "value", "options", "unknown", "factors", "absolute", "no_negative", "year_offset", "source_ids"]:
                if hasattr(sensor, attribute):
                    value = getattr(sensor, attribute)
                    item[attribute] = {"sensor": value.id} if isinstance(value, sensors.Sensor) else value
            if item["kind"] in faults:
                item["faults"] = faults[item["kind"]]
            result.append(item)
            kind = item["kind"]
            commands = list(sensor.options.values()) if kind == "SelectRWSensor" else ["ON", "OFF"] if kind == "SwitchRWSensor" else ["23:59"] if kind == "TimeRWSensor" else ["2026-10-30 12:34:56"] if kind == "SystemTimeRWSensor" else []
            for command in commands:
                expected_words = list(sensor.value_to_reg(command, None))
                if sensor.bitmask:
                    patch = importlib.import_module("sunsynk.helpers").patch_bitmask
                    expected_words[0] = patch(0xA5A5, expected_words[0], sensor.bitmask)
                write_oracle.append({"profile": name, "sensor": sensor.id, "kind": kind,
                                     "command": command.replace(" ", "T") + "Z" if kind == "SystemTimeRWSensor" else command,
                                     "expected": expected_words})
            if item["kind"] != "PVDynamicTotalSensor":
                instance = copy.copy(sensor)
                if item["kind"] == "Sensor16":
                    instance.history0, instance.history1 = [], []
                count = len(sensor.address)
                sequences = [[0] * count, [32767] * count, [32768] * count, [65535] * count]
                if item["kind"] == "Sensor16":
                    sequences += [[65535, 65535]] * 11 + [[0, 32768], [0, 65535]]
                if item["kind"] == "TempSensor" or abs(sensor.factor) == 0.001:
                    sequences += [[2675] * count, [2685] * count]
                if item["kind"] == "SystemTimeRWSensor":
                    sequences = [[(26 << 8) | 10, (30 << 8) | 12, (34 << 8) | 56]]
                if item["kind"] == "TimeRWSensor":
                    sequences = [[0], [1], [2359]]
                cases = []
                for words in sequences:
                    expected = instance.reg_to_value(tuple(words))
                    if item["kind"] == "TimeRWSensor":
                        expected = expected.zfill(5)
                    cases.append({"words": words, "expected": expected})
                oracle.append({"profile": name, "sensor": sensor.id, "kind": item["kind"], "cases": cases})
        profiles[name] = result
    destination.mkdir(parents=True, exist_ok=True)
    for items in profiles.values():
        for item in items:
            if item["mask"] == 0:
                del item["mask"]
            if item["writable"] is False:
                del item["writable"]
    for name, items in profiles.items():
        if name == "single_phase_16kw":
            base = {item["id"]: item for item in profiles["single_phase"]}
            items = [item for item in items if item != base[item["id"]]]
        write_json(destination / (name + ".json"), items)
        print(name, len(items), dict(Counter(i["kind"] for i in items)))
    test_resource = Path(__file__).resolve().parent.parent / "src/test/resources/sunsynk/oracle.json"
    test_resource.parent.mkdir(parents=True, exist_ok=True)
    write_json(test_resource, group_fixtures(oracle))
    write_json(test_resource.with_name("write-oracle.json"), group_fixtures(write_oracle))
    print("Python differential fixtures:", len(oracle))
    print("Python write fixtures:", len(write_oracle))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    export(args.source.resolve(), args.destination.resolve())
