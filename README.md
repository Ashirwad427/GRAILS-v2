# GRAILS 2.0

A proof-of-concept modular, containerized data governance proxy that intercepts SQL queries, evaluates user behavioral risk and regulatory data sensitivity in parallel, and enforces $k$-anonymity and masking via Apache Calcite without modifying the client application or underlying database.

## Architecture


<p align="center">
  <img src="docs/High-level-arch-diagram.png" alt="Ethical Rails Architecture" width="800" />
</p>

The system is split into a **Scoring Plane**, an **Execution Plane**, and a central **Orchestrator**:

| Service | Port | Tech Stack | Role |
| :--- | :--- | :--- | :--- |
| `restriction-planner` | `8000` | Python / FastAPI | Central proxy (`POST /query`), Redis cache-aside, static policy matrix lookup |
| `kyu-service` | `8001` | Python / FastAPI / PyTorch | Know Your User (KYU) autoencoder anomaly scoring (`high` / `medium` / `low` trust) |
| `dps-service` | `8002` | Python / FastAPI / FAISS | Data Protection Service (RAG + TypeSafe Jev classifier with LLM fallback) |
| `ethical-guard` | `8003` | Java 17 / Javalin / Apache Calcite | Non-intrusive SQL query rewriting, generalization, masking, and $k$-anonymity |
| `redis` | `6379` | Redis 7 Alpine | Caches KYU (TTL 5m) and DPS (TTL 1h) decisions to reduce repeat query latency |

## Repository Structure

```text
.
├── docker-compose.yml          # Orchestrates all 5 containers on ethical-rails-net
├── restriction-planner/        # Central FastAPI proxy & policy matrix
├── kyu-service/                # PyTorch autoencoder behavioral risk service
├── grails-dps-rag-hf/          # FAISS RAG + Jev/LLM data protection service
├── queryRewriteAnonymize/      # Java/Apache Calcite query rewriting engine
└── test_data/                  # SQLite initialization script for local testing
```

## Prerequisites

* **Docker Desktop** (with WSL 2 enabled on Windows)
* **Python 3.10+** (only needed once to generate the local SQLite test database)
* **API Keys** for `dps-service`:
  * Hugging Face User Access Token (`HF_TOKEN`)
  * TypeSafe AI API Key (`TYPESAFE_API_KEY`)

## Quickstart & Replication

### 1. Clone the Repository
```powershell
git clone <your-repo-url>
cd GRAILS2
```

### 2. Configure Environment Variables
Copy the example environment file for `dps-service` and add your API keys:
```powershell
Copy-Item grails-dps-rag-hf\.env.example grails-dps-rag-hf\.env
```
Edit `grails-dps-rag-hf/.env` and set `HF_TOKEN` and `TYPESAFE_API_KEY`.

### 3. Generate the Local SQLite Test Database
```powershell
python test_data/init_sqlite.py
```
This creates `test_data/hospital.db` with a sample `patients` table mounted into `ethical-guard`.

### 4. Build and Start the Stack
```powershell
docker compose up --build -d
```

Wait ~20 seconds and verify all 5 services report `(healthy)`:
```powershell
docker compose ps
```

### 5. Verify End-to-End Execution
Send a governed query through `restriction-planner`:
```powershell
curl.exe -X POST http://localhost:8000/query `
  -H "Content-Type: application/json" `
  --data-binary "@restriction-planner/sample_query.json"
```
* **First call (Cache MISS):** Scores the user via `kyu-service` and `dps-service`, looks up the policy matrix, rewrites the SQL in `ethical-guard`, and returns anonymized rows + an `audit` trace.
* **Second call (Cache HIT):** Re-run the same command—`audit.cache.kyu_cache_hit` and `audit.cache.dps_cache_hit` will flip to `true` and latency will drop significantly.

## Stopping the Stack
```powershell
docker compose down
```