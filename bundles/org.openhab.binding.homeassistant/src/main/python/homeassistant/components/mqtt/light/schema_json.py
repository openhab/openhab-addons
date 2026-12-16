"""Support for MQTT JSON lights."""

from __future__ import annotations

import probatio

from homeassistant.components.light import (
    VALID_COLOR_MODES,
    valid_supported_color_modes,
)
from homeassistant.const import (
    CONF_BRIGHTNESS,
    CONF_EFFECT,
    CONF_NAME,
)
from homeassistant.helpers import config_validation as cv

from ..config import DEFAULT_QOS, DEFAULT_RETAIN, MQTT_RW_SCHEMA
from ..const import (
    CONF_COLOR_TEMP_KELVIN,
    CONF_EFFECT_LIST,
    CONF_FLASH,
    CONF_FLASH_TIME_LONG,
    CONF_FLASH_TIME_SHORT,
    CONF_MAX_KELVIN,
    CONF_MAX_MIREDS,
    CONF_MIN_KELVIN,
    CONF_MIN_MIREDS,
    CONF_QOS,
    CONF_RETAIN,
    CONF_STATE_TOPIC,
    CONF_SUPPORTED_COLOR_MODES,
    CONF_TRANSITION,
    DEFAULT_BRIGHTNESS,
    DEFAULT_BRIGHTNESS_SCALE,
    DEFAULT_EFFECT,
    DEFAULT_FLASH_TIME_LONG,
    DEFAULT_FLASH_TIME_SHORT,
    DEFAULT_WHITE_SCALE,
)
from ..schemas import MQTT_ENTITY_COMMON_SCHEMA
from ..util import valid_subscribe_topic
from .schema import MQTT_LIGHT_SCHEMA_SCHEMA
from .schema_basic import (
    CONF_BRIGHTNESS_SCALE,
    CONF_WHITE_SCALE,
)

DEFAULT_FLASH = True
DEFAULT_TRANSITION = True

_PLATFORM_SCHEMA_BASE = (
    MQTT_RW_SCHEMA.extend(
        {
            probatio.Optional(CONF_BRIGHTNESS, default=DEFAULT_BRIGHTNESS): cv.boolean,
            probatio.Optional(
                CONF_BRIGHTNESS_SCALE, default=DEFAULT_BRIGHTNESS_SCALE
            ): probatio.All(probatio.Coerce(int), probatio.Range(min=1)),
            probatio.Optional(CONF_COLOR_TEMP_KELVIN, default=False): cv.boolean,
            probatio.Optional(CONF_EFFECT, default=DEFAULT_EFFECT): cv.boolean,
            probatio.Optional(CONF_EFFECT_LIST): probatio.All(cv.ensure_list, [cv.string]),
            probatio.Optional(CONF_FLASH, default=DEFAULT_FLASH): cv.boolean,
            probatio.Optional(
                CONF_FLASH_TIME_LONG, default=DEFAULT_FLASH_TIME_LONG
            ): cv.positive_int,
            probatio.Optional(
                CONF_FLASH_TIME_SHORT, default=DEFAULT_FLASH_TIME_SHORT
            ): cv.positive_int,
            probatio.Optional(CONF_MAX_MIREDS): cv.positive_int,
            probatio.Optional(CONF_MIN_MIREDS): cv.positive_int,
            probatio.Optional(CONF_MAX_KELVIN): cv.positive_int,
            probatio.Optional(CONF_MIN_KELVIN): cv.positive_int,
            probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
            probatio.Optional(CONF_QOS, default=DEFAULT_QOS): probatio.All(
                probatio.Coerce(int), probatio.In([0, 1, 2])
            ),
            probatio.Optional(CONF_RETAIN, default=DEFAULT_RETAIN): cv.boolean,
            probatio.Optional(CONF_STATE_TOPIC): valid_subscribe_topic,
            probatio.Optional(CONF_SUPPORTED_COLOR_MODES): probatio.All(
                cv.ensure_list,
                [probatio.In(VALID_COLOR_MODES)],
                probatio.Unique(),
                valid_supported_color_modes,
            ),
            probatio.Optional(CONF_TRANSITION, default=DEFAULT_TRANSITION): cv.boolean,
            probatio.Optional(CONF_WHITE_SCALE, default=DEFAULT_WHITE_SCALE): probatio.All(
                probatio.Coerce(int), probatio.Range(min=1)
            ),
        },
    )
    .extend(MQTT_ENTITY_COMMON_SCHEMA.schema)
    .extend(MQTT_LIGHT_SCHEMA_SCHEMA.schema)
)

DISCOVERY_SCHEMA_JSON = _PLATFORM_SCHEMA_BASE.extend({}, extra=probatio.REMOVE_EXTRA)
