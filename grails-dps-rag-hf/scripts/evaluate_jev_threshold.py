import argparse
import json
from pathlib import Path

from app.jev import JevClassifier
from app.models import GrailsDPSRequest
from app.prompts import build_retrieval_query
from app.retriever import LegalRetriever


DEFAULT_THRESHOLDS = [0.50, 0.60, 0.70, 0.75, 0.80, 0.85, 0.90, 0.95]
BASE_DIR = Path(__file__).resolve().parent.parent
FIXTURE_PATH = BASE_DIR / "data" / "evaluation" / "jev_ground_truth.json"


def evaluate_thresholds(results: list[dict], thresholds: list[float], target_accuracy: float) -> dict:
    evaluations = []

    for threshold in thresholds:
        accepted = [
            result for result in results
            if result["confidence"] >= threshold
        ]
        correct = sum(
            result["prediction"] == result["expected_protection_level"]
            for result in accepted
        )
        accepted_count = len(accepted)
        total_count = len(results)
        accuracy = correct / accepted_count if accepted_count else 0.0
        coverage = accepted_count / total_count if total_count else 0.0

        evaluations.append(
            {
                "threshold": threshold,
                "accepted": accepted_count,
                "fallbacks": total_count - accepted_count,
                "selective_accuracy": round(accuracy, 4),
                "coverage": round(coverage, 4),
            }
        )

    eligible = [
        evaluation for evaluation in evaluations
        if evaluation["selective_accuracy"] >= target_accuracy
    ]
    recommendation = (
        max(eligible, key=lambda evaluation: evaluation["coverage"])
        if eligible
        else None
    )

    return {
        "target_accuracy": target_accuracy,
        "thresholds": evaluations,
        "recommended_threshold": recommendation,
    }


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Evaluate Jev confidence thresholds against labeled cases."
    )
    parser.add_argument(
        "--fixture",
        type=Path,
        default=FIXTURE_PATH,
        help="Path to the labeled JSON fixture.",
    )
    parser.add_argument(
        "--target-accuracy",
        type=float,
        default=0.95,
        help="Minimum selective accuracy required for recommendation.",
    )
    parser.add_argument(
        "--output",
        type=Path,
        help="Optional path for a JSON report.",
    )
    args = parser.parse_args()

    cases = json.loads(args.fixture.read_text(encoding="utf-8"))
    retriever = LegalRetriever()
    jev = JevClassifier()
    results = []

    for case in cases:
        request = GrailsDPSRequest.model_validate(case["request"])
        retrieved_docs = retriever.search(build_retrieval_query(request))
        prediction = jev.classify(request, retrieved_docs)
        results.append(
            {
                "case_id": case["case_id"],
                "expected_protection_level": case["expected_protection_level"],
                "prediction": prediction["protection_level"],
                "confidence": prediction["confidence"],
                "probabilities": prediction["probabilities"],
                "correct": (
                    prediction["protection_level"]
                    == case["expected_protection_level"]
                ),
            }
        )

    report = {
        "fixture": str(args.fixture),
        "case_count": len(results),
        "jev_model": jev.model,
        "cases": results,
        "threshold_evaluation": evaluate_thresholds(
            results,
            DEFAULT_THRESHOLDS,
            args.target_accuracy,
        ),
    }

    print("threshold | selective_accuracy | coverage | fallbacks")
    for evaluation in report["threshold_evaluation"]["thresholds"]:
        print(
            f"{evaluation['threshold']:.2f}      | "
            f"{evaluation['selective_accuracy']:.2f}                | "
            f"{evaluation['coverage']:.2f}    | "
            f"{evaluation['fallbacks']}"
        )

    recommendation = report["threshold_evaluation"]["recommended_threshold"]
    if recommendation:
        print(
            "Recommended threshold: "
            f"{recommendation['threshold']:.2f} "
            f"({recommendation['selective_accuracy']:.2f} accuracy, "
            f"{recommendation['coverage']:.2f} coverage)"
        )
    else:
        print(
            "No tested threshold reached the target accuracy. "
            "Add labels or raise the target evaluation quality."
        )

    if args.output:
        args.output.write_text(json.dumps(report, indent=2), encoding="utf-8")
        print(f"Saved report to {args.output}")


if __name__ == "__main__":
    main()
