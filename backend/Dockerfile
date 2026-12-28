# ==============================================================================
# FlowGuard Backend — Multi-Stage Production Dockerfile (Java 17 / Spring Boot)
# Multi-arch compatible (linux/amd64 + linux/arm64 for Apple Silicon)
# ==============================================================================
FROM maven:3.9.9-eclipse-temurin-17 AS builder
WORKDIR /build

COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -q clean package -DskipTests

FROM eclipse-temurin:17-jre-jammy AS runtime
WORKDIR /app

RUN groupadd --system flowguard \
    && useradd --system --gid flowguard flowguard \
    && apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

COPY --from=builder /build/target/flowguard-backend-*.jar /app/app.jar
RUN chown -R flowguard:flowguard /app

USER flowguard
EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
    CMD curl -fsS http://localhost:8080/api/v1/health/live || exit 1

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
