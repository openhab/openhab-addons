"""Load pinned profiles and independent legacy test snapshots."""

from copy import deepcopy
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


def reference_unchanged_profiles(profiles, historical):
    assert historical["revision"] == "908b3ddfa388885edb9f72ca37b73802de121aab"
    result = {}
    for name, profile in profiles.items():
        previous = historical["profiles"].get(name)
        if previous is not None:
            retained = {channel["id"] for channel in profile["channels"]}
            excluded = [channel["id"] for channel in previous["channels"] if channel["id"] not in retained]
            comparison = dict(previous, channels=[channel for channel in previous["channels"]
                                                 if channel["id"] in retained])
            if json.dumps(profile, sort_keys=True) == json.dumps(comparison, sort_keys=True):
                result[name] = {"$ref": "upstream-baseline.json#/profiles/" + name}
                if excluded:
                    result[name]["exclude_channels"] = excluded
                continue
        result[name] = profile
    return result


def compact_legacy_baseline(baseline):
    defaults = {"kind": "STATE", "configuration": {"offset": 0, "readOnly": True, "rule": 1, "scale": 1}}
    result = deepcopy({key: value for key, value in baseline.items() if key != "profiles"})
    result["channel_defaults"] = defaults
    result["profiles"] = deepcopy(baseline["profiles"])
    for name, profile in result["profiles"].items():
        if "$ref" in profile:
            continue
        prefix = "solarman:" + name.replace("_", "-") + "-"
        profile = dict(channel_type_prefix=prefix, **profile)
        result["profiles"][name] = profile
        for channel in profile["channels"]:
            if channel.get("type") == prefix + channel["id"]:
                del channel["type"]
            if channel.get("kind") == defaults["kind"]:
                del channel["kind"]
            for key, value in defaults["configuration"].items():
                actual = channel["configuration"].get(key)
                if type(actual) is type(value) and actual == value:
                    del channel["configuration"][key]
    return result


def write_json(path, value):
    def render(node, depth):
        indent = "  " * depth
        if isinstance(node, dict):
            if not node:
                return "{}"
            return "{\n" + ",\n".join(indent + "  " + json.dumps(key) + ": " + render(item, depth + 1)
                                       for key, item in node.items()) + "\n" + indent + "}"
        if isinstance(node, list):
            short = json.dumps(node, ensure_ascii=False)
            if not any(isinstance(item, (dict, list)) for item in node) and len(indent) + len(short) <= 100:
                return short
            return "[\n" + ",\n".join(indent + "  " + render(item, depth + 1)
                                       for item in node) + "\n" + indent + "]"
        return json.dumps(node, ensure_ascii=False)

    path.write_text(render(value, 0) + "\n", encoding="utf-8")


def load_legacy_baseline(path):
    baseline = json.loads(path.read_text(encoding="utf-8"))
    defaults = baseline.get("channel_defaults", {})
    for profile in baseline["profiles"].values():
        if "$ref" in profile:
            continue
        for channel in profile["channels"]:
            channel.setdefault("type", profile["channel_type_prefix"] + channel["id"])
            channel.setdefault("kind", defaults["kind"])
            channel["configuration"] = dict(defaults["configuration"], **channel["configuration"])
        profile.pop("channel_type_prefix")
    baseline.pop("channel_defaults")
    if any("$ref" in profile for profile in baseline["profiles"].values()):
        historical = load_legacy_baseline(path.with_name("upstream-baseline.json"))
        assert historical["revision"] == "908b3ddfa388885edb9f72ca37b73802de121aab"
        for name, profile in baseline["profiles"].items():
            if "$ref" in profile:
                assert profile["$ref"] == "upstream-baseline.json#/profiles/" + name
                assert set(profile) <= {"$ref", "exclude_channels"}
                previous = deepcopy(historical["profiles"][name])
                excluded = profile.get("exclude_channels", [])
                assert set(excluded) <= {channel["id"] for channel in previous["channels"]}
                previous["channels"] = [channel for channel in previous["channels"] if channel["id"] not in excluded]
                baseline["profiles"][name] = previous
    return baseline
