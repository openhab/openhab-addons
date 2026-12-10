"""Support for MQTT images."""

from __future__ import annotations

import probatio

from homeassistant.const import CONF_NAME
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.typing import ConfigType

from .config import MQTT_BASE_SCHEMA
from .const import (
    CONF_CONTENT_TYPE,
    CONF_IMAGE_ENCODING,
    CONF_IMAGE_TOPIC,
    CONF_URL_TEMPLATE,
    CONF_URL_TOPIC,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import valid_subscribe_topic

def validate_topic_required(config: ConfigType) -> ConfigType:
    """Ensure at least one subscribe topic is configured."""
    if CONF_IMAGE_TOPIC not in config and CONF_URL_TOPIC not in config:
        raise probatio.Invalid("Expected one of [`image_topic`, `url_topic`], got none")
    if CONF_CONTENT_TYPE in config and CONF_URL_TOPIC in config:
        raise probatio.Invalid(
            "Option `content_type` can not be used together with `url_topic`"
        )
    return config


PLATFORM_SCHEMA_BASE = MQTT_BASE_SCHEMA.extend(
    {
        probatio.Optional(CONF_CONTENT_TYPE): cv.string,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Exclusive(CONF_URL_TOPIC, "image_topic"): valid_subscribe_topic,
        probatio.Exclusive(CONF_IMAGE_TOPIC, "image_topic"): valid_subscribe_topic,
        probatio.Optional(CONF_IMAGE_ENCODING): probatio.In({"b64", "raw"}),
        probatio.Optional(CONF_URL_TEMPLATE): cv.template,
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

PLATFORM_SCHEMA_MODERN = probatio.All(PLATFORM_SCHEMA_BASE.schema, validate_topic_required)

DISCOVERY_SCHEMA = probatio.All(
    PLATFORM_SCHEMA_BASE.extend({}, extra=probatio.REMOVE_EXTRA), validate_topic_required
)
