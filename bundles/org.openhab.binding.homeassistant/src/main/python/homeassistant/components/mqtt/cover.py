"""Support for MQTT cover devices."""

from __future__ import annotations

from typing import Any

import probatio

from homeassistant.components.cover import (
    DEVICE_CLASSES_SCHEMA,
)
from homeassistant.const import (
    CONF_DEVICE_CLASS,
    CONF_NAME,
    CONF_OPTIMISTIC,
    CONF_VALUE_TEMPLATE,
    STATE_CLOSED,
    STATE_CLOSING,
    STATE_OPEN,
    STATE_OPENING,
)
from homeassistant.helpers import config_validation as cv
from homeassistant.helpers.typing import ConfigType

from .config import MQTT_BASE_SCHEMA
from .const import (
    CONF_COMMAND_TOPIC,
    CONF_GET_POSITION_TEMPLATE,
    CONF_GET_POSITION_TOPIC,
    CONF_PAYLOAD_CLOSE,
    CONF_PAYLOAD_OPEN,
    CONF_PAYLOAD_STOP,
    CONF_PAYLOAD_STOP_TILT,
    CONF_POSITION_CLOSED,
    CONF_POSITION_OPEN,
    CONF_RETAIN,
    CONF_SET_POSITION_TEMPLATE,
    CONF_SET_POSITION_TOPIC,
    CONF_STATE_CLOSED,
    CONF_STATE_CLOSING,
    CONF_STATE_OPEN,
    CONF_STATE_OPENING,
    CONF_STATE_STOPPED,
    CONF_STATE_TOPIC,
    CONF_TILT_CLOSED_POSITION,
    CONF_TILT_COMMAND_TEMPLATE,
    CONF_TILT_COMMAND_TOPIC,
    CONF_TILT_MAX,
    CONF_TILT_MIN,
    CONF_TILT_OPEN_POSITION,
    CONF_TILT_STATE_OPTIMISTIC,
    CONF_TILT_STATUS_TEMPLATE,
    CONF_TILT_STATUS_TOPIC,
    DEFAULT_OPTIMISTIC,
    DEFAULT_PAYLOAD_CLOSE,
    DEFAULT_PAYLOAD_OPEN,
    DEFAULT_PAYLOAD_STOP,
    DEFAULT_POSITION_CLOSED,
    DEFAULT_POSITION_OPEN,
    DEFAULT_RETAIN,
    DEFAULT_STATE_STOPPED,
    DEFAULT_TILT_MAX,
    DEFAULT_TILT_MIN,
    DEFAULT_TILT_OPTIMISTIC,
)
from .schemas import MQTT_ENTITY_COMMON_SCHEMA
from .util import valid_publish_topic, valid_subscribe_topic


CONF_CLOSED_TILT_POSITIONS = "closed_tilt_positions"
CONF_OPEN_TILT_POSITION = "open_tilt_position"
CONF_TILT_END_ANGLE = "tilt_end_angle"
CONF_TILT_START_ANGLE = "tilt_start_angle"

LEGACY_TILT_OPTIONS = (CONF_TILT_OPEN_POSITION, CONF_TILT_CLOSED_POSITION)

TILT_POSITION_OPTIONS = (
    CONF_TILT_START_ANGLE,
    CONF_TILT_END_ANGLE,
    CONF_OPEN_TILT_POSITION,
    CONF_CLOSED_TILT_POSITIONS,
)


def resolve_tilt_positions(config: ConfigType) -> tuple[int, list[int]]:
    """Return the open and closed tilt positions, as the cover entity derives them."""
    start: int | None = config.get(CONF_TILT_START_ANGLE)
    end: int | None = config.get(CONF_TILT_END_ANGLE)
    if (open_position := config.get(CONF_OPEN_TILT_POSITION)) is None:
        if start is None or end is None:
            open_position = 100
        else:
            open_position = min(max(round(-start * 100 / (end - start)), 0), 100)
    closed_positions: list[int] | None
    if (closed_positions := config.get(CONF_CLOSED_TILT_POSITIONS)) is None:
        if start is None or end is None:
            closed_positions = [100 if open_position == 0 else 0]
        else:
            flattest = max(abs(start), abs(end))
            closed_positions = [
                position
                for position, angle in ((0, start), (100, end))
                if abs(angle) == flattest
            ]
    return open_position, closed_positions


def validate_options(config: ConfigType) -> ConfigType:
    """Validate options.

    If set position topic is set then get position topic is set as well.
    """
    if CONF_SET_POSITION_TOPIC in config and CONF_GET_POSITION_TOPIC not in config:
        raise probatio.Invalid(
            f"'{CONF_SET_POSITION_TOPIC}' must be set together with"
            f" '{CONF_GET_POSITION_TOPIC}'."
        )

    # if templates are set make sure the topic for the template is also set

    if CONF_VALUE_TEMPLATE in config and CONF_STATE_TOPIC not in config:
        raise probatio.Invalid(
            f"'{CONF_VALUE_TEMPLATE}' must be set together with '{CONF_STATE_TOPIC}'."
        )

    if CONF_GET_POSITION_TEMPLATE in config and CONF_GET_POSITION_TOPIC not in config:
        raise probatio.Invalid(
            f"'{CONF_GET_POSITION_TEMPLATE}' must be set together with"
            f" '{CONF_GET_POSITION_TOPIC}'."
        )

    if CONF_SET_POSITION_TEMPLATE in config and CONF_SET_POSITION_TOPIC not in config:
        raise probatio.Invalid(
            f"'{CONF_SET_POSITION_TEMPLATE}' must be set together with"
            f" '{CONF_SET_POSITION_TOPIC}'."
        )

    if CONF_TILT_COMMAND_TEMPLATE in config and CONF_TILT_COMMAND_TOPIC not in config:
        raise probatio.Invalid(
            f"'{CONF_TILT_COMMAND_TEMPLATE}' must be set together with"
            f" '{CONF_TILT_COMMAND_TOPIC}'."
        )

    if CONF_TILT_STATUS_TEMPLATE in config and CONF_TILT_STATUS_TOPIC not in config:
        raise probatio.Invalid(
            f"'{CONF_TILT_STATUS_TEMPLATE}' must be set together with"
            f" '{CONF_TILT_STATUS_TOPIC}'."
        )

    if (CONF_TILT_START_ANGLE in config) != (CONF_TILT_END_ANGLE in config):
        raise probatio.Invalid(
            f"'{CONF_TILT_START_ANGLE}' must be set together with"
            f" '{CONF_TILT_END_ANGLE}'."
        )

    if (
        CONF_TILT_START_ANGLE in config
        and config[CONF_TILT_START_ANGLE] == config[CONF_TILT_END_ANGLE]
    ):
        raise probatio.Invalid(
            f"'{CONF_TILT_START_ANGLE}' and '{CONF_TILT_END_ANGLE}' must differ."
        )

    if any(option in config for option in LEGACY_TILT_OPTIONS) and any(
        option in config for option in TILT_POSITION_OPTIONS
    ):
        raise probatio.Invalid(
            f"'{CONF_TILT_OPEN_POSITION}' and '{CONF_TILT_CLOSED_POSITION}' cannot"
            f" be used together with '{CONF_TILT_START_ANGLE}',"
            f" '{CONF_TILT_END_ANGLE}', '{CONF_OPEN_TILT_POSITION}' or"
            f" '{CONF_CLOSED_TILT_POSITIONS}'."
        )

    open_position, closed_positions = resolve_tilt_positions(config)
    if open_position in closed_positions:
        raise probatio.Invalid(
            f"The open tilt position {open_position} must not be one of the closed"
            f" tilt positions {closed_positions}."
        )

    return config


_PLATFORM_SCHEMA_BASE = MQTT_BASE_SCHEMA.extend(
    {
        probatio.Optional(CONF_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_DEVICE_CLASS): probatio.Any(DEVICE_CLASSES_SCHEMA, None),
        probatio.Optional(CONF_GET_POSITION_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_NAME): probatio.Any(cv.string, None),
        probatio.Optional(CONF_OPTIMISTIC, default=DEFAULT_OPTIMISTIC): cv.boolean,
        probatio.Optional(CONF_PAYLOAD_CLOSE, default=DEFAULT_PAYLOAD_CLOSE): probatio.Any(
            cv.string, None
        ),
        probatio.Optional(CONF_PAYLOAD_OPEN, default=DEFAULT_PAYLOAD_OPEN): probatio.Any(
            cv.string, None
        ),
        probatio.Optional(CONF_PAYLOAD_STOP, default=DEFAULT_PAYLOAD_STOP): probatio.Any(
            cv.string, None
        ),
        probatio.Optional(CONF_POSITION_CLOSED, default=DEFAULT_POSITION_CLOSED): int,
        probatio.Optional(CONF_POSITION_OPEN, default=DEFAULT_POSITION_OPEN): int,
        probatio.Optional(CONF_RETAIN, default=DEFAULT_RETAIN): cv.boolean,
        probatio.Optional(CONF_SET_POSITION_TEMPLATE): cv.template,
        probatio.Optional(CONF_SET_POSITION_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_STATE_CLOSED, default=STATE_CLOSED): cv.string,
        probatio.Optional(CONF_STATE_CLOSING, default=STATE_CLOSING): cv.string,
        probatio.Optional(CONF_STATE_OPEN, default=STATE_OPEN): cv.string,
        probatio.Optional(CONF_STATE_OPENING, default=STATE_OPENING): cv.string,
        probatio.Optional(CONF_STATE_STOPPED, default=DEFAULT_STATE_STOPPED): cv.string,
        probatio.Optional(CONF_STATE_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_TILT_CLOSED_POSITION): int,
        probatio.Optional(CONF_TILT_COMMAND_TOPIC): valid_publish_topic,
        probatio.Optional(CONF_TILT_MAX, default=DEFAULT_TILT_MAX): int,
        probatio.Optional(CONF_TILT_MIN, default=DEFAULT_TILT_MIN): int,
        probatio.Optional(CONF_TILT_OPEN_POSITION): int,
        probatio.Optional(CONF_TILT_START_ANGLE): probatio.All(int, probatio.Range(min=-90, max=90)),
        probatio.Optional(CONF_TILT_END_ANGLE): probatio.All(int, probatio.Range(min=-90, max=90)),
        probatio.Optional(CONF_OPEN_TILT_POSITION): probatio.All(
            int, probatio.Range(min=0, max=100)
        ),
        probatio.Optional(CONF_CLOSED_TILT_POSITIONS): probatio.All(
            cv.ensure_list,
            [probatio.In([0, 100])],
            probatio.Length(min=1),
            probatio.Unique(),
            sorted,
        ),
        probatio.Optional(
            CONF_TILT_STATE_OPTIMISTIC, default=DEFAULT_TILT_OPTIMISTIC
        ): cv.boolean,
        probatio.Optional(CONF_TILT_STATUS_TOPIC): valid_subscribe_topic,
        probatio.Optional(CONF_TILT_STATUS_TEMPLATE): cv.template,
        probatio.Optional(CONF_VALUE_TEMPLATE): cv.template,
        probatio.Optional(CONF_GET_POSITION_TEMPLATE): cv.template,
        probatio.Optional(CONF_TILT_COMMAND_TEMPLATE): cv.template,
        probatio.Optional(CONF_PAYLOAD_STOP_TILT, default=DEFAULT_PAYLOAD_STOP): probatio.Any(
            cv.string, None
        ),
    }
).extend(MQTT_ENTITY_COMMON_SCHEMA.schema)

DISCOVERY_SCHEMA = probatio.All(
    _PLATFORM_SCHEMA_BASE.extend({}, extra=probatio.REMOVE_EXTRA),
    validate_options,
)
