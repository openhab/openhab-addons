"""Support for MQTT sirens."""

from __future__ import annotations

import logging

import probatio

from homeassistant.components.siren import TURN_ON_SCHEMA
from homeassistant.const import (
    CONF_NAME,
    CONF_PAYLOAD_OFF,
    CONF_PAYLOAD_ON,
)
from homeassistant.helpers import config_validation as cv
from homeassistant.util.json import json_loads_object

from .config import MQTT_RW_SCHEMA
from .const import (
    CONF_AVAILABLE_TONES,
    CONF_COMMAND_OFF_TEMPLATE,
    CONF_COMMAND_TEMPLATE,
    CONF_STATE_OFF,
    CONF_STATE_ON,
    CONF_STATE_VALUE_TEMPLATE,
    CONF_SUPPORT_DURATION,
    CONF_SUPPORT_VOLUME_SET,
    DEFAULT_PAYLOAD_OFF,
    DEFAULT_PAYLOAD_ON,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA

PLATFORM_SCHEMA_MODERN = MQTT_RW_SCHEMA.extend(
    {
        probatio.Optional(CONF_AVAILABLE_TONES): cv.ensure_list,
        probatio.Optional(CONF_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_COMMAND_OFF_TEMPLATE): cv.template,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_PAYLOAD_OFF, default=DEFAULT_PAYLOAD_OFF): cv.string,
        probatio.Optional(CONF_PAYLOAD_ON, default=DEFAULT_PAYLOAD_ON): cv.string,
        probatio.Optional(CONF_STATE_OFF): cv.string,
        probatio.Optional(CONF_STATE_ON): cv.string,
        probatio.Optional(CONF_STATE_VALUE_TEMPLATE): cv.template,
        probatio.Optional(CONF_SUPPORT_DURATION, default=True): cv.boolean,
        probatio.Optional(CONF_SUPPORT_VOLUME_SET, default=True): cv.boolean,
    },
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

DISCOVERY_SCHEMA = probatio.All(PLATFORM_SCHEMA_MODERN.extend({}, extra=probatio.REMOVE_EXTRA))


_LOGGER = logging.getLogger(__name__)

# openHAB adaptation of MqttSiren._state_message_received. Java renders the value
# template and applies the returned state and parameters to the supported channels.
_TURN_ON_PARAMETERS = probatio.All(TURN_ON_SCHEMA)


def parse_siren_state(payload: str, state_on: str, state_off: str) -> dict:
    """Parse rendered MQTT state and validate any turn-on parameters."""
    if not payload or payload == "{}":
        return {}
    if payload in (state_on, state_off, "None"):
        return {"state": payload}
    try:
        parameters = json_loads_object(payload)
    except ValueError:
        # The vendored JSON loader also raises ValueError for non-object payloads.
        _LOGGER.debug("Ignoring invalid MQTT siren state payload")
        return {}

    # Preserve a recognized switch state even if validation rejects the options.
    state = parameters.pop("state", None)
    result = {"state": state} if state in (state_on, state_off, "None") else {}
    if parameters:
        try:
            result.update(_TURN_ON_PARAMETERS(parameters))
        except (probatio.Invalid, OverflowError):
            # The standard JSON decoder accepts infinity, which can overflow integer coercion.
            _LOGGER.debug("Ignoring invalid MQTT siren state parameters")
    return result
