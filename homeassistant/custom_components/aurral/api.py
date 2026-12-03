"""Small client for Aurral's status endpoint."""

from __future__ import annotations

from typing import Any

import aiohttp

from .const import STATUS_PATH


class AurralAuthError(Exception):
    """The API key was rejected."""


class AurralConnectionError(Exception):
    """Aurral could not be reached or answered with an error."""


async def fetch_status(session: aiohttp.ClientSession, url: str, api_key: str) -> dict[str, Any]:
    """Return Aurral's status summary."""
    try:
        async with session.get(
            f"{url.rstrip('/')}{STATUS_PATH}",
            headers={"X-Api-Key": api_key, "Accept": "application/json"},
            timeout=aiohttp.ClientTimeout(total=15),
            allow_redirects=False,
        ) as response:
            if response.status in (401, 403):
                raise AurralAuthError
            if response.status != 200:
                raise AurralConnectionError(f"HTTP {response.status}")
            return await response.json()
    except (aiohttp.ClientError, TimeoutError, ValueError) as err:
        raise AurralConnectionError(str(err) or type(err).__name__) from err
