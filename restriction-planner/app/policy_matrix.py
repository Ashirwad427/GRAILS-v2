from typing import Any

# Static lookup table: (data_level, sensitivity, kyu_tier) -> list of techniques
POLICY_MATRIX: dict[tuple[str, str, str], list[str]] = {
    # Cell
    ("Cell", "High", "Low"): ["Cell Suppression", "Differential Privacy Column", "Full Masking"],
    ("Cell", "High", "Moderate"): ["Top/Bottom Coding", "Microaggregation", "Partial Masking"],
    ("Cell", "High", "High"): ["Noise Injection"],
    ("Cell", "Moderate", "Low"): ["Microaggregation"],
    ("Cell", "Moderate", "Moderate"): ["Generalization", "Partial Masking"],
    ("Cell", "Moderate", "High"): ["No Transformation"],
    ("Cell", "Low", "Low"): ["Noise Injection"],
    ("Cell", "Low", "Moderate"): ["No Transformation"],
    ("Cell", "Low", "High"): ["No Transformation"],
    # Row
    ("Row", "High", "Low"): ["Full Masking"],
    ("Row", "High", "Moderate"): ["Microaggregation", "Partial Masking"],
    ("Row", "High", "High"): ["Microaggregation"],
    ("Row", "Moderate", "Low"): ["Generalization"],
    ("Row", "Moderate", "Moderate"): ["Microaggregation", "Partial Masking"],
    ("Row", "Moderate", "High"): ["No Transformation"],
    ("Row", "Low", "Low"): ["Microaggregation"],
    ("Row", "Low", "Moderate"): ["No Transformation"],
    ("Row", "Low", "High"): ["No Transformation"],
    # Column
    ("Column", "High", "Low"): ["Generalization", "Top/Bottom Coding", "Full Masking"],
    ("Column", "High", "Moderate"): ["Cell Suppression", "Partial Masking"],
    ("Column", "High", "High"): ["Noise Injection"],
    ("Column", "Moderate", "Low"): ["Binning"],
    ("Column", "Moderate", "Moderate"): ["Binning", "Partial Masking"],
    ("Column", "Moderate", "High"): ["No Transformation"],
    ("Column", "Low", "Low"): ["Generalization"],
    ("Column", "Low", "Moderate"): ["No Transformation"],
    ("Column", "Low", "High"): ["No Transformation"],
    # Table
    ("Table", "High", "Low"): ["Cell Suppression", "Differential Privacy", "Full Masking"],
    ("Table", "High", "Moderate"): ["Microaggregation", "Partial Masking"],
    ("Table", "High", "High"): ["Microaggregation"],
    ("Table", "Moderate", "Low"): ["Generalization"],
    ("Table", "Moderate", "Moderate"): ["Microaggregation", "Partial Masking"],
    ("Table", "Moderate", "High"): ["No Transformation"],
    ("Table", "Low", "Low"): ["Generalization"],
    ("Table", "Low", "Moderate"): ["No Transformation"],
    ("Table", "Low", "High"): ["No Transformation"],
}


def normalize_kyu_tier(trust_category: str) -> str:
    mapping = {
        "low": "Low",
        "medium": "Moderate",
        "moderate": "Moderate",
        "high": "High",
    }
    return mapping.get(trust_category.strip().lower(), "Low")


def normalize_sensitivity(protection_level: str) -> str:
    val = protection_level.strip().lower()
    if "high" in val or "strict" in val or "critical" in val:
        return "High"
    if "mod" in val or "med" in val:
        return "Moderate"
    if "low" in val or "min" in val:
        return "Low"
    # Default conservatively to High if unrecognized
    return "High"


def lookup_techniques(data_level: str, sensitivity: str, kyu_tier: str) -> list[str]:
    return POLICY_MATRIX.get((data_level, sensitivity, kyu_tier), ["Full Masking"])


def build_ethical_guard_spec(sql: str, techniques: list[str], kyu_tier: str) -> dict[str, Any]:
    """Translate static-table techniques into an Ethical Guard /execute payload."""
    if techniques == ["No Transformation"]:
        return {
            "sql": sql,
            "k": 1,
            "maxSuppressionRatio": 1.0,
            "qiRules": [],
        }

    tech_set = set(techniques)
    sql_upper = sql.upper()
    qi_rules: list[dict[str, Any]] = []

    has_full_mask = bool(tech_set & {"Full Masking", "Cell Suppression"})
    has_partial_mask = "Partial Masking" in tech_set
    has_generalize = bool(
        tech_set & {"Generalization", "Binning", "Microaggregation", "Top/Bottom Coding", "Noise Injection", "Differential Privacy", "Differential Privacy Column"}
    )

    # Direct identifier suppression when Full Masking / Cell Suppression is required
    if has_full_mask and ("FULL_NAME" in sql_upper or "*" in sql_upper):
        qi_rules.append({
            "columnName": "FULL_NAME",
            "strategy": "SUPPRESS",
            "maskSuffix": "***",
        })

    # Numeric quasi-identifier generalization
    if (has_generalize or has_full_mask) and ("AGE" in sql_upper or "*" in sql_upper):
        qi_rules.append({
            "columnName": "AGE",
            "strategy": "RANGE_BUCKETS",
            "bounds": [35.0, 50.0],
            "labels": ["<35", "35-50", "50+"],
        })

    # String quasi-identifier masking
    if (has_partial_mask or has_full_mask) and ("ZIP_CODE" in sql_upper or "*" in sql_upper):
        if has_full_mask:
            qi_rules.append({
                "columnName": "ZIP_CODE",
                "strategy": "SUPPRESS",
                "maskSuffix": "******",
            })
        else:
            qi_rules.append({
                "columnName": "ZIP_CODE",
                "strategy": "PREFIX_MASK",
                "prefixLength": 3,
                "minPrefixLength": 1,
                "maskSuffix": "***",
            })

    # Stricter k for lower trust
    k_val = 3 if kyu_tier in ("Low", "Moderate") else 2
    max_supp = 0.25 if kyu_tier == "Low" else 0.20

    return {
        "sql": sql,
        "k": k_val,
        "maxSuppressionRatio": max_supp,
        "qiRules": qi_rules,
    }
