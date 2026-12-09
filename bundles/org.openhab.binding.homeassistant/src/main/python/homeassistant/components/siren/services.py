"""Siren turn-on validation from Home Assistant."""

import probatio

from homeassistant.helpers import config_validation as cv

TURN_ON_SCHEMA = {
    probatio.Optional("tone"): probatio.Any(probatio.Coerce(int), cv.string),
    probatio.Optional("duration"): cv.positive_int,
    probatio.Optional("volume_level"): cv.small_float,
}
