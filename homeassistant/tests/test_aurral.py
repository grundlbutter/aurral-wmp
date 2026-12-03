"""Tests for the Aurral integration."""

from datetime import timedelta

import aiohttp
from homeassistant import config_entries
from homeassistant.const import CONF_API_KEY, CONF_URL, STATE_OFF, STATE_ON, STATE_UNAVAILABLE
from homeassistant.core import HomeAssistant
from homeassistant.data_entry_flow import FlowResultType
from homeassistant.util import dt as dt_util
from pytest_homeassistant_custom_component.common import MockConfigEntry, async_fire_time_changed
from pytest_homeassistant_custom_component.test_util.aiohttp import AiohttpClientMocker

from custom_components.aurral.const import DOMAIN

URL = "http://aurral.test:3001"
STATUS_URL = f"{URL}/api/health/status"
STATUS = {
    "status": "ok",
    "version": "abc123",
    "startedAt": "2026-12-03T10:00:00.000Z",
    "uptimeSeconds": 60,
    "checks": {"database": "ok", "libraryFolder": "ok"},
    "library": {"artists": 12, "albums": 34, "tracks": 567},
}


async def setup_entry(hass: HomeAssistant) -> MockConfigEntry:
    entry = MockConfigEntry(domain=DOMAIN, data={CONF_URL: URL, CONF_API_KEY: "key"})
    entry.add_to_hass(hass)
    assert await hass.config_entries.async_setup(entry.entry_id)
    await hass.async_block_till_done()
    return entry


async def test_config_flow(hass: HomeAssistant, aioclient_mock: AiohttpClientMocker) -> None:
    aioclient_mock.get(STATUS_URL, status=401)
    result = await hass.config_entries.flow.async_init(
        DOMAIN, context={"source": config_entries.SOURCE_USER}
    )
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {CONF_URL: f"{URL}/", CONF_API_KEY: "bad"}
    )
    assert result["errors"] == {"base": "invalid_auth"}

    aioclient_mock.clear_requests()
    aioclient_mock.get(STATUS_URL, json=STATUS)
    result = await hass.config_entries.flow.async_configure(
        result["flow_id"], {CONF_URL: f"{URL}/", CONF_API_KEY: " key "}
    )
    assert result["type"] is FlowResultType.CREATE_ENTRY
    assert result["data"] == {CONF_URL: URL, CONF_API_KEY: "key"}
    assert aioclient_mock.mock_calls[-1][3]["X-Api-Key"] == "key"


async def test_sensors_report_outage(
    hass: HomeAssistant, aioclient_mock: AiohttpClientMocker
) -> None:
    aioclient_mock.get(STATUS_URL, json=STATUS)
    await setup_entry(hass)

    assert hass.states.get("sensor.aurral_health").state == "ok"
    assert hass.states.get("sensor.aurral_health").attributes["library_folder_check"] == "ok"
    assert hass.states.get("binary_sensor.aurral_online").state == STATE_ON
    assert hass.states.get("sensor.aurral_artists").state == "12"
    assert hass.states.get("sensor.aurral_albums").state == "34"
    assert hass.states.get("sensor.aurral_songs").state == "567"
    assert hass.states.get("sensor.aurral_up_since").state == "2026-12-03T10:00:00+00:00"

    aioclient_mock.clear_requests()
    aioclient_mock.get(STATUS_URL, exc=aiohttp.ClientConnectionError("refused"))
    async_fire_time_changed(hass, dt_util.utcnow() + timedelta(minutes=2))
    await hass.async_block_till_done()

    assert hass.states.get("sensor.aurral_health").state == "unreachable"
    assert hass.states.get("binary_sensor.aurral_online").state == STATE_OFF
    assert hass.states.get("sensor.aurral_songs").state == STATE_UNAVAILABLE
    assert hass.states.get("sensor.aurral_up_since").state == "2026-12-03T10:00:00+00:00"

    aioclient_mock.clear_requests()
    aioclient_mock.get(
        STATUS_URL, json={**STATUS, "status": "degraded", "checks": {"libraryFolder": "fail"}}
    )
    async_fire_time_changed(hass, dt_util.utcnow() + timedelta(minutes=4))
    await hass.async_block_till_done()

    assert hass.states.get("sensor.aurral_health").state == "degraded"
    assert hass.states.get("binary_sensor.aurral_online").state == STATE_ON


async def test_rejected_key_starts_reauth(
    hass: HomeAssistant, aioclient_mock: AiohttpClientMocker
) -> None:
    aioclient_mock.get(STATUS_URL, status=401)
    entry = MockConfigEntry(domain=DOMAIN, data={CONF_URL: URL, CONF_API_KEY: "old"})
    entry.add_to_hass(hass)
    await hass.config_entries.async_setup(entry.entry_id)
    await hass.async_block_till_done()

    flows = hass.config_entries.flow.async_progress()
    assert [flow["context"]["source"] for flow in flows] == ["reauth"]
