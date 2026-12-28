"""FastAPI entrypoint for the FlowGuard AI Anomaly Detection Service."""

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.config import settings
from app.model import AnomalyDetectionEngine
from app.schemas import (
    AnomalyAnalysisResponse,
    BatchTransactionAnalysisRequest,
    BatchTransactionAnalysisResponse,
    HealthResponse,
    ModelInfoResponse,
    ProviderMetricsRequest,
    TransactionFeatureRequest,
)


def create_app() -> FastAPI:
    app = FastAPI(
        title="FlowGuard AI Anomaly Detection Service",
        version=settings.service_version,
        description=(
            "Advisory-only Scikit-learn anomaly detection microservice analyzing "
            "transaction operational telemetry and payment provider health patterns. "
            "Never determines authoritative payment outcomes."
        ),
    )

    app.add_middleware(
        CORSMiddleware,
        allow_origins=list(settings.cors_allowed_origins),
        allow_credentials=True,
        allow_methods=["GET", "POST", "OPTIONS"],
        allow_headers=["Content-Type", "Authorization", "X-Correlation-Id"],
    )

    engine = AnomalyDetectionEngine(
        threshold=settings.anomaly_threshold,
        seed=settings.random_seed,
    )
    app.state.engine = engine

    @app.get("/health", response_model=HealthResponse, tags=["health"])
    def health() -> HealthResponse:
        return HealthResponse(
            status="UP",
            service=settings.service_name,
            version=settings.service_version,
            model_version=engine.model_version,
            model_ready=True,
            advisory_only=True,
        )

    @app.get("/api/v1/model/info", response_model=ModelInfoResponse, tags=["model"])
    def model_info() -> ModelInfoResponse:
        return engine.get_model_info()

    @app.post(
        "/api/v1/anomalies/analyze-transaction",
        response_model=AnomalyAnalysisResponse,
        tags=["anomalies"],
    )
    def analyze_transaction(payload: TransactionFeatureRequest) -> AnomalyAnalysisResponse:
        return engine.analyze_transaction(payload)

    @app.post(
        "/api/v1/anomalies/analyze-provider",
        response_model=AnomalyAnalysisResponse,
        tags=["anomalies"],
    )
    def analyze_provider(payload: ProviderMetricsRequest) -> AnomalyAnalysisResponse:
        return engine.analyze_provider(payload)

    @app.post(
        "/api/v1/anomalies/analyze-batch",
        response_model=BatchTransactionAnalysisResponse,
        tags=["anomalies"],
    )
    def analyze_batch(payload: BatchTransactionAnalysisRequest) -> BatchTransactionAnalysisResponse:
        results = [engine.analyze_transaction(item) for item in payload.transactions]
        anomalies_detected = sum(1 for item in results if item.anomalous)
        return BatchTransactionAnalysisResponse(
            total_analyzed=len(results),
            anomalies_detected=anomalies_detected,
            results=results,
        )

    return app


app = create_app()
