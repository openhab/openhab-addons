"""Generate additive openHAB XML, Java identifiers and a reviewable register catalog."""

import json
import re
from pathlib import Path

from markdown_format import format_markdown
from xml.sax.saxutils import escape, quoteattr

from profile_resources import load_profile

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "src/main/java/org/openhab/binding/solarman/internal/SolarmanBindingConstants.java"
PROFILES = {name: load_profile(path) for path in sorted((ROOT / "src/main/resources/sunsynk").glob("*.json")) if (name := path.stem)}
UNITS = {"%": "Dimensionless", "A": "ElectricCurrent", "Ah": "ElectricCharge", "Hz": "Frequency", "V": "ElectricPotential", "W": "Power", "kWh": "Energy", "kVarh": "Energy", "°C": "Temperature", "s": "Time", "h": "Time", "Hours": "Time", "days": "Time", "mΩ": "ElectricResistance"}
UNIT_HINTS = {"%": "%", "Ah": "Ah", "°C": "°C", "kWh": "kWh", "kVarh": "kvarh", "h": "h", "Hours": "h", "days": "d", "mΩ": "mΩ"}


def identifier(text):
    return re.sub(r"[^a-z0-9-]", "-", text.lower().replace("_", "-"))


def item_type(sensor):
    kind = sensor["kind"]
    if kind in ("BinarySensor", "SwitchRWSensor"):
        return "Switch"
    if kind == "SystemTimeRWSensor":
        return "DateTime"
    if kind in ("SelectRWSensor", "TimeRWSensor", "EnumSensor", "FaultSensor", "HVFaultSensor", "InverterStateSensor", "SDStatusSensor", "RegisterStringSensor", "RegisterTextSensor"):
        return "String"
    return "Number" + ((":" + UNITS[sensor["unit"]]) if sensor["unit"] else "")


channel_ids = {s["id"]: identifier(s["id"]) for items in PROFILES.values() for s in items}
assert len(set(channel_ids.values())) == len(channel_ids), "Channel identifier collision"
# Select stable representatives; channel labels remain specific to each profile.
PROFILE_ORDER = ("single_phase", "single_phase_16kw", "three_phase_lv", "three_phase_hv", "micro_hybrid_ess")
assert set(PROFILE_ORDER) == PROFILES.keys()
THING_TYPE_VERSIONS = {profile: 2 for profile in PROFILES}
TYPE_FIELDS = ("unit", "writable", "options", "min", "max", "source")
type_ids, shared_types, type_sensors, type_labels = {}, {}, {}, {}
for profile in PROFILE_ORDER:
    for sensor in PROFILES[profile]:
        # Conversion kinds and register masks belong to the profile, not to the channel type.
        signature = json.dumps([item_type(sensor)] + [sensor.get(field) for field in TYPE_FIELDS], ensure_ascii=False)
        if signature not in shared_types:
            type_id = channel_ids[sensor["id"]]
            label = sensor["name"]
            if item_type(sensor) == "String" and not sensor.get("options") and not sensor["writable"]:
                label = "Identification Text" if sensor.get("source") else "Status Text"
            if item_type(sensor) == "Switch":
                label = "Switch Control" if sensor["writable"] else "Switch State"
            if item_type(sensor).startswith("Number"):
                dimension = item_type(sensor).removeprefix("Number:")
                label = "Numeric Value" if dimension == "Number" else re.sub(r"([a-z])([A-Z])", r"\1 \2", dimension)
                if sensor["unit"] == "%":
                    label = "Percentage"
                type_id = ("percentage" if sensor["unit"] == "%" else identifier(dimension))
                type_id += "-setting" if sensor["writable"] else "-reading"
                if type_id in type_sensors:
                    type_id += "-" + channel_ids[sensor["id"]]
            if type_id in type_sensors:
                type_id += "-" + identifier(profile)
            assert type_id not in type_sensors, "Channel type identifier collision"
            shared_types[signature] = type_id
            type_sensors[type_id] = sensor
            type_labels[type_id] = label
            assert len(label) < 23, (type_id, label)
        type_ids[profile + ":" + sensor["id"]] = shared_types[signature]
java = ["    // BEGIN GENERATED SUNSYNK IDENTIFIERS", "    public static final Map<ThingTypeUID, String> SUNSYNK_PROFILES = Map.ofEntries("]
java.append(",\n".join('            Map.entry(new ThingTypeUID(SOLARMAN_BINDING_ID, "sunsynk-' + identifier(p) + '"), "' + p + '")' for p in PROFILES) + ");")
for field, values in [("SUNSYNK_CHANNEL_IDS", channel_ids), ("SUNSYNK_CHANNEL_TYPE_IDS", type_ids)]:
    java.append("    public static final Map<String, String> " + field + " = Map.ofEntries(")
    java.append(",\n".join("            Map.entry(" + json.dumps(k) + ", " + json.dumps(v) + ")" for k, v in sorted(values.items())) + ");")
java.append("    // END GENERATED SUNSYNK IDENTIFIERS")
text = JAVA.read_text(encoding="utf-8")
if "import java.util.Map;" not in text:
    text = text.replace("import org.eclipse", "import java.util.Map;\n\nimport org.eclipse", 1)
text = re.sub(r"    // BEGIN GENERATED SUNSYNK IDENTIFIERS.*?    // END GENERATED SUNSYNK IDENTIFIERS\n?", "", text, flags=re.S)
text = text.rstrip().removesuffix("}").rstrip() + "\n\n" + "\n".join(java) + "\n}\n"
JAVA.write_text(text, encoding="utf-8")
xml_header = ['<?xml version="1.0" encoding="UTF-8"?>', '<thing:thing-descriptions bindingId="solarman" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xmlns:thing="https://openhab.org/schemas/thing-description/v1.0.0" xsi:schemaLocation="https://openhab.org/schemas/thing-description/v1.0.0 https://openhab.org/schemas/thing-description-1.0.0.xsd">']
xml = list(xml_header)
channel_types = list(xml_header)
catalog = ["# Sunsynk register catalog", "", "See the [README](../README.md) for setup. Register addresses are decimal and zero-based. Calculated channels may show input registers or placeholders.", ""]
for profile, sensors in PROFILES.items():
    label = "Deye/Sunsynk " + profile.replace("_", " ").title().replace("Lv", "LV").replace("Hv", "HV").replace("Ess", "ESS")
    xml += ['<thing-type id="sunsynk-' + identifier(profile) + '" listed="false">', "<label>" + escape(label) + "</label>", "<description>Profile-specific monitoring and asynchronous controls over a Solarman logger.</description>", "<semantic-equipment-tag>Inverter</semantic-equipment-tag>", "<channels>"]
    for s in sensors:
        type_id = type_ids[profile + ":" + s["id"]]
        declaration = '<channel id=' + quoteattr(channel_ids[s["id"]]) + ' typeId=' + quoteattr(type_id)
        if s["name"] == type_labels[type_id] and not s.get("description"):
            xml.append(declaration + '/>')
        else:
            xml.append(declaration + '>')
            if s["name"] != type_labels[type_id]:
                xml.append('<label>' + escape(s["name"]) + '</label>')
            if s.get("description"):
                xml.append('<description>' + escape(s["description"]) + '</description>')
            xml.append('</channel>')
    xml.append("</channels>")
    if profile in THING_TYPE_VERSIONS:
        xml += ['<properties><property name="thingTypeVersion">' + str(THING_TYPE_VERSIONS[profile]) + '</property></properties>']
    xml += ['<config-description-ref uri="thing-type:solarman:sunsynk"/>', "</thing-type>"]
    catalog += ["## " + profile, "", "| Channel | Item type | Registers | Factor | Mask | Access | Bounds |", "| --- | --- | --- | --- | --- | --- | --- |"]
    for s in sensors:
        bounds = str(s.get("min", "")) + " .. " + str(s.get("max", "")) if s["kind"] in ("NumberRWSensor", "TimeRWSensor") else ""
        catalog.append(f'| `{channel_ids[s["id"]]}` | {item_type(s)} | {s["registers"]} | {s["factor"]} | {hex(s["mask"])} | {"Read/write" if s["writable"] else "Read"} | {bounds} |')
    catalog.append("")
for type_id, s in type_sensors.items():
    hint = ' unitHint=' + quoteattr(UNIT_HINTS[s["unit"]]) if item_type(s).startswith("Number:") and s["unit"] in UNIT_HINTS else ''
    channel_types += ['<channel-type id=' + quoteattr(type_id) + '>', "<item-type" + hint + ">" + item_type(s) + "</item-type>", "<label>" + escape(type_labels[type_id]) + "</label>"]
    if s.get("source"):
        channel_types.append("<description>Device identification and version text.</description>")
    options = s.get("options", {})
    state = '<state readOnly="' + str(not s["writable"]).lower() + '"'
    if item_type(s).startswith("Number:"):
        state += ' pattern="%.2f %unit%"'
    if options:
        channel_types += [state + ">", "<options>"] + ["<option value=" + quoteattr(v) + ">" + escape(v) + "</option>" for v in options.values()] + ["</options>", "</state>"]
    else:
        channel_types.append(state + "/>")
    if s["writable"]:
        channel_types.append("<autoUpdatePolicy>veto</autoUpdatePolicy>")
    channel_types.append("</channel-type>")
channel_types.append("</thing:thing-descriptions>")
(ROOT / "src/main/resources/OH-INF/thing/sunsynk-channel-types.xml").write_text("\n".join(channel_types) + "\n", encoding="utf-8")
xml.append("</thing:thing-descriptions>")
(ROOT / "src/main/resources/OH-INF/thing/sunsynk.xml").write_text("\n".join(xml) + "\n", encoding="utf-8")
(ROOT / "docs").mkdir(exist_ok=True)
(ROOT / "docs/sunsynk-channels.md").write_text(format_markdown("\n".join(catalog)), encoding="utf-8")
print(f"Generated {len(PROFILES)} Things, {len(shared_types)} channel types and {len(channel_ids)} distinct channel IDs.")
