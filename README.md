# FlowGuard
<<<<<<< HEAD

**Intelligent Financial Transaction Reliability and Monitoring Platform**

FlowGuard is a modular financial transaction reliability platform inspired by UPI-style payment workflows. It tracks transaction lifecycles through a validated state machine, handles idempotent requests, simulates provider failure modes, performs controlled recovery and reconciliation, and exposes monitoring insights.

> **Simulation Notice:** FlowGuard uses simulated payment providers strictly for software engineering demonstration and learning. It does not connect to real banking infrastructure, process real funds, or collect real payment credentials.

## Current Progress

- [x] **Phase 1:** Project foundation, modular architecture, state machine enums, centralized exception handling, correlation ID tracing, and automated tests.
- [ ] **Phase 2:** PostgreSQL configuration, Flyway migrations, and transaction entities.
- [ ] **Phase 3:** Transaction creation and lifecycle REST APIs.
- [ ] **Phase 4:** Simulated payment provider abstraction and failure profiles.
- [ ] **Phase 5:** Idempotency management and immutable event/audit history.
- [ ] **Phase 6:** Failure handling and controlled exponential-backoff recovery.
- [ ] **Phase 7:** Reconciliation engine and monitoring summary APIs.
- [ ] **Phase 8:** JWT authentication, RBAC (`ADMIN`, `OPERATOR`), and React dashboard.
- [ ] **Phase 9:** Apache Kafka and Redis integration.
- [ ] **Phase 10:** Python FastAPI + Scikit-learn anomaly detection service.
- [ ] **Phase 11:** Docker Compose, Testcontainers suite, and deployment polish.

## Tech Stack (Phase 1)

- **Java 17**
- **Spring Boot 3.5.16** (`spring-boot-starter-web`, `spring-boot-starter-validation`, `spring-boot-starter-actuator`)
- **Maven**
- **JUnit 5 & Spring MockMvc**

## Running Locally

```bash
# Run automated tests
mvn -f backend/pom.xml test

# Build executable JAR
mvn -f backend/pom.xml package

# Start backend locally (default port 8080, profile: dev)
mvn -f backend/pom.xml spring-boot:run
```

### Verification Endpoints (Phase 1)

- `GET http://localhost:8080/actuator/health` — Spring Boot Actuator health status
- `GET http://localhost:8080/api/v1/system/info` — Platform metadata and supported transaction statuses
=======
FlowGuard: a transaction reliability and monitoring platform for simulated UPI-style payments, with idempotency, controlled retries, failure recovery, reconciliation and AI-based anomaly detection.
>>>>>>> afca66c911b096045296d221091cbc2e4fa6375a
