"""Support for MQTT climate devices."""

from __future__ import annotations

from typing import Any

import probatio

from homeassistant.components import climate
from homeassistant.components.climate import (
    DEFAULT_MAX_HUMIDITY,
    DEFAULT_MIN_HUMIDITY,
    FAN_AUTO,
    FAN_HIGH,
    FAN_LOW,
    FAN_MEDIUM,
    PRESET_NONE,
    SWING_OFF,
    SWING_ON,
    HVACMode,
)
from homeassistant.const import (
    CONF_NAME,
    CONF_OPTIMISTIC,
    CONF_PAYLOAD_OFF,
    CONF_PAYLOAD_ON,
    CONF_TEMPERATURE_UNIT,
    CONF_VALUE_TEMPLATE,
    PRECISION_HALVES,
    PRECISION_TENTHS,
    PRECISION_WHOLE,
)
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.typing import ConfigType

from .config import DEFAULT_RETAIN, MQTT_BASE_SCHEMA
from .const import (
    CONF_ACTION_TEMPLATE,
    CONF_ACTION_TOPIC,
    CONF_CURRENT_HUMIDITY_TEMPLATE,
    CONF_CURRENT_HUMIDITY_TOPIC,
    CONF_CURRENT_TEMP_TEMPLATE,
    CONF_CURRENT_TEMP_TOPIC,
    CONF_FAN_MODE_COMMAND_TEMPLATE,
    CONF_FAN_MODE_COMMAND_TOPIC,
    CONF_FAN_MODE_LIST,
    CONF_FAN_MODE_STATE_TEMPLATE,
    CONF_FAN_MODE_STATE_TOPIC,
    CONF_HUMIDITY_COMMAND_TEMPLATE,
    CONF_HUMIDITY_COMMAND_TOPIC,
    CONF_HUMIDITY_MAX,
    CONF_HUMIDITY_MIN,
    CONF_HUMIDITY_STATE_TEMPLATE,
    CONF_HUMIDITY_STATE_TOPIC,
    CONF_MODE_COMMAND_TEMPLATE,
    CONF_MODE_COMMAND_TOPIC,
    CONF_MODE_LIST,
    CONF_MODE_STATE_TEMPLATE,
    CONF_MODE_STATE_TOPIC,
    CONF_POWER_COMMAND_TEMPLATE,
    CONF_POWER_COMMAND_TOPIC,
    CONF_PRECISION,
    CONF_PRESET_MODE_COMMAND_TEMPLATE,
    CONF_PRESET_MODE_COMMAND_TOPIC,
    CONF_PRESET_MODE_STATE_TOPIC,
    CONF_PRESET_MODE_VALUE_TEMPLATE,
    CONF_PRESET_MODES_LIST,
    CONF_RETAIN,
    CONF_SWING_HORIZONTAL_MODE_COMMAND_TEMPLATE,
    CONF_SWING_HORIZONTAL_MODE_COMMAND_TOPIC,
    CONF_SWING_HORIZONTAL_MODE_LIST,
    CONF_SWING_HORIZONTAL_MODE_STATE_TEMPLATE,
    CONF_SWING_HORIZONTAL_MODE_STATE_TOPIC,
    CONF_SWING_MODE_COMMAND_TEMPLATE,
    CONF_SWING_MODE_COMMAND_TOPIC,
    CONF_SWING_MODE_LIST,
    CONF_SWING_MODE_STATE_TEMPLATE,
    CONF_SWING_MODE_STATE_TOPIC,
    CONF_TEMP_COMMAND_TEMPLATE,
    CONF_TEMP_COMMAND_TOPIC,
    CONF_TEMP_HIGH_COMMAND_TEMPLATE,
    CONF_TEMP_HIGH_COMMAND_TOPIC,
    CONF_TEMP_HIGH_STATE_TEMPLATE,
    CONF_TEMP_HIGH_STATE_TOPIC,
    CONF_TEMP_INITIAL,
    CONF_TEMP_LOW_COMMAND_TEMPLATE,
    CONF_TEMP_LOW_COMMAND_TOPIC,
    CONF_TEMP_LOW_STATE_TEMPLATE,
    CONF_TEMP_LOW_STATE_TOPIC,
    CONF_TEMP_MAX,
    CONF_TEMP_MIN,
    CONF_TEMP_STATE_TEMPLATE,
    CONF_TEMP_STATE_TOPIC,
    CONF_TEMP_STEP,
    DEFAULT_OPTIMISTIC,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import valid_publish_topic, valid_subscribe_topic


def valid_preset_mode_configuration(config: ConfigType) -> ConfigType:
    """Validate that the preset mode reset payload is not one of the preset modes."""
    if PRESET_NONE in config[CONF_PRESET_MODES_LIST]:
        raise probatio.Invalid("preset_modes must not include preset mode 'none'")
    return config


def valid_humidity_range_configuration(config: ConfigType) -> ConfigType:
    """Validate a target_humidity range configuration, throws otherwise."""
    if config[CONF_HUMIDITY_MIN] >= config[CONF_HUMIDITY_MAX]:
        raise probatio.Invalid("target_humidity_max must be > target_humidity_min")
    if config[CONF_HUMIDITY_MAX] > 100:
        raise probatio.Invalid("max_humidity must be <= 100")

    return config


def valid_humidity_state_configuration(config: ConfigType) -> ConfigType:
    """Validate humidity state.

    Ensure that if CONF_HUMIDITY_STATE_TOPIC is set then
    CONF_HUMIDITY_COMMAND_TOPIC is also set.
    """
    if (
        CONF_HUMIDITY_STATE_TOPIC in config
        and CONF_HUMIDITY_COMMAND_TOPIC not in config
    ):
        raise probatio.Invalid(
            f"{CONF_HUMIDITY_STATE_TOPIC} cannot be used without"
            f" {CONF_HUMIDITY_COMMAND_TOPIC}"
        )

    return config


_PLATFORM_SCHEMA_BASE = MQTT_BASE_SCHEMA.extend(
    {
        probatio.Optional(CONF_CURRENT_HUMIDITY_TEMPLATE): cv.template,
        probatio.Optional(CONF_CURRENT_HUMIDITY_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_CURRENT_TEMP_TEMPLATE): cv.template,
        probatio.Optional(CONF_CURRENT_TEMP_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_FAN_MODE_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_FAN_MODE_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(
            CONF_FAN_MODE_LIST,
            default=[FAN_AUTO, FAN_LOW, FAN_MEDIUM, FAN_HIGH],
        ): cv.ensure_list,
        probatio.Optional(CONF_FAN_MODE_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_FAN_MODE_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_HUMIDITY_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_HUMIDITY_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(
            CONF_HUMIDITY_MIN, default=DEFAULT_MIN_HUMIDITY
        ): cv.positive_float,
        probatio.Optional(
            CONF_HUMIDITY_MAX, default=DEFAULT_MAX_HUMIDITY
        ): cv.positive_float,
        probatio.Optional(CONF_HUMIDITY_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_HUMIDITY_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_MODE_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_MODE_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(
            CONF_MODE_LIST,
            default=[
                HVACMode.AUTO,
                HVACMode.OFF,
                HVACMode.COOL,
                HVACMode.HEAT,
                HVACMode.DRY,
                HVACMode.FAN_ONLY,
            ],
        ): probatio.All(cv.ensure_list, [probatio.Coerce(HVACMode)]),
        probatio.Optional(CONF_MODE_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_MODE_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_OPTIMISTIC, default=DEFAULT_OPTIMISTIC): cv.boolean,
        probatio.Optional(CONF_PAYLOAD_ON, default="ON"): cv.string,
        probatio.Optional(CONF_PAYLOAD_OFF, default="OFF"): cv.string,
        probatio.Optional(CONF_POWER_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_POWER_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_PRECISION): probatio.All(
            probatio.Coerce(float),
            probatio.In([PRECISION_TENTHS, PRECISION_HALVES, PRECISION_WHOLE]),
        ),
        probatio.Optional(CONF_RETAIN, default=DEFAULT_RETAIN): cv.boolean,
        probatio.Optional(CONF_ACTION_TEMPLATE): cv.template,
        probatio.Optional(CONF_ACTION_TOPIC): valid_subscribe_topic,
        # CONF_PRESET_MODE_COMMAND_TOPIC and CONF_PRESET_MODES_LIST
        # must be used together
        probatio.Inclusive(
            CONF_PRESET_MODE_COMMAND_TOPIC, "preset_modes"
        ): valid_publish_topic,
        probatio.Inclusive(
            CONF_PRESET_MODES_LIST, "preset_modes", default=[]
        ): cv.ensure_list,
        probatio.Optional(CONF_PRESET_MODE_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_PRESET_MODE_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_PRESET_MODE_VALUE_TEMPLATE): cv.template,
        probatio.Optional(CONF_SWING_HORIZONTAL_MODE_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_SWING_HORIZONTAL_MODE_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(
            CONF_SWING_HORIZONTAL_MODE_LIST, default=[SWING_ON, SWING_OFF]
        ): cv.ensure_list,
        probatio.Optional(CONF_SWING_HORIZONTAL_MODE_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_SWING_HORIZONTAL_MODE_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_SWING_MODE_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_SWING_MODE_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(
            CONF_SWING_MODE_LIST, default=[SWING_ON, SWING_OFF]
        ): cv.ensure_list,
        probatio.Optional(CONF_SWING_MODE_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_SWING_MODE_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_TEMP_INITIAL): probatio.All(probatio.Coerce(float)),
        probatio.Optional(CONF_TEMP_MIN): probatio.Coerce(float),
        probatio.Optional(CONF_TEMP_MAX): probatio.Coerce(float),
        probatio.Optional(CONF_TEMP_STEP, default=1.0): probatio.Coerce(float),
        probatio.Optional(CONF_TEMP_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_TEMP_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_TEMP_HIGH_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_TEMP_HIGH_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_TEMP_HIGH_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_TEMP_HIGH_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_TEMP_LOW_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_TEMP_LOW_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_TEMP_LOW_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_TEMP_LOW_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_TEMP_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_TEMP_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_TEMPERATURE_UNIT): cv.temperature_unit,
        probatio.Optional(CONF_VALUE_TEMPLATE): cv.template,
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

_DISCOVERY_SCHEMA_BASE = _PLATFORM_SCHEMA_BASE.extend({}, extra=probatio.REMOVE_EXTRA)

DISCOVERY_SCHEMA = probatio.All(
    _DISCOVERY_SCHEMA_BASE,
    valid_preset_mode_configuration,
    valid_humidity_range_configuration,
    valid_humidity_state_configuration,
)
