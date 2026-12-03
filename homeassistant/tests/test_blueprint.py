"""Runs the alert blueprint against a registered Companion app phone."""

from datetime import timedelta
from pathlib import Path
import shutil

from homeassistant.core import HomeAssistant
from homeassistant.helpers import device_registry as dr
from homeassistant.setup import async_setup_component
from homeassistant.util import dt as dt_util
from pytest_homeassistant_custom_component.common import MockConfigEntry, async_fire_time_changed
from pytest_homeassistant_custom_component.test_util.aiohttp import AiohttpClientMocker

BLUEPRINT = Path(__file__).parents[1] / "blueprints/automation/aurral/aurral_alerts.yaml"
PUSH_URL = "https://mobile-push.home-assistant.dev/push"
HEALTH = "sensor.aurral_health"
UP_SINCE = "sensor.aurral_up_since"


async def setup(hass: HomeAssistant, aioclient_mock: AiohttpClientMocker) -> None:
    target = Path(hass.config.path("blueprints/automation/aurral"))
    target.mkdir(parents=True, exist_ok=True)
    shutil.copy(BLUEPRINT, target / BLUEPRINT.name)
    aioclient_mock.post(PUSH_URL, json={"rateLimits": {"successful": 1, "maximum": 150}})

    await async_setup_component(hass, "persistent_notification", {})
    phone = MockConfigEntry(
        domain="mobile_app",
        data={
            "app_data": {"push_token": "token", "push_url": PUSH_URL},
            "app_id": "io.homeassistant.companion.android",
            "app_name": "Home Assistant",
            "app_version": "2026.12",
            "device_id": "pixel",
            "device_name": "Pixel 11",
            "manufacturer": "Google",
            "model": "Pixel 11",
            "os_name": "Android",
            "os_version": "17",
            "supports_encryption": False,
            "secret": None,
            "webhook_id": "pixel-webhook",
            "user_id": None,
        },
    )
    phone.add_to_hass(hass)
    assert await hass.config_entries.async_setup(phone.entry_id)
    await hass.async_block_till_done()
    [device] = dr.async_entries_for_config_entry(dr.async_get(hass), phone.entry_id)

    hass.states.async_set(HEALTH, "ok", {"library_folder_check": "ok", "database_check": "ok"})
    hass.states.async_set(UP_SINCE, "2026-12-03T10:00:00+00:00")
    assert await async_setup_component(
        hass,
        "automation",
        {
            "automation": {
                "use_blueprint": {
                    "path": "aurral/aurral_alerts.yaml",
                    "input": {
                        "health_sensor": HEALTH,
                        "up_since_sensor": UP_SINCE,
                        "phone": device.id,
                        "grace_minutes": 5,
                    },
                }
            }
        },
    )
    await hass.async_block_till_done()


def pushes(aioclient_mock: AiohttpClientMocker) -> list[tuple[str, str]]:
    return [
        (call[2]["title"], call[2]["message"])
        for call in aioclient_mock.mock_calls
        if str(call[1]) == PUSH_URL
    ]


async def advance(hass: HomeAssistant, minutes: int) -> None:
    async_fire_time_changed(hass, dt_util.utcnow() + timedelta(minutes=minutes))
    await hass.async_block_till_done()


async def test_alerts(hass: HomeAssistant, aioclient_mock: AiohttpClientMocker, freezer) -> None:
    await setup(hass, aioclient_mock)

    hass.states.async_set(HEALTH, "unreachable", {"error": "refused"})
    await hass.async_block_till_done()
    freezer.tick(timedelta(minutes=2))
    await advance(hass, 0)
    assert pushes(aioclient_mock) == []
    freezer.tick(timedelta(minutes=4))
    await advance(hass, 0)
    assert pushes(aioclient_mock) == [
        ("Aurral is down", "Aurral hasn’t answered for 5 minutes.")
    ]

    hass.states.async_set(HEALTH, "ok", {"library_folder_check": "ok", "database_check": "ok"})
    await hass.async_block_till_done()
    assert pushes(aioclient_mock)[-1] == ("Aurral is back", "All checks pass again.")

    hass.states.async_set(HEALTH, "degraded", {"library_folder_check": "fail"})
    await hass.async_block_till_done()
    freezer.tick(timedelta(minutes=6))
    await advance(hass, 0)
    assert pushes(aioclient_mock)[-1] == (
        "Aurral needs attention",
        "The Library folder can’t be read or written (is the media share mounted?).",
    )

    hass.states.async_set(UP_SINCE, "2026-12-03T12:34:00+00:00")
    await hass.async_block_till_done()
    assert pushes(aioclient_mock)[-1][0] == "Aurral restarted"


async def test_short_blips_stay_quiet(
    hass: HomeAssistant, aioclient_mock: AiohttpClientMocker, freezer
) -> None:
    await setup(hass, aioclient_mock)

    hass.states.async_set(HEALTH, "unreachable")
    await hass.async_block_till_done()
    freezer.tick(timedelta(minutes=1))
    hass.states.async_set(HEALTH, "ok")
    await hass.async_block_till_done()
    hass.states.async_set(UP_SINCE, "unavailable")
    await hass.async_block_till_done()
    hass.states.async_set(UP_SINCE, "2026-12-03T12:34:00+00:00")
    await hass.async_block_till_done()
    await advance(hass, 10)

    assert pushes(aioclient_mock) == []
