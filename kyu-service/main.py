import json
import os
from contextlib import asynccontextmanager
from typing import Literal

import joblib
import numpy as np
import pandas as pd
import torch
import torch.nn as nn
from fastapi import FastAPI, HTTPException, status
from pydantic import BaseModel

HIGH_TRUST_MAX_BEHAVIORAL_RISK = 0.90
LOW_TRUST_MIN_BEHAVIORAL_RISK = 0.99

# 1. PyTorch Model Definition (matches trained notebook architecture)
class Autoencoder(nn.Module):

  def __init__(self, d: int, bottleneck: int = 4):
    super().__init__()
    self.encoder = nn.Sequential(
        nn.Linear(d, 16),
        nn.ReLU(),
        nn.Linear(16, 8),
        nn.ReLU(),
        nn.Linear(8, bottleneck),
    )
    self.decoder = nn.Sequential(
        nn.Linear(bottleneck, 8),
        nn.ReLU(),
        nn.Linear(8, 16),
        nn.ReLU(),
        nn.Linear(16, d),
    )

  def forward(self, x: torch.Tensor) -> torch.Tensor:
    return self.decoder(self.encoder(x))


# 2. Global State & Lifespan Management
ARTIFACTS_DIR = os.getenv("ARTIFACTS_DIR", "./artifacts")
ml_models = {}


@asynccontextmanager
async def lifespan(app: FastAPI):
  # Load configuration
  with open(os.path.join(ARTIFACTS_DIR, "config.json")) as f:
    config = json.load(f)

  # Load preprocessing transformers
  preproc = joblib.load(os.path.join(ARTIFACTS_DIR, "preprocessing.joblib"))

  # Load calibration distribution
  calibration = np.load(
      os.path.join(ARTIFACTS_DIR, "user_risk_calibration.npy")
  )

  # Load PyTorch Autoencoder
  checkpoint = torch.load(
      os.path.join(ARTIFACTS_DIR, "autoencoder.pt"),
      map_location="cpu",
      weights_only=True,
  )
  model = Autoencoder(
      d=checkpoint["input_dim"], bottleneck=checkpoint["bottleneck_dim"]
  )
  model.load_state_dict(checkpoint["model_state_dict"])
  model.eval()

  # Load feature repository (In production, replace with a fast DB/Redis query)
  feature_store = pd.read_parquet(
      os.path.join(ARTIFACTS_DIR, "features_user_day.parquet")
  )
  feature_store["user"] = feature_store["user"].astype(str)

  # Store in app state
  ml_models["model"] = model
  ml_models["imputer"] = preproc["imputer"]
  ml_models["scaler"] = preproc["scaler"]
  ml_models["feature_cols"] = config["feature_cols"]
  ml_models["calibration"] = calibration
  ml_models["top_k"] = config.get("top_k_days", 5)
  ml_models["threshold"] = config.get("user_risk_threshold", 0.0)
  ml_models["feature_store"] = feature_store

  yield
  ml_models.clear()


app = FastAPI(title="KYU Behavioral Risk API", lifespan=lifespan)


# 3. Response Schemas
class KYUResponse(BaseModel):
  username: str
  risk_score: float
  trust_category: Literal["high", "medium", "low"]
  flagged: bool
  days_evaluated: int


def _classify_trust(behavioral_risk: float) -> Literal["high", "medium", "low"]:
  if behavioral_risk >= LOW_TRUST_MIN_BEHAVIORAL_RISK:
    return "low"
  if behavioral_risk >= HIGH_TRUST_MAX_BEHAVIORAL_RISK:
    return "medium"
  return "high"


# 4. Inference Endpoint
@app.get("/kyu/{username}", response_model=KYUResponse)
def get_user_kyu_score(username: str):
  feature_store = ml_models["feature_store"]
  feature_cols = ml_models["feature_cols"]

  # 1. Fetch user records from feature store
  user_records = feature_store[feature_store["user"] == username]
  if user_records.empty:
    raise HTTPException(
        status_code=status.HTTP_404_NOT_FOUND,
        detail=f"User '{username}' not found in activity feature records.",
    )

  # 2. Extract feature matrix
  X_raw = user_records[feature_cols].values.astype(np.float32)

  # 3. Apply median imputation, robust scaling, and outlier clipping
  X_trans = ml_models["imputer"].transform(X_raw)
  X_scaled = ml_models["scaler"].transform(X_trans)
  X_clipped = np.clip(X_scaled, -10.0, 10.0).astype(np.float32)

  # 4. Autoencoder inference
  with torch.no_grad():
    tensor_in = torch.from_numpy(X_clipped)
    reconstructed = ml_models["model"](tensor_in).numpy()

  # 5. Compute mean squared reconstruction error per day
  daily_errors = ((X_clipped - reconstructed) ** 2).mean(axis=1)

  # 6. Aggregate risk over top-K most anomalous days
  k = min(ml_models["top_k"], len(daily_errors))
  top_k_errors = np.partition(daily_errors, -k)[-k:]
  risk_score = float(np.mean(top_k_errors))

  # 7. Map to empirical CDF percentile risk [0.0, 1.0]
  calibration = ml_models["calibration"]
  percentile_idx = np.searchsorted(calibration, risk_score, side="right")
  behavioral_risk = float(
      np.clip(percentile_idx / max(len(calibration), 1), 0.0, 1.0)
  )

  # 8. Check flag against benign 99th-percentile threshold
  flagged = bool(risk_score >= ml_models["threshold"])
  trust_category = _classify_trust(behavioral_risk)

  return KYUResponse(
      username=username,
      risk_score=round(risk_score, 6),
      trust_category=trust_category,
      flagged=flagged,
      days_evaluated=len(daily_errors),
  )

@app.get("/health")
def health_check():
  if "model" not in ml_models or "feature_store" not in ml_models:
    raise HTTPException(
        status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
        detail="Models are still loading.",
    )
  return {"status": "ok", "service": "kyu"}