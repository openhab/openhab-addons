"""Support for MQTT water heater devices."""

from __future__ import annotations

import probatio

from homeassistant.components.water_heater import (
    STATE_ECO,
    STATE_ELECTRIC,
    STATE_GAS,
    STATE_HEAT_PUMP,
    STATE_HIGH_DEMAND,
    STATE_PERFORMANCE,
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
    STATE_OFF,
)
from homeassistant.helpers import config_validation as cv

from .config import DEFAULT_RETAIN, MQTT_BASE_SCHEMA
from .const import (
    CONF_CURRENT_TEMP_TEMPLATE,
    CONF_CURRENT_TEMP_TOPIC,
    CONF_MODE_COMMAND_TEMPLATE,
    CONF_MODE_COMMAND_TOPIC,
    CONF_MODE_LIST,
    CONF_MODE_STATE_TEMPLATE,
    CONF_MODE_STATE_TOPIC,
    CONF_POWER_COMMAND_TEMPLATE,
    CONF_POWER_COMMAND_TOPIC,
    CONF_PRECISION,
    CONF_RETAIN,
    CONF_TEMP_COMMAND_TEMPLATE,
    CONF_TEMP_COMMAND_TOPIC,
    CONF_TEMP_INITIAL,
    CONF_TEMP_MAX,
    CONF_TEMP_MIN,
    CONF_TEMP_STATE_TEMPLATE,
    CONF_TEMP_STATE_TOPIC,
    DEFAULT_OPTIMISTIC,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import valid_publish_topic, valid_subscribe_topic

_PLATFORM_SCHEMA_BASE = MQTT_BASE_SCHEMA.extend(
    {
        probatio.Optional(CONF_CURRENT_TEMP_TEMPLATE): cv.template,
        probatio.Optional(CONF_CURRENT_TEMP_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_MODE_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_MODE_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(
            CONF_MODE_LIST,
            default=[
                STATE_ECO,
                STATE_ELECTRIC,
                STATE_GAS,
                STATE_HEAT_PUMP,
                STATE_HIGH_DEMAND,
                STATE_PERFORMANCE,
                STATE_OFF,
            ],
        ): cv.ensure_list,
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
        probatio.Optional(CONF_TEMP_INITIAL): probatio.Coerce(float),
        probatio.Optional(CONF_TEMP_MIN): probatio.Coerce(float),
        probatio.Optional(CONF_TEMP_MAX): probatio.Coerce(float),
        probatio.Optional(CONF_TEMP_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_TEMP_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_TEMP_STATE_TEMPLATE): cv.template,
        probatio.Optional(CONF_TEMP_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_TEMPERATURE_UNIT): cv.temperature_unit,
        probatio.Optional(CONF_VALUE_TEMPLATE): cv.template,
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

_DISCOVERY_SCHEMA_BASE = _PLATFORM_SCHEMA_BASE.extend({}, extra=probatio.REMOVE_EXTRA)

DISCOVERY_SCHEMA = probatio.All(
    _DISCOVERY_SCHEMA_BASE,
)
