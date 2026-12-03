"""Sensors for Aurral."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime
from typing import Any

from homeassistant.components.sensor import (
    SensorDeviceClass,
    SensorEntity,
    SensorEntityDescription,
    SensorStateClass,
)
from homeassistant.const import EntityCategory
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback
from homeassistant.util import dt as dt_util

from .const import HEALTH_DEGRADED, HEALTH_OK, HEALTH_UNREACHABLE
from .coordinator import AurralConfigEntry, AurralData
from .entity import AurralEntity

PARALLEL_UPDATES = 0


def _started_at(data: AurralData) -> datetime | None:
    value = data.status.get("startedAt")
    return dt_util.parse_datetime(value) if isinstance(value, str) else None


def _library_count(kind: str) -> Callable[[AurralData], int | None]:
    def read(data: AurralData) -> int | None:
        library = data.status.get("library") or {}
        value = library.get(kind)
        return value if isinstance(value, int) else None

    return read


@dataclass(frozen=True, kw_only=True)
class AurralSensorDescription(SensorEntityDescription):
    """Describes an Aurral sensor."""

    value: Callable[[AurralData], Any]
    available_offline: bool = False


SENSORS = (
    AurralSensorDescription(
        key="health",
        device_class=SensorDeviceClass.ENUM,
        options=[HEALTH_OK, HEALTH_DEGRADED, HEALTH_UNREACHABLE],
        value=lambda data: data.health,
        available_offline=True,
    ),
    AurralSensorDescription(
        key="up_since",
        device_class=SensorDeviceClass.TIMESTAMP,
        entity_category=EntityCategory.DIAGNOSTIC,
        value=_started_at,
        available_offline=True,
    ),
    AurralSensorDescription(
        key="artists",
        state_class=SensorStateClass.MEASUREMENT,
        value=_library_count("artists"),
    ),
    AurralSensorDescription(
        key="albums",
        state_class=SensorStateClass.MEASUREMENT,
        value=_library_count("albums"),
    ),
    AurralSensorDescription(
        key="tracks",
        state_class=SensorStateClass.MEASUREMENT,
        value=_library_count("tracks"),
    ),
)


async def async_setup_entry(
    hass: HomeAssistant,
    entry: AurralConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    """Add Aurral sensors."""
    coordinator = entry.runtime_data
    async_add_entities(AurralSensor(coordinator, description) for description in SENSORS)


class AurralSensor(AurralEntity, SensorEntity):
    """A value from Aurral's status summary."""

    entity_description: AurralSensorDescription

    def __init__(self, coordinator, description: AurralSensorDescription) -> None:
        super().__init__(coordinator, description.key)
        self.entity_description = description

    @property
    def available(self) -> bool:
        if not super().available:
            return False
        return self.entity_description.available_offline or self.coordinator.data.online

    @property
    def native_value(self) -> Any:
        return self.entity_description.value(self.coordinator.data)

    @property
    def extra_state_attributes(self) -> dict[str, Any] | None:
        if self.entity_description.key != "health":
            return None
        data = self.coordinator.data
        if not data.online:
            return {"error": data.error}
        checks = data.status.get("checks") or {}
        return {
            "database_check": checks.get("database"),
            "library_folder_check": checks.get("libraryFolder"),
        }
