# Aurral for Home Assistant

A Home Assistant custom integration that polls Aurral once a minute, plus a blueprint that pushes alerts to a phone running the Companion app.

## What you get

On one **Aurral** device:

| Entity                        | What it shows                                                                                                          |
| ----------------------------- | ---------------------------------------------------------------------------------------------------------------------- |
| `sensor.aurral_health`        | `ok`, `degraded` (a check failed), or `unreachable` (Aurral didn't answer). Attributes name each check and its result. |
| `binary_sensor.aurral_online` | On while Aurral answers.                                                                                               |
| `sensor.aurral_up_since`      | When the Aurral server last started. Home Assistant shows it as uptime ("3 hours ago").                                |
| `sensor.aurral_artists`       | Artists with at least one playable song.                                                                               |
| `sensor.aurral_albums`        | Albums with at least one playable song.                                                                                |
| `sensor.aurral_songs`         | Playable songs.                                                                                                        |

Aurral's health checks are: the database answers, and the Library folder can be read and written. The second one catches a dropped network share.

The counts match what Aurral's Library shows, and Home Assistant keeps their history, so you can graph the Library growing.

## Install

1. In Aurral, open **Settings > Profile > API access** and copy your API key.
2. Copy `custom_components/aurral` from this folder into your Home Assistant config folder, so you have `/config/custom_components/aurral/manifest.json`. The Samba or SSH add-on both work.
3. Restart Home Assistant.
4. Go to **Settings > Devices & services > Add integration**, search for **Aurral**, and enter:
   - **Aurral URL**: the LAN address, such as `http://192.168.0.12:3001`. Don't use a public address behind a sign-in proxy like Authentik; Home Assistant can't sign in there.
   - **API key**: the key from step 1.

If you rotate the key later, Home Assistant asks for the new one under **Settings > Devices & services**.

## Phone alerts

1. Install the Home Assistant Companion app on the phone and sign in, so the phone appears as a device.
2. Copy `blueprints/automation/aurral/aurral_alerts.yaml` to `/config/blueprints/automation/aurral/` and reload automations, or import it from its GitHub URL under **Settings > Automations & scenes > Blueprints > Import blueprint**.
3. Create an automation from **Aurral alerts**, pick the Health and Up since sensors and the phone, and save.

You'll get:

- **Aurral is down** after it hasn't answered for the grace period (5 minutes by default).
- **Aurral needs attention** when a health check has failed for the grace period, with the check that failed.
- **Aurral restarted** when Aurral started again, whether or not it looked down first. Restarts you didn't make usually mean a crash. You can turn this off.
- **Aurral is back** once it is healthy again after an alert. You can turn this off.

Alerts use the tag `aurral-health`, so "back" replaces "down" on the phone instead of stacking up. On Android they post to an **Aurral alerts** notification channel, which you can tune in the phone's settings.

## The endpoint

The integration reads `GET /api/health/status` with an `X-Api-Key` header. Any signed-in user's key works. You can call it yourself:

```sh
curl -H "X-Api-Key: $KEY" http://192.168.0.12:3001/api/health/status
```

```json
{
  "status": "ok",
  "version": "1.2.3",
  "startedAt": "2026-12-03T10:00:00.000Z",
  "uptimeSeconds": 3600,
  "checks": { "database": "ok", "libraryFolder": "ok" },
  "library": { "artists": 120, "albums": 480, "tracks": 6100 }
}
```

## Development

```sh
uv venv -p 3.14 .venv && uv pip install -r requirements_test.txt
.venv/bin/pytest
```
