"""Support for MQTT lawn mowers."""

from __future__ import annotations

import probatio

from homeassistant.const import CONF_NAME, CONF_OPTIMISTIC
from homeassistant.helpers import config_validation as cv

from .config import MQTT_BASE_SCHEMA
from .const import CONF_RETAIN, DEFAULT_OPTIMISTIC, DEFAULT_RETAIN
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import valid_publish_topic, valid_subscribe_topic

CONF_ACTIVITY_STATE_TOPIC = "activity_state_topic"
CONF_ACTIVITY_VALUE_TEMPLATE = "activity_value_template"
CONF_DOCK_COMMAND_TOPIC = "dock_command_topic"
CONF_DOCK_COMMAND_TEMPLATE = "dock_command_template"
CONF_PAUSE_COMMAND_TOPIC = "pause_command_topic"
CONF_PAUSE_COMMAND_TEMPLATE = "pause_command_template"
CONF_START_MOWING_COMMAND_TOPIC = "start_mowing_command_topic"
CONF_START_MOWING_COMMAND_TEMPLATE = "start_mowing_command_template"

CONF_STOP_COMMAND_TOPIC = "stop_command_topic"
CONF_STOP_COMMAND_TEMPLATE = "stop_command_template"


PLATFORM_SCHEMA_MODERN = MQTT_BASE_SCHEMA.extend(
    {
        probatio.Optional(CONF_ACTIVITY_VALUE_TEMPLATE): cv.template,
        probatio.Optional(CONF_ACTIVITY_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_DOCK_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_DOCK_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_OPTIMISTIC, default=DEFAULT_OPTIMISTIC): cv.boolean,
        probatio.Optional(CONF_PAUSE_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_PAUSE_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_RETAIN, default=DEFAULT_RETAIN): cv.boolean,
        probatio.Optional(CONF_START_MOWING_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_START_MOWING_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_STOP_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_STOP_COMMAND_TOPIC): valid_publish_topic,
    },
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

DISCOVERY_SCHEMA = probatio.All(PLATFORM_SCHEMA_MODERN.extend({}, extra=probatio.REMOVE_EXTRA))
