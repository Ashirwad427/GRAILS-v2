import asyncio
from contextlib import asynccontextmanager
from time import perf_counter

import httpx
from fastapi import FastAPI, HTTPException

from app.cache import RedisCache
from app.clients import ServiceClients
from app.models import (
    AuditTrace,
    CacheStatus,
    PlannerQueryRequest,
    PlannerQueryResponse,
)
from app.policy_matrix import (
    build_ethical_guard_spec,
    lookup_techniques,
    normalize_kyu_tier,
    normalize_sensitivity,
)

cache = RedisCache()
clients: ServiceClients | None = None


@asynccontextmanager
async def lifespan(app: FastAPI):
    global clients
    await cache.connect()
    clients = ServiceClients(cache)
    yield
    await clients.close()
    await cache.close()


app = FastAPI(
    title="GRAILS Restriction Planner",
    version="1.0.0",
    description="Central Ethical Rails proxy orchestrating KYU, DPS, Redis caching, and Ethical Guard.",
    lifespan=lifespan,
)


@app.get("/health")
async def health():
    return {
        "status": "ok",
        "service": "restriction-planner",
        "redis_connected": await cache.ping(),
    }


@app.post("/query", response_model=PlannerQueryResponse)
async def execute_governed_query(request: PlannerQueryRequest):
    started = perf_counter()
    assert clients is not None

    dps_payload = {
        "user": request.user.model_dump(),
        "data_request": request.data_request.model_dump(),
        "context": request.context.model_dump(),
        "metadata": request.metadata.model_dump(),
    }

    # 1. Parallel scoring (with Redis cache-aside)
    try:
        (kyu_data, kyu_hit), (dps_data, dps_hit) = await asyncio.gather(
            clients.get_kyu_score(request.user.user_id),
            clients.get_dps_profile(dps_payload),
        )
    except httpx.HTTPStatusError as exc:
        raise HTTPException(
            status_code=exc.response.status_code,
            detail=f"Upstream scoring error ({exc.request.url}): {exc.response.text}",
        ) from exc
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Scoring plane error: {exc}") from exc

    # 2. Policy matrix lookup
    kyu_tier = normalize_kyu_tier(kyu_data["trust_category"])
    raw_protection_level = dps_data["data_protection_profile"]["protection_level"]
    sensitivity = normalize_sensitivity(raw_protection_level)
    techniques = lookup_techniques(request.data_level, sensitivity, kyu_tier)

    # 3. Build Ethical Guard spec & execute
    guard_payload = build_ethical_guard_spec(request.sql, techniques, kyu_tier)
    try:
        guard_result = await clients.execute_ethical_guard(guard_payload)
    except httpx.HTTPStatusError as exc:
        raise HTTPException(
            status_code=exc.response.status_code,
            detail=f"Ethical Guard error: {exc.response.text}",
        ) from exc
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"Execution plane error: {exc}") from exc

    elapsed_ms = round((perf_counter() - started) * 1000, 2)

    return PlannerQueryResponse(
        result_rows=guard_result.get("resultRows", []),
        audit=AuditTrace(
            kyu_trust_category=kyu_data["trust_category"],
            kyu_risk_score=kyu_data["risk_score"],
            kyu_flagged=kyu_data["flagged"],
            dps_protection_level=raw_protection_level,
            dps_selected_model=dps_data.get("selected_model", "unknown"),
            dps_fallback_used=dps_data.get("fallback_used", False),
            data_level=request.data_level,
            selected_techniques=techniques,
            applied_spec=guard_payload,
            rewritten_sql=guard_result.get("rewrittenSql"),
            cache=CacheStatus(kyu_cache_hit=kyu_hit, dps_cache_hit=dps_hit),
            total_duration_ms=elapsed_ms,
        ),
    )
