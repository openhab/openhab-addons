"""Read the pinned Sunsynk profiles for metadata generation."""

import json

UNITS = {"%": "Dimensionless", "A": "ElectricCurrent", "Ah": "ElectricCharge", "Hz": "Frequency", "V": "ElectricPotential", "W": "Power", "kWh": "Energy", "kVarh": "Energy", "°C": "Temperature", "s": "Time", "h": "Time", "Hours": "Time", "days": "Time", "mΩ": "ElectricResistance"}


def item_type(sensor):
    kind = sensor["kind"]
    if kind in ("BinarySensor", "SwitchRWSensor"):
        return "Switch"
    if kind == "SystemTimeRWSensor":
        return "DateTime"
    if kind in ("SelectRWSensor", "TimeRWSensor", "EnumSensor", "FaultSensor", "HVFaultSensor", "InverterStateSensor", "SDStatusSensor", "RegisterStringSensor", "RegisterTextSensor"):
        return "String"
    return "Number" + ((":" + UNITS[sensor["unit"]]) if sensor["unit"] else "")



def load_profile(path):
    original = json.loads(path.read_text(encoding="utf-8"))
    if path.stem in ("three_phase_lv", "three_phase_hv"):
        definitions = json.loads(path.with_name("three_phase_common.json").read_text(encoding="utf-8"))
        shared = {sensor["id"]: sensor for sensor in definitions}
        if len(shared) != len(definitions):
            raise ValueError("Duplicate shared profile sensor ID")
        if any(isinstance(sensor, str) and sensor not in shared for sensor in original):
            raise ValueError("Unknown shared profile sensor ID")
        original = [shared[sensor] if isinstance(sensor, str) else sensor for sensor in original]
    if path.stem == "single_phase_16kw":
        overrides = {sensor["id"]: sensor for sensor in original}
        base = json.loads(path.with_name("single_phase.json").read_text(encoding="utf-8"))
        assert len(overrides) == len(original), "Duplicate profile override ID"
        assert overrides.keys() <= {sensor["id"] for sensor in base}, "Unknown profile override ID"
        original = [overrides.get(sensor["id"], sensor) for sensor in base]
    supplement = path.parent / "metadata" / path.name
    additions = json.loads(supplement.read_text(encoding="utf-8")) if supplement.exists() else []
    assert all(s["source"] == "binding:deye_hybrid" and not s["writable"] for s in additions)
    combined = original + additions
    assert len({s["id"] for s in combined}) == len(combined), "Duplicate profile channel ID"
    for sensor in combined:
        sensor.setdefault("mask", 0)
        sensor.setdefault("writable", False)
    return combined
