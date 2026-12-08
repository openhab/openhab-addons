"""Configure update platform in a device through MQTT topic."""

from __future__ import annotations

import probatio

from homeassistant.components.update import (
    DEVICE_CLASSES_SCHEMA,
)
from homeassistant.const import CONF_DEVICE_CLASS, CONF_NAME
from homeassistant.helpers import config_validation as cv

from .config import DEFAULT_RETAIN, MQTT_RO_SCHEMA
from .const import CONF_COMMAND_TOPIC, CONF_RETAIN
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import valid_publish_topic, valid_subscribe_topic

CONF_DISPLAY_PRECISION = "display_precision"
CONF_LATEST_VERSION_TEMPLATE = "latest_version_template"
CONF_LATEST_VERSION_TOPIC = "latest_version_topic"
CONF_PAYLOAD_INSTALL = "payload_install"
CONF_RELEASE_SUMMARY = "release_summary"
CONF_RELEASE_URL = "release_url"
CONF_TITLE = "title"


PLATFORM_SCHEMA_MODERN = MQTT_RO_SCHEMA.extend(
    {
        probatio.Optional(CONF_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_DEVICE_CLASS): probatio.Any(DEVICE_CLASSES_SCHEMA, None),
        probatio.Optional(CONF_DISPLAY_PRECISION, default=0): cv.positive_int,
        probatio.Optional(CONF_LATEST_VERSION_TEMPLATE): cv.template,
        probatio.Optional(CONF_LATEST_VERSION_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_PAYLOAD_INSTALL): cv.string,
        probatio.Optional(CONF_RELEASE_SUMMARY): cv.string,
        probatio.Optional(CONF_RELEASE_URL): cv.string,
        probatio.Optional(CONF_RETAIN, default=DEFAULT_RETAIN): cv.boolean,
        probatio.Optional(CONF_TITLE): cv.string,
    },
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)


DISCOVERY_SCHEMA = probatio.All(PLATFORM_SCHEMA_MODERN.extend({}, extra=probatio.REMOVE_EXTRA))
