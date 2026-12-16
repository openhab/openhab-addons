"""Support for MQTT lights."""

from __future__ import annotations

from typing import Any

import probatio

from homeassistant.helpers.typing import ConfigType

from .schema import CONF_SCHEMA, MQTT_LIGHT_SCHEMA_SCHEMA
from .schema_basic import (
    DISCOVERY_SCHEMA_BASIC,
)
from .schema_json import (
    DISCOVERY_SCHEMA_JSON,
)
from .schema_template import (
    DISCOVERY_SCHEMA_TEMPLATE,
)


def validate_mqtt_light_discovery(config_value: ConfigType) -> ConfigType:
    """Validate MQTT light schema for discovery."""
    schemas: dict[str, probatio.Schema | probatio.All | probatio.Any] = {
        "basic": DISCOVERY_SCHEMA_BASIC,
        "json": DISCOVERY_SCHEMA_JSON,
        "template": DISCOVERY_SCHEMA_TEMPLATE,
    }
    config: ConfigType = schemas[config_value[CONF_SCHEMA]](config_value)
    return config


DISCOVERY_SCHEMA = probatio.All(
    MQTT_LIGHT_SCHEMA_SCHEMA.extend({}, extra=probatio.ALLOW_EXTRA),
    validate_mqtt_light_discovery,
)
