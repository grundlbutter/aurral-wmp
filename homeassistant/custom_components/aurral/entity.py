"""Base entity for Aurral."""

from __future__ import annotations

from homeassistant.helpers.device_registry import DeviceEntryType, DeviceInfo
from homeassistant.helpers.update_coordinator import CoordinatorEntity

from .const import DOMAIN
from .coordinator import AurralCoordinator


class AurralEntity(CoordinatorEntity[AurralCoordinator]):
    """An entity on the Aurral server device."""

    _attr_has_entity_name = True

    def __init__(self, coordinator: AurralCoordinator, key: str) -> None:
        super().__init__(coordinator)
        entry = coordinator.config_entry
        self._attr_unique_id = f"{entry.entry_id}_{key}"
        self._attr_translation_key = key
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, entry.entry_id)},
            name="Aurral",
            manufacturer="Aurral",
            entry_type=DeviceEntryType.SERVICE,
            configuration_url=coordinator.url,
            sw_version=coordinator.data.status.get("version") if coordinator.data else None,
        )
