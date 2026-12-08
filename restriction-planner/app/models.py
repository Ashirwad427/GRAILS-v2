from typing import Any, Literal
from pydantic import BaseModel, Field


class UserContext(BaseModel):
    user_id: str
    user_type: str = "External"
    organization: str = "Unknown"


class DataRequestContext(BaseModel):
    data_item: str
    operation: str = "read"


class AccessContext(BaseModel):
    purpose: str
    jurisdiction: str
    domain: str


class DataMetadata(BaseModel):
    source: str
    ownership: str
    domain: str
    pii: bool = True
    data_type: str = "categorical"


class PlannerQueryRequest(BaseModel):
    sql: str = Field(..., description="Raw SQL query from the client application.")
    data_level: Literal["Cell", "Row", "Column", "Table"] = "Table"
    user: UserContext
    data_request: DataRequestContext
    context: AccessContext
    metadata: DataMetadata


class CacheStatus(BaseModel):
    kyu_cache_hit: bool
    dps_cache_hit: bool


class AuditTrace(BaseModel):
    kyu_trust_category: str
    kyu_risk_score: float
    kyu_flagged: bool
    dps_protection_level: str
    dps_selected_model: str
    dps_fallback_used: bool
    data_level: str
    selected_techniques: list[str]
    applied_spec: dict[str, Any]
    rewritten_sql: str | None = None
    cache: CacheStatus
    total_duration_ms: float


class PlannerQueryResponse(BaseModel):
    result_rows: list[dict[str, Any]]
    audit: AuditTrace
