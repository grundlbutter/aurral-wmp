"""Constants for the Aurral integration."""

from datetime import timedelta

DOMAIN = "aurral"
SCAN_INTERVAL = timedelta(seconds=60)
STATUS_PATH = "/api/health/status"

HEALTH_OK = "ok"
HEALTH_DEGRADED = "degraded"
HEALTH_UNREACHABLE = "unreachable"
