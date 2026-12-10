"""Provides device automations for MQTT."""

from __future__ import annotations

import probatio

from homeassistant.const import (
    CONF_DEVICE,
    CONF_TYPE,
    CONF_VALUE_TEMPLATE,
)
from homeassistant.helpers import config_validation as cv

from .config import MQTT_BASE_SCHEMA
from .const import (
    CONF_PAYLOAD,
    CONF_TOPIC,
)
from .schemas import MQTT_ENTITY_DEVICE_INFO_SCHEMA

CONF_AUTOMATION_TYPE = "automation_type"
CONF_SUBTYPE = "subtype"

TRIGGER_DISCOVERY_SCHEMA = MQTT_BASE_SCHEMA.extend(
    {
        probatio.Required(CONF_AUTOMATION_TYPE): str,
        probatio.Required(CONF_DEVICE): MQTT_ENTITY_DEVICE_INFO_SCHEMA,
        probatio.Optional(CONF_PAYLOAD, default=None): probatio.Any(None, cv.string),
        probatio.Required(CONF_SUBTYPE): cv.string,
        probatio.Required(CONF_TOPIC): cv.string,
        probatio.Required(CONF_TYPE): cv.string,
        probatio.Optional(CONF_VALUE_TEMPLATE, default=None): probatio.Any(None, cv.string),
    },
    extra=probatio.REMOVE_EXTRA,
)
