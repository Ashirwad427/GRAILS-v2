import os
from time import perf_counter

from fastapi import FastAPI, HTTPException

from app.models import (
    DataProtectionProfile,
    GrailsDPSRequest,
    GrailsDPSResponse,
    BenchmarkResponse,
    JevClassification,
    JevFallbackResponse,
    JevProfileResponse,
    LatencyComparison,
    ModelBenchmark,
    RetrievedEvidence,
)
from app.jev import JevClassifier
from app.config import JEV_CONFIDENCE_THRESHOLD
from app.prompts import build_llm_prompt, build_retrieval_query
from app.rag import DataProtectionRAG


app = FastAPI(
    title="GRAILS Data Protection Service - RAG Prototype",
    version="1.0.0",
    description=(
        "RAG-enhanced Data Protection Service following the "
        "GRAILS framework interface."
    ),
)

rag_service = DataProtectionRAG()


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post(
    "/data-protection-profile",
    response_model=GrailsDPSResponse,
)
def create_data_protection_profile(
    request: GrailsDPSRequest,
):
    try:
        profile_dict, retrieved_docs = rag_service.generate_profile(
            request
        )
        # Verify due to unpredictable nature of LLMs even after structured prompting
        profile = DataProtectionProfile.model_validate(
            profile_dict
        )

        evidence = [
            RetrievedEvidence.model_validate(doc)
            for doc in retrieved_docs
        ]

        return GrailsDPSResponse(
            data_protection_profile=profile,
            retrieved_evidence=evidence,
        )

    except Exception as exc:
        raise HTTPException(
            status_code=500,
            detail=str(exc),
        ) from exc


@app.post("/data-protection-profile/jev", response_model=JevProfileResponse)
def create_jev_data_protection_profile(request: GrailsDPSRequest):
    started = perf_counter()

    try:
        retrieved_docs = rag_service.retriever.search(
            build_retrieval_query(request)
        )
        if not retrieved_docs:
            raise RuntimeError(
                "No legal evidence was retrieved from the vector index."
            )

        classification = JevClassifier().classify(request, retrieved_docs)
        return JevProfileResponse(
            protection_level=JevClassification.model_validate(classification),
            retrieved_evidence=[
                RetrievedEvidence.model_validate(doc)
                for doc in retrieved_docs
            ],
            latency_ms=round((perf_counter() - started) * 1000, 2),
        )
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@app.post(
    "/data-protection-profile/jev-with-fallback",
    response_model=JevFallbackResponse,
)
def create_jev_profile_with_fallback(request: GrailsDPSRequest):
    started = perf_counter()

    try:
        retrieved_docs = rag_service.retriever.search(
            build_retrieval_query(request)
        )
        if not retrieved_docs:
            raise RuntimeError(
                "No legal evidence was retrieved from the vector index."
            )

        jev_result = JevClassifier().classify(request, retrieved_docs)
        fallback_used = (
            jev_result["confidence"] < JEV_CONFIDENCE_THRESHOLD
        )

        if fallback_used:
            profile_dict = rag_service.llm.generate_profile(
                build_llm_prompt(request, retrieved_docs)
            )
            selected_model = "llm"
        else:
            profile_dict = {
                "protection_level": jev_result["protection_level"],
                "applicable_regulations": [],
                "requirements": [],
                "regulatory_references": [],
                "reasoning_summary": (
                    "Accepted Jev typed decision above the configured "
                    "confidence threshold."
                ),
            }
            selected_model = "jev"

        return JevFallbackResponse(
            selected_model=selected_model,
            fallback_used=fallback_used,
            confidence_threshold=JEV_CONFIDENCE_THRESHOLD,
            jev_confidence=jev_result["confidence"],
            data_protection_profile=DataProtectionProfile.model_validate(
                profile_dict
            ),
            retrieved_evidence=[
                RetrievedEvidence.model_validate(doc)
                for doc in retrieved_docs
            ],
            latency_ms=round((perf_counter() - started) * 1000, 2),
        )
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc


@app.post("/benchmark", response_model=BenchmarkResponse)
def benchmark_models(request: GrailsDPSRequest):
    try:
        retrieval_started = perf_counter()
        retrieved_docs = rag_service.retriever.search(
            build_retrieval_query(request)
        )
        retrieval_ms = (perf_counter() - retrieval_started) * 1000

        jev_started = perf_counter()
        jev_result = JevClassifier().classify(request, retrieved_docs)
        jev_ms = (perf_counter() - jev_started) * 1000

        llm_started = perf_counter()
        llm_result = rag_service.llm.generate_profile(
            build_llm_prompt(request, retrieved_docs)
        )
        llm_ms = (perf_counter() - llm_started) * 1000

        jev_total_ms = retrieval_ms + jev_ms
        llm_total_ms = retrieval_ms + llm_ms
        faster_by = "Jev" if jev_total_ms < llm_total_ms else "LLM"
        speedup = max(jev_total_ms, llm_total_ms) / min(
            jev_total_ms, llm_total_ms
        )

        comparison = LatencyComparison(
            retrieval_ms=round(retrieval_ms, 2),
            jev=ModelBenchmark(
                model=jev_result["model"],
                protection_level=jev_result["protection_level"],
                confidence=jev_result["confidence"],
                inference_ms=round(jev_ms, 2),
                total_ms=round(jev_total_ms, 2),
                reasoning_summary=(
                    "Typed Jev decision based on the retrieved legal chunks; "
                    "Jev does not generate free-form reasoning."
                ),
                reasoning_chunks=[
                    RetrievedEvidence.model_validate(doc)
                    for doc in retrieved_docs
                ],
            ),
            llm=ModelBenchmark(
                model=os.getenv(
                    "HF_MODEL", "configured Hugging Face model"
                ),
                protection_level=llm_result["protection_level"],
                inference_ms=round(llm_ms, 2),
                total_ms=round(llm_total_ms, 2),
                reasoning_summary=llm_result["reasoning_summary"],
                reasoning_chunks=[
                    RetrievedEvidence.model_validate(doc)
                    for doc in retrieved_docs
                ],
            ),
            faster_by=faster_by,
            speedup=round(speedup, 2),
        )

        return BenchmarkResponse(
            comparison=comparison,
            retrieved_evidence=[
                RetrievedEvidence.model_validate(doc)
                for doc in retrieved_docs
            ],
        )
    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc
