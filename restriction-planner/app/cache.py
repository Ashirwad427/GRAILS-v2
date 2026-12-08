import hashlib
import json
import logging
from typing import Any

import redis.asyncio as redis

from app.config import REDIS_URL

logger = logging.getLogger(__name__)


class RedisCache:
    """Async Redis cache-aside wrapper with fail-open behavior."""

    def __init__(self, url: str = REDIS_URL):
        self._url = url
        self._client: redis.Redis | None = None

    async def connect(self) -> None:
        try:
            self._client = redis.from_url(
                self._url,
                encoding="utf-8",
                decode_responses=True,
                socket_connect_timeout=2,
                socket_timeout=2,
            )
            await self._client.ping()
            logger.info("Connected to Redis at %s", self._url)
        except Exception as exc:
            logger.warning("Redis unavailable at startup (%s); running fail-open.", exc)
            self._client = None

    async def close(self) -> None:
        if self._client is not None:
            await self._client.aclose()
            self._client = None

    async def ping(self) -> bool:
        if self._client is None:
            return False
        try:
            return bool(await self._client.ping())
        except Exception:
            return False

    async def get_json(self, key: str) -> dict[str, Any] | None:
        if self._client is None:
            return None
        try:
            raw = await self._client.get(key)
            return json.loads(raw) if raw is not None else None
        except Exception as exc:
            logger.warning("Redis GET failed for key '%s': %s", key, exc)
            return None

    async def set_json(self, key: str, value: dict[str, Any], ttl_seconds: int) -> None:
        if self._client is None:
            return
        try:
            await self._client.setex(key, ttl_seconds, json.dumps(value))
        except Exception as exc:
            logger.warning("Redis SETEX failed for key '%s': %s", key, exc)

    @staticmethod
    def kyu_key(user_id: str) -> str:
        return f"kyu:{user_id}"

    @staticmethod
    def dps_key(dps_payload: dict[str, Any]) -> str:
        canonical = json.dumps(dps_payload, sort_keys=True, separators=(",", ":"))
        digest = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
        return f"dps:{digest}"
