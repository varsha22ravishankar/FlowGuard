# FlowGuard — System Architecture & Engineering Design

## 1. Architectural Style

FlowGuard is built as a **Modular Monolith** (Java 17 + Spring Boot 3.5) complemented by a dedicated **Python AI Anomaly Detection Microservice** (FastAPI + Scikit-learn) and a **React + TypeScript** operations console.

- **PostgreSQL 16** is the single authoritative source of truth for transactions, idempotency keys, immutable transaction events, outbox records, retries, dead-letter entries, reconciliation reports, anomaly alerts, and audit logs.
- **Apache Kafka 3.8 (KRaft)** provides durable, ordered, at-least-once asynchronous event delivery via the Transactional Outbox Pattern with dedicated Dead-Letter Topics (`.dlt`).
- **Redis 7** provides short-TTL read-through telemetry caching (`volatile-lru`) and temporary distributed recovery coordination leases (`SET NX PX` + Lua compare-and-delete release). Redis is **never** a source of truth and degrades transparently to PostgreSQL on outage.

---

## 2. High-Level Component Diagram

```mermaid
flowchart TB
    subgraph Client["Presentation Layer"]
        FE["React 18 + TypeScript + Tailwind<br/>(Operations Console)"]
        SWAGGER["Swagger UI / OpenAPI 3<br/>(/swagger-ui.html)"]
    end

    subgraph Core["FlowGuard Spring Boot Modular Monolith (:8080)"]
        SEC["SecurityHeadersFilter + CorrelationIdFilter + Optional JwtAuthenticationFilter"]
        TX["transaction<br/>State Machine & Lifecycle"]
        IDEM["idempotency<br/>SHA-256 Payload Lock & Replay"]
        PROV["provider<br/>Simulated PaymentProvider SPI + Circuit Breaker"]
        REC["recovery<br/>Verified Recovery + Backoff + DLQ"]
        RECON["reconciliation<br/>Internal vs Provider Ledger Diff"]
        MON["monitoring & auth<br/>Dashboard, Alerts, Audits, JWT"]
        MSG["messaging<br/>Outbox Relay + Idempotent Consumers + DLT"]
        CACHE["cache<br/>Short-TTL Telemetry Cache + Recovery Leases"]
    end

    subgraph Infra["Infrastructure & ML Services"]
        PG[("PostgreSQL 16<br/>Flyway V1–V8")]
        KAFKA["Apache Kafka 3.8 (KRaft)<br/>events · recovery · anomalies · .dlt"]
        REDIS[("Redis 7<br/>Ephemeral Cache & Locks")]
        AI["Python FastAPI + Scikit-learn (:8000)<br/>Advisory IsolationForest"]
    end

    FE --> SEC
    SWAGGER --> SEC
    SEC --> TX & IDEM & PROV & REC & RECON & MON & MSG
    TX & IDEM & PROV & REC & RECON & MON & MSG --> PG
    MSG -->|"Ordered Partitioned Publish"| KAFKA
    KAFKA -->|"Idempotent Deduplicated Consume"| MSG
    REC & MON & PROV --> CACHE --> REDIS
    MON -->|"Advisory Scoring HTTP"| AI
```

---

## 3. Event-Driven Transactional Outbox & Kafka DLT Sequence

```mermaid
sequenceDiagram
    participant C as Client / Console
    participant B as Spring Boot Service
    participant PG as PostgreSQL (ACID)
    participant R as OutboxKafkaRelayService
    participant K as Kafka Broker (3 Partitions)
    participant P as TransactionEventKafkaConsumer
    participant DLT as DeadLetterTopicConsumer

    C->>B: POST /api/v1/transactions/{id}/process
    B->>PG: BEGIN TX: update transaction + insert transaction_event + insert outbox_event (PENDING)
    PG-->>B: COMMIT
    B-->>C: 200 OK (TransactionResponse)

    R->>PG: Poll PENDING outbox_events ORDER BY created_at, sequence_number
    R->>K: Produce key=transactionId, headers(eventId, seq, correlationId) [acks=all, idempotence=true]
    K-->>R: Broker Ack
    R->>PG: Mark outbox_event PUBLISHED

    K->>P: Deliver record (manual AckMode.RECORD)
    P->>PG: Check UNIQUE(event_id, consumer_group) & monotonic seq
    alt Normal Event
        P->>PG: Insert processed_kafka_events + append KAFKA_EVENT_CONSUMED audit
        P-->>K: Commit Offset
    else Poison / Processing Error
        P--xK: Throw exception (retries exhausted)
        K->>DLT: Route to flowguard.transactions.events.dlt
        DLT->>PG: Create KAFKA_DLT_MESSAGE AnomalyAlert + AuditLog
    end
```

---

## 4. Safe Recovery & Uncertain-State Verification Sequence

```mermaid
sequenceDiagram
    participant W as RecoveryExecutionWorker
    participant R as Redis Recovery Lease
    participant PG as PostgreSQL (FOR UPDATE)
    participant CB as ProviderCircuitBreaker
    participant P as SimulatedPaymentProvider

    W->>R: SET flowguard:lock:recovery:tx:{id} token NX PX 30000
    alt Lease Held by Peer
        R-->>W: nil
        W-->>W: Return DEFERRED_LOCKED_BY_PEER
    else Lease Acquired (or Redis fallback)
        W->>PG: SELECT * FROM transactions WHERE id = ? FOR UPDATE
        alt Status is PENDING or RECONCILIATION_REQUIRED
            Note over W,P: NEVER blindly retry uncertain payments!
            W->>CB: isCallPermitted(provider)
            W->>P: verifyTransactionStatus(tx)
            alt Provider Confirms SUCCESS
                W->>PG: Transition -> SUCCESS (zero duplicate charge)
            else Provider Confirms FAILURE
                W->>PG: Transition -> FAILED + schedule backoff retry
            end
        else Status is FAILED
            W->>P: Controlled Retry Attempt (<= maxRetryAttempts)
            Note over W,PG: Exhausted retries route to dead_letter_entries
        end
        W->>R: Lua compare-and-delete release(key, token)
    end
```

---

## 5. PostgreSQL Entity-Relationship Schema (Flyway V1–V8)

```mermaid
erDiagram
    users ||--o{ transactions : "initiates"
    users ||--o{ reconciliation_records : "resolves"
    users ||--o{ anomaly_alerts : "acknowledges"
    users ||--o{ audit_logs : "performs"
    payment_providers ||--o{ transactions : "processes"
    payment_providers ||--o{ provider_responses : "returns"
    payment_providers ||--o{ anomaly_alerts : "triggers"
    payment_providers ||--o{ dead_letter_entries : "routes"
    transactions ||--o| idempotency_records : "guarded_by"
    transactions ||--o{ transaction_events : "emits"
    transactions ||--o{ retry_attempts : "recovers_via"
    transactions ||--o{ provider_responses : "receives"
    transactions ||--o{ reconciliation_records : "reconciled_by"
    transactions ||--o{ anomaly_alerts : "flagged_by"
    transactions ||--o| dead_letter_entries : "exhausted_into"
    reconciliation_reports ||--o{ reconciliation_records : "contains"
    retry_attempts ||--o{ provider_responses : "produces"
```

Additional event-driven tables:
- `outbox_events` (`V5`): Transactional Outbox queue (`PENDING`, `PROCESSING`, `PUBLISHED`, `FAILED`) keyed by `(aggregate_type, aggregate_id, sequence_number)`.
- `processed_kafka_events` (`V8`): Durable consumer deduplication table with `UNIQUE (event_id, consumer_group)` and per-aggregate sequence index.

---

## 6. Security & Governance Posture

1. **Password Security:** OWASP-aligned salted `PBKDF2WithHmacSHA256` (`210,000` iterations, 16-byte random salt, constant-time `MessageDigest.isEqual` verification).
2. **JWT Integrity:** Enforces minimum 256-bit secret length when configured, strictly validates header `alg == "HS256"` and `typ == "JWT"` (prevents `alg: none` / algorithm confusion), and supports opt-in global enforcement (`AUTH_ENFORCE_JWT=true`, enabled by default in `application-prod.yml`).
3. **HTTP Hardening:** `SecurityHeadersFilter` attaches `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Permissions-Policy`, and `Cache-Control: no-store` on `/api/**`.
4. **Safe Deserialization:** Redis cache serializer uses an explicit allow-listed `BasicPolymorphicTypeValidator` (`com.flowguard.backend.*`, `java.util.*`, `java.time.*`, `java.math.*`) rather than unrestricted polymorphic typing.
5. **AI Decision Boundary:** The Python anomaly service is strictly advisory (`advisory_only: true`). No AI score or label can transition `TransactionStatus`.
