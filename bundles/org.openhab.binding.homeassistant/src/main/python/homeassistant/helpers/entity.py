"""An abstract class for entities."""

from __future__ import annotations

from typing import Final

import probatio

from homeassistant.const import (
    EntityCategory,
)

ENTITY_CATEGORIES_SCHEMA: Final = probatio.Coerce(EntityCategory)
