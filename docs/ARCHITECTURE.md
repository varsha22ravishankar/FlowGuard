# FlowGuard — Modular Monolith Architecture

## 1. Architectural Style

FlowGuard is designed as a **Modular Monolith** built on Java 17 and Spring Boot 3.5.x, paired with a modular React + TypeScript + Vite + Tailwind CSS operations console and PostgreSQL as the primary transactional store.

A modular monolith gives FlowGuard:
- **ACID transactional guarantees** across state transitions, idempotency records, and append-only audit events within a single PostgreSQL database.
- **Strict domain boundaries** between financial reliability concerns (transactions, providers, idempotency, recovery, reconciliation, monitoring, auth) so modules remain independently maintainable and extractable into standalone services later if needed.
- **Low operational overhead** during early phases without premature distributed-systems complexity.

## 2. Backend Module Boundaries (`com.flowguard.backend`)

```text
com.flowguard.backend
├── FlowGuardApplication.java        # Spring Boot entry point
├── config/                          # Cross-cutting runtime config (Clock, CORS, CorrelationIdFilter)
├── common/                          # Shared kernel (validated enums, ApiResponse/ApiError, domain exceptions)
└── modules/
    ├── transaction/                 # Transaction aggregate, state transitions, persistence & APIs (Phase 2-3)
    ├── provider/                    # Payment provider abstraction & simulated failure profiles (Phase 4)
    ├── idempotency/                 # Idempotency-Key deduplication, payload hashing & conflict guards (Phase 5)
    ├── recovery/                    # Failure classification & exponential-backoff retry orchestration (Phase 6)
    ├── reconciliation/              # Stale/ambiguous outcome resolution & provider status sync (Phase 7)
    ├── monitoring/                  # Health probes (/api/v1/health), KPI summaries, audit queries (Phase 1, 7)
    └── auth/                        # JWT authentication & RBAC (ADMIN, OPERATOR) (Phase 8)
```

### Module Communication Rules
1. **No cross-module repository access:** Only a module's own services may access its JPA repositories or tables.
2. **Public module contracts:** Cross-module collaboration happens through explicit service interfaces or Spring domain events (`EventType`).
3. **Shared kernel stays minimal:** `common/` holds only cross-cutting primitives (`ApiResponse`, `ApiError`, `FlowGuardException`, `TransactionStatus`, `ProviderOutcome`, `EventType`, `UserRole`).
4. **Deterministic time:** All time-dependent operations inject `java.time.Clock` (UTC) from `ClockConfig`.
5. **End-to-end traceability:** `CorrelationIdFilter` validates or generates `X-Correlation-Id`, binds it to SLF4J MDC, echoes it in HTTP response headers, and embeds it in every `ApiResponse` / `ApiError`.

## 3. Environment-Driven Configuration

| File | Purpose | Key Environment Variables |
| --- | --- | --- |
| `application.yml` | Base defaults, Actuator exposure, JSON & logging format | `SPRING_PROFILES_ACTIVE`, `SERVER_PORT`, `APP_VERSION`, `CORS_ALLOWED_ORIGINS` |
| `application-dev.yml` | Local development overrides (detailed health, DEBUG logs) | Activated via `SPRING_PROFILES_ACTIVE=dev` |
| `application-prod.yml` | Hardened production defaults (minimal Actuator, strict CORS) | `SERVER_PORT`, `CORS_ALLOWED_ORIGINS`, `LOG_LEVEL_ROOT`, `LOG_LEVEL_APP` |
| `application-postgres.yml` | Externalized PostgreSQL, HikariCP, JPA, and Flyway settings (Phase 2) | `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME`, `DB_PASSWORD`, `DB_POOL_MAX_SIZE`, `JPA_DDL_AUTO`, `FLYWAY_ENABLED` |
| `frontend/.env.example` | Frontend API base URL & Vite dev proxy target | `VITE_API_BASE_URL`, `VITE_PROXY_TARGET`, `VITE_APP_NAME`, `VITE_APP_ENV` |

## 4. Health & Verification Endpoints

| Endpoint | Provider | Purpose |
| --- | --- | --- |
| `GET /actuator/health` | Spring Boot Actuator | Standard infrastructure health check |
| `GET /api/v1/health` | `HealthController` (`monitoring` module) | Standardized `ApiResponse` health check with uptime, version, and correlation ID |
| `GET /api/v1/health/live` | `HealthController` | Lightweight liveness probe |
| `GET /api/v1/health/ready` | `HealthController` | Readiness probe (will include DB/broker checks in later phases) |
| `GET /api/v1/system/info` | `SystemInfoController` | Service metadata, active profiles, and declared transaction lifecycle states |

## 5. Frontend Modular Structure (`frontend/src`)

```text
frontend/src
├── app/layout/          # AppShell navigation frame
├── shared/
│   ├── config/          # Typed Vite environment config (env.ts)
│   ├── types/           # Shared TypeScript API contracts mirroring backend DTOs
│   └── api/             # Correlation-aware fetch client (httpClient.ts)
└── modules/
    ├── monitoring/      # Live FoundationStatusPage & systemApi (active in Phase 1)
    ├── transactions/    # Placeholder (Phase 3/8)
    ├── providers/       # Placeholder (Phase 4/8)
    ├── recovery/        # Placeholder (Phase 6/8)
    ├── reconciliation/  # Placeholder (Phase 7/8)
    └── auth/            # Placeholder (Phase 8)
```

## 6. PostgreSQL Persistence Schema (Phase 2 — Flyway `V1__init_flowguard_schema.sql`)

All 10 domain entities extend `BaseAuditableEntity` (UTC `created_at` / `updated_at` populated via `JpaAuditingConfig` and the injectable UTC `Clock`), use `UUID` primary keys, `NUMERIC(19, 4)` (`BigDecimal`) for monetary values, `VARCHAR` string enums, explicit foreign keys, unique/check constraints, and operational query indexes. Hibernate runs with `ddl-auto=validate` and `open-in-view=false`; Flyway is the single source of truth for schema DDL.

```mermaid
erDiagram
    users ||--o{ transactions : "initiates"
    users ||--o{ reconciliation_records : "resolves"
    users ||--o{ anomaly_alerts : "acknowledges"
    users ||--o{ audit_logs : "performs"
    payment_providers ||--o{ transactions : "processes"
    payment_providers ||--o{ provider_responses : "returns"
    payment_providers ||--o{ anomaly_alerts : "triggers"
    transactions ||--o| idempotency_records : "guarded_by"
    transactions ||--o{ transaction_events : "emits"
    transactions ||--o{ retry_attempts : "recovers_via"
    transactions ||--o{ provider_responses : "receives"
    transactions ||--o{ reconciliation_records : "reconciled_by"
    transactions ||--o{ anomaly_alerts : "flagged_by"
    retry_attempts ||--o{ provider_responses : "produces"
```

