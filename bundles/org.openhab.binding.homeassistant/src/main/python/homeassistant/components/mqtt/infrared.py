"""MQTT infrared configuration schemas."""

import voluptuous as vol

from homeassistant.const import CONF_NAME, CONF_VALUE_TEMPLATE
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.typing import ConfigType

from .config import MQTT_BASE_SCHEMA
from .const import (
    CONF_COMMAND_TEMPLATE,
    CONF_COMMAND_TOPIC,
    CONF_RETAIN,
    CONF_SCHEMA,
    CONF_STATE_TOPIC,
    DEFAULT_RETAIN,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import valid_publish_topic, valid_subscribe_topic

EMITTER_SCHEMA = MQTT_BASE_SCHEMA.extend(
    {
        vol.Required(CONF_SCHEMA): "emitter",
        vol.Required(CONF_COMMAND_TOPIC): valid_publish_topic,
        vol.Optional(CONF_COMMAND_TEMPLATE): cv.template,
        vol.Optional(CONF_RETAIN, default=DEFAULT_RETAIN): cv.boolean,
        vol.Optional(CONF_NAME): vol.Any(cv.string, None),
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

RECEIVER_SCHEMA = MQTT_BASE_SCHEMA.extend(
    {
        vol.Required(CONF_SCHEMA): "receiver",
        vol.Required(CONF_STATE_TOPIC): valid_subscribe_topic,
        vol.Optional(CONF_VALUE_TEMPLATE): cv.template,
        vol.Optional(CONF_NAME): vol.Any(cv.string, None),
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)


_DISCOVERY_SCHEMAS = {
    "emitter": EMITTER_SCHEMA.extend({}, extra=vol.REMOVE_EXTRA),
    "receiver": RECEIVER_SCHEMA.extend({}, extra=vol.REMOVE_EXTRA),
}


def _validate_discovery(config: ConfigType) -> ConfigType:
    """Validate the discovery configuration for the selected infrared schema."""
    return _DISCOVERY_SCHEMAS[config[CONF_SCHEMA]](config)


DISCOVERY_SCHEMA = vol.All(
    vol.Schema(
        {vol.Required(CONF_SCHEMA): vol.In(_DISCOVERY_SCHEMAS)},
        extra=vol.ALLOW_EXTRA,
    ),
    _validate_discovery,
)
