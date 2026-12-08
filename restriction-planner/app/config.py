import os

KYU_SERVICE_URL = os.getenv("KYU_SERVICE_URL", "http://kyu-service:8001")
DPS_SERVICE_URL = os.getenv("DPS_SERVICE_URL", "http://dps-service:8002")
ETHICAL_GUARD_URL = os.getenv("ETHICAL_GUARD_URL", "http://ethical-guard:8003")
REDIS_URL = os.getenv("REDIS_URL", "redis://redis:6379/0")

KYU_CACHE_TTL_SECONDS = int(os.getenv("KYU_CACHE_TTL_SECONDS", "300"))
DPS_CACHE_TTL_SECONDS = int(os.getenv("DPS_CACHE_TTL_SECONDS", "3600"))
HTTP_TIMEOUT_SECONDS = float(os.getenv("HTTP_TIMEOUT_SECONDS", "30.0"))
