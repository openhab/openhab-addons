"""Generate additive openHAB XML, Java identifiers and a reviewable register catalog."""

import json
import re
from pathlib import Path

from collections import Counter
from xml.sax.saxutils import escape, quoteattr

from profile_resources import item_type, load_profile

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "src/main/java/org/openhab/binding/solarman/internal/SolarmanBindingConstants.java"
PROFILE_ORDER = ("single_phase", "single_phase_16kw", "three_phase_lv", "three_phase_hv", "micro_hybrid_ess")
PROFILES = {name: load_profile(ROOT / "src/main/resources/sunsynk" / (name + ".json")) for name in PROFILE_ORDER}
UNIT_HINTS = {"%": "%", "Ah": "Ah", "°C": "°C", "kWh": "kWh", "kVarh": "kvarh", "h": "h", "Hours": "h", "days": "d", "mΩ": "mΩ"}


def identifier(text):
    return re.sub(r"[^a-z0-9-]", "-", text.lower().replace("_", "-"))


def channel_type(sensor, label):
    hint = ' unitHint=' + quoteattr(UNIT_HINTS[sensor["unit"]]) if item_type(sensor).startswith("Number:") and sensor["unit"] in UNIT_HINTS else ''
    lines = ["<item-type" + hint + ">" + item_type(sensor) + "</item-type>", "<label>" + escape(label) + "</label>"]
    if sensor.get("source"):
        lines.append("<description>Device identification and version text.</description>")
    options = sensor.get("options", {})
    state = '<state readOnly="' + str(not sensor["writable"]).lower() + '"'
    if item_type(sensor).startswith("Number:"):
        state += ' pattern="%.2f %unit%"'
    if options:
        lines += [state + ">", "<options>"] + ["<option value=" + quoteattr(v) + ">" + escape(v) + "</option>" for v in options.values()] + ["</options>", "</state>"]
    else:
        lines.append(state + "/>")
    if sensor["writable"]:
        lines.append("<autoUpdatePolicy>veto</autoUpdatePolicy>")
    return lines


channel_ids = {s["id"]: s["id"].replace("_", "-").replace("&", "-") for items in PROFILES.values() for s in items}
assert len(set(channel_ids.values())) == len(channel_ids), "Channel identifier collision"
# Select stable representatives; channel labels remain specific to each profile.
type_ids, shared_types, type_definitions = {}, {}, {}
for profile in PROFILE_ORDER:
    for sensor in PROFILES[profile]:
        sensor_type = item_type(sensor)
        label = sensor["name"]
        if sensor_type == "String" and not sensor.get("options") and not sensor["writable"]:
            label = "Identification Text" if sensor.get("source") else "Status Text"
        if sensor["kind"] == "TimeRWSensor":
            label = "Program Time"
        if sensor_type == "Switch":
            label = "Switch Control" if sensor["writable"] else "Switch State"
        if sensor_type.startswith("Number"):
            dimension = sensor_type.removeprefix("Number:")
            label = "Numeric Value" if dimension == "Number" else re.sub(r"([a-z])([A-Z])", r"\1 \2", dimension)
            if sensor["unit"] == "%":
                label = "Percentage"
        # Labels remain on each channel; conversions and write bounds stay in the profile.
        definition = channel_type(sensor, label)
        signature = tuple(line for line in definition if not line.startswith("<label>"))
        if signature not in shared_types:
            type_id = "program-time" if sensor["kind"] == "TimeRWSensor" else channel_ids[sensor["id"]]
            if sensor_type.startswith("Number"):
                type_id = ("percentage" if sensor["unit"] == "%" else identifier(dimension))
                type_id += "-setting" if sensor["writable"] else "-reading"
                if type_id in type_definitions:
                    type_id += "-" + channel_ids[sensor["id"]]
            if type_id in type_definitions:
                type_id += "-" + identifier(profile)
            assert type_id not in type_definitions, "Channel type identifier collision"
            shared_types[signature] = type_id
            type_definitions[type_id] = definition
            assert len(label) < 23, (type_id, label)
        type_ids[profile + ":" + sensor["id"]] = shared_types[signature]
# The most common type is the default; ties use lexical order for deterministic output.
counts = {}
for key, type_id in type_ids.items():
    counts.setdefault(key.split(":", 1)[1], Counter()).update([type_id])
defaults = {raw: min(types, key=lambda value: (-types[value], value)) for raw, types in counts.items()}
overrides = {key: value for key, value in type_ids.items() if value != defaults[key.split(":", 1)[1]]}
java = []
for field, values in [("SUNSYNK_CHANNEL_TYPE_DEFAULTS", defaults), ("SUNSYNK_CHANNEL_TYPE_OVERRIDES", overrides)]:
    java.append("    private static final Map<String, String> " + field + " = Map.<String, String>ofEntries(")
    java.append(",\n".join("            Map.entry(" + json.dumps(k) + ", " + json.dumps(v) + ")"
                           for k, v in sorted(values.items())) + ");")
text = JAVA.read_text(encoding="utf-8")
text, replacements = re.subn(r"    private static final Map<String, String> SUNSYNK_CHANNEL_TYPE_DEFAULTS.*?(?=\n})",
                             lambda _: "\n\n".join(java) + "\n", text, flags=re.S)
assert replacements == 1, "Missing compact type map block"
JAVA.write_text(text, encoding="utf-8")
xml_header = ['<?xml version="1.0" encoding="UTF-8"?>', '<thing:thing-descriptions bindingId="solarman" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:thing="https://openhab.org/schemas/thing-description/v1.0.0" xsi:schemaLocation="https://openhab.org/schemas/thing-description/v1.0.0 https://openhab.org/schemas/thing-description-1.0.0.xsd">']
channel_types = list(xml_header)
catalog = ["# Sunsynk register catalog", "", "See the [README](../README.md) for setup. Register addresses are decimal and zero-based. Calculated channels may show input registers or placeholders.", ""]
for profile, sensors in PROFILES.items():
    catalog += ["## " + profile, "", "| Channel | Item type | Registers | Factor | Mask | Access | Bounds | Options |", "| --- | --- | --- | --- | --- | --- | --- | --- |"]
    for s in sensors:
        bounds = str(s.get("min", "")) + " .. " + str(s.get("max", "")) if s["kind"] in ("NumberRWSensor", "TimeRWSensor") else ""
        options = "; ".join(s.get("options", {}).values()).replace("|", r"\|")
        catalog.append(f'| `{channel_ids[s["id"]]}` | {item_type(s)} | {s["registers"]} | {s["factor"]} | {hex(s["mask"])} | {"Read/write" if s["writable"] else "Read"} | {bounds} | {options} |')
    catalog.append("")
for type_id, definition in type_definitions.items():
    channel_types += ['<channel-type id=' + quoteattr(type_id) + '>'] + definition + ["</channel-type>"]
channel_types.append("</thing:thing-descriptions>")
(ROOT / "src/main/resources/OH-INF/thing/sunsynk-channel-types.xml").write_text("\n".join(channel_types) + "\n", encoding="utf-8")
(ROOT / "target").mkdir(exist_ok=True)
(ROOT / "target/sunsynk-channels.md").write_text("\n".join(catalog), encoding="utf-8")
print(f"Generated metadata for {len(PROFILES)} profiles, {len(shared_types)} channel types and {len(channel_ids)} distinct channel IDs.")
