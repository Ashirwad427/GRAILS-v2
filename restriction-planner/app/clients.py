from typing import Any
import httpx

from app.cache import RedisCache
from app.config import (
    DPS_CACHE_TTL_SECONDS,
    DPS_SERVICE_URL,
    ETHICAL_GUARD_URL,
    HTTP_TIMEOUT_SECONDS,
    KYU_CACHE_TTL_SECONDS,
    KYU_SERVICE_URL,
)


class ServiceClients:
    def __init__(self, cache: RedisCache):
        self._cache = cache
        self._http = httpx.AsyncClient(timeout=HTTP_TIMEOUT_SECONDS)

    async def close(self) -> None:
        await self._http.aclose()

    async def get_kyu_score(self, user_id: str) -> tuple[dict[str, Any], bool]:
        key = self._cache.kyu_key(user_id)
        cached = await self._cache.get_json(key)
        if cached is not None:
            return cached, True

        resp = await self._http.get(f"{KYU_SERVICE_URL}/kyu/{user_id}")
        resp.raise_for_status()
        data = resp.json()
        await self._cache.set_json(key, data, KYU_CACHE_TTL_SECONDS)
        return data, False

    async def get_dps_profile(self, dps_payload: dict[str, Any]) -> tuple[dict[str, Any], bool]:
        key = self._cache.dps_key(dps_payload)
        cached = await self._cache.get_json(key)
        if cached is not None:
            return cached, True

        resp = await self._http.post(
            f"{DPS_SERVICE_URL}/data-protection-profile/jev-with-fallback",
            json=dps_payload,
        )
        resp.raise_for_status()
        data = resp.json()
        await self._cache.set_json(key, data, DPS_CACHE_TTL_SECONDS)
        return data, False

    async def execute_ethical_guard(self, payload: dict[str, Any]) -> dict[str, Any]:
        resp = await self._http.post(
            f"{ETHICAL_GUARD_URL}/execute",
            json=payload,
        )
        resp.raise_for_status()
        return resp.json()
