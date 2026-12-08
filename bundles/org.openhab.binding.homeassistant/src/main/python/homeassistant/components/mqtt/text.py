"""Support for MQTT text platform."""

from __future__ import annotations

from typing import Any

import probatio

from homeassistant.components import text
from homeassistant.const import (
    CONF_MODE,
    CONF_NAME,
    CONF_VALUE_TEMPLATE,
    MAX_LENGTH_STATE_STATE,
)
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.typing import ConfigType

from .config import MQTT_RW_SCHEMA
from .const import CONF_COMMAND_TEMPLATE
from .schemas import MQTT_ENTITY_COMMON_SCHEMA

CONF_MAX = "max"
CONF_MIN = "min"
CONF_PATTERN = "pattern"


def valid_text_size_configuration(config: ConfigType) -> ConfigType:
    """Validate that the text length configuration is valid, throws if it isn't."""
    if config[CONF_MIN] > config[CONF_MAX]:
        raise probatio.Invalid("text length min must be <= max")
    if config[CONF_MAX] > MAX_LENGTH_STATE_STATE:
        raise probatio.Invalid(f"max text length must be <= {MAX_LENGTH_STATE_STATE}")

    return config


_PLATFORM_SCHEMA_BASE = MQTT_RW_SCHEMA.extend(
    {
        probatio.Optional(CONF_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_MAX, default=MAX_LENGTH_STATE_STATE): cv.positive_int,
        probatio.Optional(CONF_MIN, default=0): cv.positive_int,
        probatio.Optional(CONF_MODE, default=text.TextMode.TEXT): probatio.In(
            [text.TextMode.TEXT, text.TextMode.PASSWORD]
        ),
        probatio.Optional(CONF_PATTERN): cv.is_regex,
        probatio.Optional(CONF_VALUE_TEMPLATE): cv.template,
    },
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)


DISCOVERY_SCHEMA = probatio.All(
    _PLATFORM_SCHEMA_BASE.extend({}, extra=probatio.REMOVE_EXTRA),
    valid_text_size_configuration,
)
