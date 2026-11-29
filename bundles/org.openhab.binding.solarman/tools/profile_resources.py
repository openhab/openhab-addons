"""Load pinned profiles and independent legacy test snapshots."""

import json


def load_profile(path):
    original = json.loads(path.read_text(encoding="utf-8"))
    supplement = path.parent / "metadata" / path.name
    additions = json.loads(supplement.read_text(encoding="utf-8")) if supplement.exists() else []
    assert all(s["source"] == "binding:deye_hybrid" and not s["writable"] for s in additions)
    combined = original + additions
    assert len({s["id"] for s in combined}) == len(combined), "Duplicate profile channel ID"
    return combined


def reference_unchanged_profiles(profiles, historical):
    assert historical["revision"] == "908b3ddfa388885edb9f72ca37b73802de121aab"
    return {name: {"$ref": "upstream-baseline.json#/profiles/" + name}
            if json.dumps(profile, sort_keys=True) == json.dumps(historical["profiles"].get(name), sort_keys=True) else profile
            for name, profile in profiles.items()}


def load_legacy_baseline(path):
    baseline = json.loads(path.read_text(encoding="utf-8"))
    if any("$ref" in profile for profile in baseline["profiles"].values()):
        historical = json.loads(path.with_name("upstream-baseline.json").read_text(encoding="utf-8"))
        assert historical["revision"] == "908b3ddfa388885edb9f72ca37b73802de121aab"
        for name, profile in baseline["profiles"].items():
            if "$ref" in profile:
                assert profile == {"$ref": "upstream-baseline.json#/profiles/" + name}
                baseline["profiles"][name] = historical["profiles"][name]
    return baseline
