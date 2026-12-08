"""Support for MQTT locks."""

from __future__ import annotations

import probatio

from homeassistant.const import (
    CONF_NAME,
    CONF_VALUE_TEMPLATE,
)
from homeassistant.helpers import config_validation as cv
from .config import MQTT_RW_SCHEMA
from .const import (
    CONF_CODE_FORMAT,
    CONF_COMMAND_TEMPLATE,
    CONF_PAYLOAD_LOCK,
    CONF_PAYLOAD_OPEN,
    CONF_PAYLOAD_RESET,
    CONF_PAYLOAD_UNLOCK,
    CONF_STATE_JAMMED,
    CONF_STATE_LOCKED,
    CONF_STATE_LOCKING,
    CONF_STATE_OPEN,
    CONF_STATE_OPENING,
    CONF_STATE_UNLOCKED,
    CONF_STATE_UNLOCKING,
    DEFAULT_PAYLOAD_LOCK,
    DEFAULT_PAYLOAD_RESET,
    DEFAULT_PAYLOAD_UNLOCK,
    DEFAULT_STATE_JAMMED,
    DEFAULT_STATE_LOCKED,
    DEFAULT_STATE_LOCKING,
    DEFAULT_STATE_OPEN,
    DEFAULT_STATE_OPENING,
    DEFAULT_STATE_UNLOCKED,
    DEFAULT_STATE_UNLOCKING,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA

PLATFORM_SCHEMA_MODERN = MQTT_RW_SCHEMA.extend(
    {
        probatio.Optional(CONF_CODE_FORMAT): cv.is_regex,
        probatio.Optional(CONF_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_PAYLOAD_LOCK, default=DEFAULT_PAYLOAD_LOCK): cv.string,
        probatio.Optional(CONF_PAYLOAD_UNLOCK, default=DEFAULT_PAYLOAD_UNLOCK): cv.string,
        probatio.Optional(CONF_PAYLOAD_OPEN): cv.string,
        probatio.Optional(CONF_PAYLOAD_RESET, default=DEFAULT_PAYLOAD_RESET): cv.string,
        probatio.Optional(CONF_STATE_JAMMED, default=DEFAULT_STATE_JAMMED): cv.string,
        probatio.Optional(CONF_STATE_LOCKED, default=DEFAULT_STATE_LOCKED): cv.string,
        probatio.Optional(CONF_STATE_LOCKING, default=DEFAULT_STATE_LOCKING): cv.string,
        probatio.Optional(CONF_STATE_OPEN, default=DEFAULT_STATE_OPEN): cv.string,
        probatio.Optional(CONF_STATE_OPENING, default=DEFAULT_STATE_OPENING): cv.string,
        probatio.Optional(CONF_STATE_UNLOCKED, default=DEFAULT_STATE_UNLOCKED): cv.string,
        probatio.Optional(CONF_STATE_UNLOCKING, default=DEFAULT_STATE_UNLOCKING): cv.string,
        probatio.Optional(CONF_VALUE_TEMPLATE): cv.template,
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

DISCOVERY_SCHEMA = PLATFORM_SCHEMA_MODERN.extend({}, extra=probatio.REMOVE_EXTRA)
