"""Support for MQTT buttons."""

from __future__ import annotations

import probatio

from homeassistant.components.button import DEVICE_CLASSES_SCHEMA
from homeassistant.const import CONF_DEVICE_CLASS, CONF_NAME
from homeassistant.helpers import config_validation as cv

from .config import DEFAULT_RETAIN, MQTT_BASE_SCHEMA
from .const import (
    CONF_COMMAND_TEMPLATE,
    CONF_COMMAND_TOPIC,
    CONF_PAYLOAD_PRESS,
    CONF_RETAIN,
    DEFAULT_PAYLOAD_PRESS,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import valid_publish_topic

PLATFORM_SCHEMA_MODERN = MQTT_BASE_SCHEMA.extend(
    {
        probatio.Optional(CONF_COMMAND_TEMPLATE): cv.template,
        probatio.Required(CONF_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_DEVICE_CLASS): probatio.Any(DEVICE_CLASSES_SCHEMA, None),
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_PAYLOAD_PRESS, default=DEFAULT_PAYLOAD_PRESS): cv.string,
        probatio.Optional(CONF_RETAIN, default=DEFAULT_RETAIN): cv.boolean,
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

DISCOVERY_SCHEMA = PLATFORM_SCHEMA_MODERN.extend({}, extra=probatio.REMOVE_EXTRA)
