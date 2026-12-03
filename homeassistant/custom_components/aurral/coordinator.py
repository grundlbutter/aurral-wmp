"""Polls Aurral and keeps the last answer."""

from __future__ import annotations

from dataclasses import dataclass, field
import logging
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.const import CONF_API_KEY, CONF_URL
from homeassistant.core import HomeAssistant
from homeassistant.exceptions import ConfigEntryAuthFailed
from homeassistant.helpers.aiohttp_client import async_get_clientsession
from homeassistant.helpers.update_coordinator import DataUpdateCoordinator

from .api import AurralAuthError, AurralConnectionError, fetch_status
from .const import DOMAIN, HEALTH_UNREACHABLE, SCAN_INTERVAL

_LOGGER = logging.getLogger(__name__)

type AurralConfigEntry = ConfigEntry[AurralCoordinator]


@dataclass
class AurralData:
    """One poll's result.

    When Aurral does not answer, `online` is False and `status` keeps the last
    answer, so the start time survives an outage and a restart still shows.
    """

    online: bool
    status: dict[str, Any] = field(default_factory=dict)
    error: str | None = None

    @property
    def health(self) -> str:
        return self.status.get("status", HEALTH_UNREACHABLE) if self.online else HEALTH_UNREACHABLE


class AurralCoordinator(DataUpdateCoordinator[AurralData]):
    """Fetches /api/health/status.

    A failed request becomes data (online=False) instead of an update failure,
    so the health and connectivity entities can report the outage rather than
    going unavailable themselves.
    """

    config_entry: AurralConfigEntry

    def __init__(self, hass: HomeAssistant, entry: AurralConfigEntry) -> None:
        super().__init__(
            hass,
            _LOGGER,
            config_entry=entry,
            name=DOMAIN,
            update_interval=SCAN_INTERVAL,
        )
        self.url: str = entry.data[CONF_URL]
        self._api_key: str = entry.data[CONF_API_KEY]
        self._session = async_get_clientsession(hass)

    async def _async_update_data(self) -> AurralData:
        try:
            status = await fetch_status(self._session, self.url, self._api_key)
        except AurralAuthError as err:
            raise ConfigEntryAuthFailed("Aurral rejected the API key") from err
        except AurralConnectionError as err:
            if self.data is None or self.data.online:
                _LOGGER.warning("Aurral at %s is unreachable: %s", self.url, err)
            last = self.data.status if self.data else {}
            return AurralData(online=False, status=last, error=str(err))
        if self.data is not None and not self.data.online:
            _LOGGER.info("Aurral at %s is reachable again", self.url)
        return AurralData(online=True, status=status)
