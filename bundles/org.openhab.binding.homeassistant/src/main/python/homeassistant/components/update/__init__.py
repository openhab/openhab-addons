"""Component to allow for providing device or service updates."""

from __future__ import annotations

from enum import StrEnum

import probatio


class UpdateDeviceClass(StrEnum):
    """Device class for update."""

    FIRMWARE = "firmware"


DEVICE_CLASSES_SCHEMA = probatio.All(probatio.Lower, probatio.Coerce(UpdateDeviceClass))
