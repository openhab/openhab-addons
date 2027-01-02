"""Support for MQTT sensors."""

from __future__ import annotations

import logging
from typing import Any

import probatio

from homeassistant.components.sensor import (
    AMBIGUOUS_UNITS,
    CONF_STATE_CLASS,
    DEVICE_CLASS_UNITS,
    DEVICE_CLASSES_SCHEMA,
    STATE_CLASS_UNITS,
    STATE_CLASSES_SCHEMA,
    SensorDeviceClass,
    SensorStateClass,
)
from homeassistant.const import (
    CONF_DEVICE_CLASS,
    CONF_ENTITY_CATEGORY,
    CONF_FORCE_UPDATE,
    CONF_NAME,
    CONF_UNIT_OF_MEASUREMENT,
)
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.typing import ConfigType

from .config import MQTT_RO_SCHEMA
from .const import (
    CONF_EXPIRE_AFTER,
    CONF_LAST_RESET_VALUE_TEMPLATE,
    CONF_OPTIONS,
    CONF_SUGGESTED_DISPLAY_PRECISION,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import entity_category_without_config

_LOGGER = logging.getLogger(__name__)

DEFAULT_FORCE_UPDATE = False

_PLATFORM_SCHEMA_BASE = MQTT_RO_SCHEMA.extend(MQTT_ENTITY_COMMON_SCHEMA.schema).extend(
    {
        probatio.Optional(CONF_DEVICE_CLASS): probatio.Any(DEVICE_CLASSES_SCHEMA, None),
        probatio.Optional(CONF_EXPIRE_AFTER): cv.positive_int,
        probatio.Optional(CONF_FORCE_UPDATE, default=DEFAULT_FORCE_UPDATE): cv.boolean,
        probatio.Optional(CONF_LAST_RESET_VALUE_TEMPLATE): cv.template,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_OPTIONS): cv.ensure_list,
        probatio.Optional(CONF_SUGGESTED_DISPLAY_PRECISION): cv.positive_int,
        probatio.Optional(CONF_STATE_CLASS): probatio.Any(STATE_CLASSES_SCHEMA, None),
        probatio.Optional(CONF_UNIT_OF_MEASUREMENT): probatio.Any(cv.string, None),
        # a sensor can not be added as a config entity
        probatio.Optional(CONF_ENTITY_CATEGORY): entity_category_without_config,
    }
)


def validate_sensor_state_and_device_class_config(config: ConfigType) -> ConfigType:
    """Validate the sensor options, state and device class config."""
    if (
        CONF_LAST_RESET_VALUE_TEMPLATE in config
        and (state_class := config.get(CONF_STATE_CLASS)) != SensorStateClass.TOTAL
    ):
        raise probatio.Invalid(
            f"The option `{CONF_LAST_RESET_VALUE_TEMPLATE}` cannot be used "
            f"together with state class `{state_class}`"
        )

    unit_of_measurement: str | None
    if (
        unit_of_measurement := config.get(CONF_UNIT_OF_MEASUREMENT)
    ) is not None and not unit_of_measurement.strip():
        config.pop(CONF_UNIT_OF_MEASUREMENT)

    # Only allow `options` to be set for `enum` sensors
    # to limit the possible sensor values
    if (options := config.get(CONF_OPTIONS)) is not None:
        if not options:
            raise probatio.Invalid("An empty options list is not allowed")
        if config.get(CONF_STATE_CLASS) or config.get(CONF_UNIT_OF_MEASUREMENT):
            raise probatio.Invalid(
                f"Specifying `{CONF_OPTIONS}` is not allowed together with "
                f"the `{CONF_STATE_CLASS}` or `{CONF_UNIT_OF_MEASUREMENT}` option"
            )

        if (device_class := config.get(CONF_DEVICE_CLASS)) != SensorDeviceClass.ENUM:
            raise probatio.Invalid(
                f"The option `{CONF_OPTIONS}` must be used "
                f"together with device class `{SensorDeviceClass.ENUM}`, "
                f"got `{CONF_DEVICE_CLASS}` '{device_class}'"
            )

    if (unit_of_measurement := config.get(CONF_UNIT_OF_MEASUREMENT)) is None:
        return config

    unit_of_measurement = config[CONF_UNIT_OF_MEASUREMENT] = AMBIGUOUS_UNITS.get(
        unit_of_measurement, unit_of_measurement
    )

    if (device_class := config.get(CONF_DEVICE_CLASS)) is None:
        return config

    if (
        (state_class := config.get(CONF_STATE_CLASS)) is not None
        and state_class in STATE_CLASS_UNITS
        and (unit_of_measurement := config.get(CONF_UNIT_OF_MEASUREMENT))
        not in STATE_CLASS_UNITS[state_class]
    ):
        raise probatio.Invalid(
            f"The unit of measurement '{unit_of_measurement}' is not valid "
            f"together with state class '{state_class}'"
        )

    if (
        device_class in DEVICE_CLASS_UNITS
        and unit_of_measurement not in DEVICE_CLASS_UNITS[device_class]
    ):
        raise probatio.Invalid(
            f"The unit of measurement `{unit_of_measurement}` is not valid "
            f"together with device class `{device_class}`",
        )

    return config


DISCOVERY_SCHEMA = probatio.All(
    _PLATFORM_SCHEMA_BASE.extend({}, extra=probatio.REMOVE_EXTRA),
    validate_sensor_state_and_device_class_config,
)
