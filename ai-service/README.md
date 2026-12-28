# FlowGuard AI Anomaly Detection Service

Advisory-only anomaly detection microservice built with **Python**, **FastAPI**, and **Scikit-learn**.

## Safety & Governance Contract

- **No Real Financial/PII Data:** Trained strictly on deterministic synthetic telemetry datasets.
- **Advisory Observability Only:** Every response includes `advisory_only: true` and `decision_authority: "OBSERVABILITY_ONLY_DO_NOT_MUTATE_PAYMENT_STATUS"`. AI signals are never permitted to declare whether a payment succeeded or failed—authoritative transaction status transitions live exclusively inside the Spring Boot state machine and verified provider reconciliation logic.

## Running Locally

```bash
cd ai-service
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

## Running Tests

```bash
cd ai-service
source .venv/bin/activate
pytest -v
```

## REST Endpoints

- `GET /health` — Service liveness & model readiness
- `GET /api/v1/model/info` — Features, synthetic holdout evaluation metrics (Precision, Recall, F1, ROC-AUC, PR-AUC), baseline stats, and explicit model limitations
- `POST /api/v1/anomalies/analyze-transaction` — Score a single transaction and return calibrated score `[0.0, 1.0]` + per-feature explanations
- `POST /api/v1/anomalies/analyze-provider` — Detect abnormal provider failure patterns and latency degradations
- `POST /api/v1/anomalies/analyze-batch` — Score up to 200 transactions in one request
