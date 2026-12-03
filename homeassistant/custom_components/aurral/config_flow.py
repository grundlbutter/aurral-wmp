"""Config flow for Aurral."""

from __future__ import annotations

from collections.abc import Mapping
from typing import Any

import voluptuous as vol

from homeassistant.config_entries import ConfigFlow, ConfigFlowResult
from homeassistant.const import CONF_API_KEY, CONF_URL
from homeassistant.helpers.aiohttp_client import async_get_clientsession

from .api import AurralAuthError, AurralConnectionError, fetch_status
from .const import DOMAIN

USER_SCHEMA = vol.Schema(
    {
        vol.Required(CONF_URL, default="http://192.168.0.12:3001"): str,
        vol.Required(CONF_API_KEY): str,
    }
)
REAUTH_SCHEMA = vol.Schema({vol.Required(CONF_API_KEY): str})


class AurralConfigFlow(ConfigFlow, domain=DOMAIN):
    """Connect Home Assistant to an Aurral server."""

    VERSION = 1

    async def _check(self, url: str, api_key: str) -> str | None:
        try:
            await fetch_status(async_get_clientsession(self.hass), url, api_key)
        except AurralAuthError:
            return "invalid_auth"
        except AurralConnectionError:
            return "cannot_connect"
        return None

    async def async_step_user(self, user_input: dict[str, Any] | None = None) -> ConfigFlowResult:
        errors: dict[str, str] = {}
        if user_input is not None:
            url = user_input[CONF_URL].strip().rstrip("/")
            await self.async_set_unique_id(url.lower())
            self._abort_if_unique_id_configured()
            error = await self._check(url, user_input[CONF_API_KEY].strip())
            if error is None:
                return self.async_create_entry(
                    title="Aurral",
                    data={CONF_URL: url, CONF_API_KEY: user_input[CONF_API_KEY].strip()},
                )
            errors["base"] = error
        return self.async_show_form(
            step_id="user",
            data_schema=self.add_suggested_values_to_schema(USER_SCHEMA, user_input),
            errors=errors,
        )

    async def async_step_reauth(self, entry_data: Mapping[str, Any]) -> ConfigFlowResult:
        return await self.async_step_reauth_confirm()

    async def async_step_reauth_confirm(
        self, user_input: dict[str, Any] | None = None
    ) -> ConfigFlowResult:
        errors: dict[str, str] = {}
        entry = self._get_reauth_entry()
        if user_input is not None:
            api_key = user_input[CONF_API_KEY].strip()
            error = await self._check(entry.data[CONF_URL], api_key)
            if error is None:
                return self.async_update_reload_and_abort(
                    entry, data_updates={CONF_API_KEY: api_key}
                )
            errors["base"] = error
        return self.async_show_form(
            step_id="reauth_confirm", data_schema=REAUTH_SCHEMA, errors=errors
        )
