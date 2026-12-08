import os

from typesafe_sdk import Choice, TypeSafeClient

from app.config import TOP_K


class JevClassifier:
    def __init__(self) -> None:
        self.api_key = os.getenv("TYPESAFE_API_KEY")
        self.model = os.getenv("JEV_MODEL", "jev-latest")

        if not self.api_key:
            raise RuntimeError(
                "TYPESAFE_API_KEY is not set. Add a TypeSafe API key to .env."
            )

    def classify(self, request, retrieved_docs: list[dict]) -> dict:
        evidence = [
            {
                "document": doc["document"],
                "chunk_id": doc["chunk_id"],
                "score": doc["score"],
                "text": doc["text"],
            }
            for doc in retrieved_docs[:TOP_K]
        ]

        state = {
            "request": request.model_dump(),
            "retrieved_legal_evidence": evidence,
        }

        with TypeSafeClient(api_key=self.api_key, model=self.model) as client:
            response = client.system_one(
                state=state,
                questions={
                    "protection_level": Choice(
                        instructions=(
                            "Classify the requested data's required protection "
                            "level using only the request metadata and retrieved "
                            "legal evidence."
                        ),
                        criteria={
                            "low": None,
                            "moderate": None,
                            "high": None,
                        },
                    )
                },
            )

        answer = response.choices["protection_level"]
        return {
            "protection_level": answer.choice,
            "probabilities": answer.probabilities,
            "confidence": answer.confidence,
            "model": response.model,
        }