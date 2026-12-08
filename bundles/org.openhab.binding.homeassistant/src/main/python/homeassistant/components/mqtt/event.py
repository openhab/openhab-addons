"""Support for MQTT events."""

from __future__ import annotations

from collections.abc import Callable
import logging
from typing import Any

import probatio

from homeassistant.components.event import EventDeviceClass
from homeassistant.const import CONF_DEVICE_CLASS, CONF_NAME
from homeassistant.helpers import config_validation as cv

from .config import MQTT_RO_SCHEMA
from .schemas import MQTT_ENTITY_COMMON_SCHEMA

CONF_EVENT_TYPES = "event_types"

DEVICE_CLASS_SCHEMA = probatio.All(probatio.Lower, probatio.Coerce(EventDeviceClass))

_PLATFORM_SCHEMA_BASE = MQTT_RO_SCHEMA.extend(
    {
        probatio.Optional(CONF_DEVICE_CLASS): DEVICE_CLASS_SCHEMA,
        probatio.Optional(CONF_NAME): probatio.Any(None, cv.string),
        probatio.Required(CONF_EVENT_TYPES): probatio.All(cv.ensure_list, [cv.string]),
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

DISCOVERY_SCHEMA = probatio.All(
    _PLATFORM_SCHEMA_BASE.extend({}, extra=probatio.REMOVE_EXTRA),
)
