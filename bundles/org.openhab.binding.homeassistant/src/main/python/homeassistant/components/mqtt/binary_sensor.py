"""Support for MQTT binary sensors."""

from __future__ import annotations

import probatio

from homeassistant.components.binary_sensor import (
    DEVICE_CLASSES_SCHEMA,
)
from homeassistant.const import (
    CONF_DEVICE_CLASS,
    CONF_ENTITY_CATEGORY,
    CONF_FORCE_UPDATE,
    CONF_NAME,
    CONF_PAYLOAD_OFF,
    CONF_PAYLOAD_ON,
)
from homeassistant.helpers import config_validation as cv

from .config import MQTT_RO_SCHEMA
from .const import CONF_OFF_DELAY
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import entity_category_without_config

DEFAULT_PAYLOAD_OFF = "OFF"
DEFAULT_PAYLOAD_ON = "ON"
DEFAULT_FORCE_UPDATE = False
CONF_EXPIRE_AFTER = "expire_after"

PLATFORM_SCHEMA_MODERN = MQTT_RO_SCHEMA.extend(MQTT_ENTITY_COMMON_SCHEMA.schema).extend(
    {
        probatio.Optional(CONF_DEVICE_CLASS): probatio.Any(DEVICE_CLASSES_SCHEMA, None),
        probatio.Optional(CONF_EXPIRE_AFTER): cv.positive_int,
        probatio.Optional(CONF_FORCE_UPDATE, default=DEFAULT_FORCE_UPDATE): cv.boolean,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_OFF_DELAY): cv.positive_int,
        probatio.Optional(CONF_PAYLOAD_OFF, default=DEFAULT_PAYLOAD_OFF): cv.string,
        probatio.Optional(CONF_PAYLOAD_ON, default=DEFAULT_PAYLOAD_ON): cv.string,
        # a binary sensor can not be added as a config entity
        probatio.Optional(CONF_ENTITY_CATEGORY): entity_category_without_config,
    }
)

DISCOVERY_SCHEMA = PLATFORM_SCHEMA_MODERN.extend({}, extra=probatio.REMOVE_EXTRA)
