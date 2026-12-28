# FlowGuard — Intelligent Financial Transaction Reliability & Monitoring Platform

FlowGuard is a production-grade financial transaction reliability, recovery, reconciliation, and observability platform inspired by high-throughput UPI-style payment workflows. It combines a **Java 17 / Spring Boot 3.5 modular monolith**, **PostgreSQL 16 (Flyway V1–V8)**, **Apache Kafka (Transactional Outbox + Dead-Letter Topics)**, **Redis 7 (ephemeral telemetry caching & distributed recovery leases)**, a **Python FastAPI + Scikit-learn advisory anomaly detection service**, and a **React + TypeScript + Tailwind CSS operations console**.

> **Strict Simulation & Safety Guarantee:** FlowGuard integrates exclusively with **simulated payment providers** and **synthetic anomaly telemetry datasets**. It never connects to real banks, payment networks, or UPI rails, never processes real funds, and never allows AI models to independently determine whether a payment succeeded or failed.

---

## System Architecture

```mermaid
flowchart LR
    UI["React + TypeScript Console<br/>(Nginx :3000 / Vite :5173)"]
    API["Spring Boot Modular Monolith<br/>(Java 17 :8080)<br/>OpenAPI / Swagger UI"]
    PG[("PostgreSQL 16<br/>(Authoritative Source of Truth)<br/>Flyway V1–V8 + Outbox")]
    KAFKA["Apache Kafka 3.8 (KRaft)<br/>events · recovery · anomalies · .dlt"]
    REDIS[("Redis 7<br/>(Ephemeral TTL Cache &<br/>Temp Recovery Leases)")]
    AI["Python AI Service<br/>(FastAPI + Scikit-learn :8000)<br/>Advisory-Only IsolationForest"]
    SIM["Simulated Payment Provider SPI<br/>(SUCCESS · FAILURE · TIMEOUT · PENDING)"]

    UI -->|"HTTPS / REST + Idempotency-Key"| API
    API -->|"ACID Transactions + PESSIMISTIC_WRITE"| PG
    API -->|"Simulated Dispatch & Status Verify"| SIM
    API -->|"Transactional Outbox Relay (acks=all)"| KAFKA
    KAFKA -->|"Idempotent Consumer + DLT"| API
    API -->|"Read-Through Cache + SET NX PX Lease"| REDIS
    API -->|"Advisory Feature Scoring"| AI
```

### Transaction Lifecycle & Safe Timeout Verification

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> PROCESSING: Dispatch to Simulated Provider
    PROCESSING --> SUCCESS: Verified Provider SUCCESS
    PROCESSING --> FAILED: Verified Provider FAILURE
    PROCESSING --> PENDING: Provider PENDING
    PROCESSING --> RECONCILIATION_REQUIRED: Provider TIMEOUT (Never blindly retry!)
    PENDING --> SUCCESS: Provider Status Verification = SUCCESS
    PENDING --> FAILED: Provider Status Verification = FAILED
    PENDING --> RECONCILIATION_REQUIRED: Escalated / Mismatched
    RECONCILIATION_REQUIRED --> SUCCESS: Verified Settled / Reconciled
    RECONCILIATION_REQUIRED --> FAILED: Verified Failed (Safe to retry)
    FAILED --> PROCESSING: Controlled Exponential-Backoff Retry (<= maxRetries)
    FAILED --> RECONCILIATION_REQUIRED: Reconciliation Discrepancy Detected
    SUCCESS --> [*]: Terminal Settled State (Immutable)
```

For additional sequence, outbox/Kafka, and ER diagrams, see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

---

## Core Capabilities

| Pillar | Implementation Highlights |
| --- | --- |
| **Transaction Engine** | Strict finite-state machine (`CREATED`, `PROCESSING`, `SUCCESS`, `FAILED`, `PENDING`, `RECONCILIATION_REQUIRED`), UUIDs, `BigDecimal` (`NUMERIC(19,4)`), pagination & filtering |
| **Idempotency** | `Idempotency-Key` header + SHA-256 canonical payload hashing, `REQUIRES_NEW` reservations, safe replay (`Idempotency-Replayed: true`), `409 Conflict` on payload mismatch, concurrency safe |
| **Simulated Providers** | Clean `PaymentProvider` SPI (`SUCCESS`, `FAILURE`, `TIMEOUT`, `PENDING`, `TIMEOUT_THEN_SUCCESS`), full request/response persistence, simulated external ledger |
| **Failure Recovery** | Never blindly retries uncertain transactions — verifies provider status first; exponential backoff, circuit breaker (`CLOSED`/`OPEN`/`HALF_OPEN`), PostgreSQL `PESSIMISTIC_WRITE` + Redis temporary lease, Dead Letter Queue |
| **Reconciliation** | Compares internal PostgreSQL ledger against simulated provider ledger to detect missing records, amount/currency/status mismatches, flags `RECONCILIATION_REQUIRED`, and emits reports |
| **Event-Driven (Kafka + Redis)** | Atomic Transactional Outbox (`outbox_events`), ordered per-transaction partition keys, `processed_kafka_events` durable consumer deduplication, Dead-Letter Topics (`.dlt`), short-TTL Redis cache (`volatile-lru`) with PostgreSQL fallback |
| **AI Anomaly Detection** | Standalone FastAPI + Scikit-learn `IsolationForest` analyzing processing duration, retry count, failure frequency, and latency; returns calibrated `[0,1]` scores + feature z-score explanations (**advisory only**) |
| **Operations Console** | 9 connected React + TypeScript + Tailwind pages (Overview Dashboard, Transactions, Transaction Details, Payment Providers, Recovery Center, Reconciliation, Alerts & Anomalies, Audit Logs, Login) |

---

## Quick Start

### Option A — Full Stack via Docker Compose (Recommended)

```bash
cp .env.example .env
docker compose up --build -d
docker compose ps
```

Services once healthy:
- **Operations Console (React + Nginx):** http://localhost:3000
- **Backend REST API:** http://localhost:8080
- **Swagger UI (OpenAPI 3):** http://localhost:8080/swagger-ui.html
- **OpenAPI JSON Spec:** http://localhost:8080/v3/api-docs
- **AI Anomaly Service Docs:** http://localhost:8000/docs

### Option B — Local Development

1. **Start infrastructure (PostgreSQL, Kafka, Redis):**
   ```bash
   docker compose up -d postgres kafka kafka-init redis
   ```
2. **Start Python AI Anomaly Service:**
   ```bash
   cd ai-service
   python3 -m venv .venv && source .venv/bin/activate
   pip install -r requirements.txt
   uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
   ```
3. **Start Spring Boot Backend (Java 17 + Maven):**
   ```bash
   mvn -f backend/pom.xml spring-boot:run
   ```
4. **Start React Frontend (Node 20+):**
   ```bash
   cd frontend && npm install && npm run dev
   ```

---

## Environment Variables

All credentials and service coordinates are externalized (never hardcoded). Copy `.env.example` to `.env`:

| Variable | Default | Description |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `dev` | Active Spring profile (`dev`, `prod`, `postgres`) |
| `SERVER_PORT` | `8080` | Backend HTTP port |
| `DB_HOST`, `DB_PORT`, `DB_NAME` | `localhost`, `5432`, `flowguard` | PostgreSQL connection coordinates |
| `DB_USERNAME`, `DB_PASSWORD` | *(required)* | PostgreSQL credentials |
| `FLYWAY_ENABLED` / `JPA_DDL_AUTO` | `true` / `validate` | Flyway migrations (`V1`–`V8`) & Hibernate validation |
| `AUTH_ENFORCE_JWT` | `false` (`true` in `prod`) | Enforces Bearer JWT auth on `/api/v1/**` |
| `JWT_SECRET` | *(ephemeral in dev; required in prod)* | HS256 secret (minimum 32 bytes when set) |
| `BOOTSTRAP_ADMIN_ENABLED` | `true` (`dev`), `false` (`prod`) | Enables one-time env-driven initial `ADMIN` creation |
| `BOOTSTRAP_ADMIN_USERNAME`, `BOOTSTRAP_ADMIN_PASSWORD` | *(unset)* | Local dev initial `ADMIN` credentials (`password >= 8` chars; never hardcoded) |
| `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_FULL_NAME` | `admin@flowguard.local` | Initial `ADMIN` profile metadata |
| `KAFKA_ENABLED` / `KAFKA_BOOTSTRAP_SERVERS` | `false` / `localhost:9092` | Enables Kafka outbox relay & consumers |
| `KAFKA_OUTBOX_RELAY_ENABLED` | `false` | Enables background outbox polling scheduler |
| `REDIS_ENABLED` / `REDIS_HOST` / `REDIS_PORT` | `false` / `localhost` / `6379` | Enables Redis telemetry caching & recovery locks |
| `AI_SERVICE_ENABLED` / `AI_SERVICE_BASE_URL` | `true` / `http://localhost:8000` | Python FastAPI anomaly service integration |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173,http://localhost:3000` | Allowed frontend origins |

---

## Bootstrapping & Signing In as the Development ADMIN

Public self-registration (`POST /api/v1/auth/register` and the Login page) strictly assigns the `OPERATOR` role so unauthenticated users can never escalate to `ADMIN`. Privileged operations—such as registering/updating payment providers (`POST/PATCH /api/v1/providers`), resetting circuit breakers, resolving DLQ/reconciliation entries, and manual transaction overrides—require an `ADMIN` account.

To bootstrap your first local development `ADMIN` securely without hardcoding credentials:

1. Create a local gitignored `.env` file from `.env.example`:
   ```bash
   cp .env.example .env
   ```
2. Set your chosen local development `ADMIN` credentials in `.env` (password must be at least 8 characters):
   ```dotenv
   BOOTSTRAP_ADMIN_ENABLED=true
   BOOTSTRAP_ADMIN_USERNAME=flowguard_admin
   BOOTSTRAP_ADMIN_EMAIL=admin@flowguard.local
   BOOTSTRAP_ADMIN_PASSWORD=<choose-a-strong-local-password>
   BOOTSTRAP_ADMIN_FULL_NAME=FlowGuard Administrator
   ```
3. Start (or recreate) the backend so `AdminBootstrapInitializer` creates the account idempotently on startup:
   ```bash
   docker compose up -d --force-recreate backend
   ```
4. Open the Operations Console (`http://localhost:3000/login`), switch to **Sign In**, and authenticate with `flowguard_admin` (or `admin@flowguard.local`) and your chosen password. Once signed in as `ADMIN`, you can register and manage simulated payment providers or provision additional `ADMIN` users via `POST /api/v1/auth/admin/users`.

---

## API Documentation (OpenAPI / Swagger)

Interactive OpenAPI 3 documentation is served automatically by `springdoc-openapi`:
- **Swagger UI:** `GET /swagger-ui.html`
- **OpenAPI Spec:** `GET /v3/api-docs`

Key endpoint groups:
- **Health & System:** `GET /api/v1/health`, `GET /api/v1/health/live`, `GET /api/v1/health/ready`, `GET /api/v1/system/info`
- **Authentication:** `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `GET /api/v1/auth/me`
- **Transactions:** `POST /api/v1/transactions` (`Idempotency-Key`), `GET /api/v1/transactions`, `POST /api/v1/transactions/{id}/process`, `POST /api/v1/transactions/{id}/verify`, `GET /api/v1/transactions/{id}/history`
- **Providers:** `GET/POST /api/v1/providers`, `PATCH /api/v1/providers/{code}`, `GET /api/v1/providers/health`
- **Recovery & DLQ:** `GET /api/v1/recovery/eligible`, `POST /api/v1/recovery/transactions/{id}/recover`, `POST /api/v1/recovery/run`, `GET /api/v1/recovery/dlq`, `GET /api/v1/recovery/circuit-breakers`
- **Reconciliation:** `POST /api/v1/reconciliation/run`, `GET /api/v1/reconciliation/reports`, `GET /api/v1/reconciliation/discrepancies`
- **Monitoring, AI & Audits:** `GET /api/v1/monitoring/dashboard`, `GET /api/v1/alerts`, `GET /api/v1/alerts/ai/status`, `POST /api/v1/alerts/analyze/transaction/{id}`, `POST /api/v1/alerts/analyze/provider/{code}`, `GET /api/v1/audit-logs`
- **Kafka & Redis Ops:** `GET /api/v1/messaging/status`, `POST /api/v1/messaging/outbox/relay`

---

## Running Automated Tests

```bash
# Backend unit, integration, security, OpenAPI, EmbeddedKafka & Testcontainers tests
mvn -f backend/pom.xml verify

# Python FastAPI + Scikit-learn AI service tests
cd ai-service && source .venv/bin/activate && pytest -v

# Frontend TypeScript check & production bundle
cd frontend && npm run build
```

> `FlowGuardTestcontainersIntegrationTest` uses `@Testcontainers(disabledWithoutDocker = true)` so it runs automatically against real Dockerized PostgreSQL 16, Kafka, and Redis 7 containers on Docker-enabled hosts and GitHub Actions CI, and skips cleanly if Docker is absent.

---

## Final Demonstration Workflow (Simulated Transactions Only)

Run the end-to-end scripted demo against a running FlowGuard stack (`docker compose up -d`):

```bash
chmod +x scripts/demo_workflow.sh
./scripts/demo_workflow.sh
```

The script walks through 7 live scenarios using simulated providers:
1. **Health & Operator Bootstrap:** Checks `/api/v1/health`, registers a simulated payment provider `UPI_DEMO_LIVE`.
2. **Happy Path + Idempotency Protection:** Submits a simulated payment with `Idempotency-Key`, replays the exact same request (confirming `Idempotency-Replayed: true`), submits a conflicting amount with the same key (confirming `409 IDEMPOTENCY_CONFLICT`), and processes it to `SUCCESS`.
3. **Timeout Safety & Verified Recovery:** Dispatches a transaction with `TIMEOUT_THEN_SUCCESS`, confirming it moves to `RECONCILIATION_REQUIRED` (never blindly retried), then executes controlled recovery which verifies provider settlement and closes cleanly to `SUCCESS`.
4. **Controlled Retry & Dead Letter Queue:** Dispatches a `FAILURE` transaction, exhausts exponential-backoff retries, and verifies capture in `/api/v1/recovery/dlq`.
5. **Reconciliation Run:** Triggers `POST /api/v1/reconciliation/run` and inspects the reconciliation report & discrepancies.
6. **AI Advisory Anomaly Scoring:** Queries `/api/v1/alerts/ai/status` and triggers `POST /api/v1/alerts/analyze/transaction/{id}` & `POST /api/v1/alerts/analyze/provider/{code}`, confirming scores + feature explanations without altering payment status.
7. **Event-Driven Outbox & Dashboard Verification:** Relays pending outbox events (`POST /api/v1/messaging/outbox/relay`) and displays live KPIs from `/api/v1/monitoring/dashboard`.
