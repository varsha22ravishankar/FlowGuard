"""Pydantic request and response schemas for FlowGuard AI Anomaly Detection API."""

from datetime import datetime
from typing import Dict, List, Literal, Optional
from pydantic import BaseModel, Field


SeverityLevel = Literal["LOW", "MEDIUM", "HIGH", "CRITICAL"]


class TransactionFeatureRequest(BaseModel):
    """Sanitized operational features extracted from a FlowGuard transaction.

    Contains strictly operational telemetry and synthetic/non-PII metadata.
    Never accepts raw banking credentials, PANs, or personal financial identities.
    """

    transaction_id: Optional[str] = Field(
        default=None, description="Internal FlowGuard transaction UUID."
    )
    reference_code: Optional[str] = Field(
        default=None, description="Non-sensitive FlowGuard transaction reference code."
    )
    provider_code: str = Field(
        ..., min_length=1, max_length=64, description="Simulated payment provider code."
    )
    amount: float = Field(
        ..., gt=0, description="Transaction monetary amount (positive numeric value)."
    )
    currency: str = Field(
        default="USD", min_length=3, max_length=3, description="ISO-4217 3-letter currency."
    )
    processing_duration_ms: float = Field(
        ..., ge=0, description="Total observed transaction processing duration in ms."
    )
    retry_count: int = Field(
        ..., ge=0, description="Number of recovery or retry attempts executed."
    )
    provider_failure_frequency: float = Field(
        ...,
        ge=0.0,
        le=1.0,
        description="Observed failure ratio [0.0, 1.0] for the provider.",
    )
    provider_response_time_ms: float = Field(
        ..., ge=0, description="Observed provider response latency in ms."
    )
    provider_timeout_frequency: float = Field(
        default=0.0,
        ge=0.0,
        le=1.0,
        description="Observed timeout ratio [0.0, 1.0] for the provider.",
    )
    transaction_status: Optional[str] = Field(
        default=None,
        description="Current backend-verified transaction status (informational only).",
    )


class ProviderMetricsRequest(BaseModel):
    """Aggregated operational telemetry for a single simulated payment provider."""

    provider_code: str = Field(..., min_length=1, max_length=64)
    failure_frequency: float = Field(..., ge=0.0, le=1.0)
    timeout_frequency: float = Field(..., ge=0.0, le=1.0)
    average_response_time_ms: float = Field(..., ge=0.0)
    base_latency_ms: float = Field(default=250.0, gt=0.0)
    consecutive_failures: int = Field(default=0, ge=0)
    total_requests: int = Field(default=0, ge=0)


class FeatureExplanation(BaseModel):
    """Per-feature attribution explaining why an anomaly score was produced."""

    feature: str
    observed_value: float
    baseline_mean: float
    z_score: float
    contribution: float = Field(..., ge=0.0, le=1.0)
    reason: str


class AnomalyAnalysisResponse(BaseModel):
    """Advisory anomaly analysis result.

    FlowGuard treats this output strictly as observability telemetry.
    AI must never independently decide whether a payment succeeded or failed.
    """

    anomalous: bool
    anomaly_score: float = Field(..., ge=0.0, le=1.0)
    threshold: float = Field(..., ge=0.0, le=1.0)
    severity: SeverityLevel
    alert_type: str
    summary: str
    explanations: List[FeatureExplanation]
    model_version: str
    advisory_only: bool = True
    decision_authority: str = "OBSERVABILITY_ONLY_DO_NOT_MUTATE_PAYMENT_STATUS"
    analyzed_at: datetime
    subject_id: Optional[str] = None
    provider_code: Optional[str] = None


class BatchTransactionAnalysisRequest(BaseModel):
    transactions: List[TransactionFeatureRequest] = Field(..., min_length=1, max_length=200)


class BatchTransactionAnalysisResponse(BaseModel):
    total_analyzed: int
    anomalies_detected: int
    results: List[AnomalyAnalysisResponse]


class ModelEvaluationMetrics(BaseModel):
    dataset_type: str
    training_samples: int
    holdout_normal_samples: int
    holdout_anomaly_samples: int
    precision: float
    recall: float
    f1_score: float
    roc_auc: float
    pr_auc: float
    true_positives: int
    false_positives: int
    true_negatives: int
    false_negatives: int
    threshold: float


class ModelInfoResponse(BaseModel):
    service: str
    version: str
    model_version: str
    algorithm: str
    transaction_features: List[str]
    provider_features: List[str]
    advisory_only: bool
    transaction_metrics: ModelEvaluationMetrics
    provider_metrics: ModelEvaluationMetrics
    limitations: List[str]
    baseline_stats: Dict[str, Dict[str, float]]


class HealthResponse(BaseModel):
    status: str
    service: str
    version: str
    model_version: str
    model_ready: bool
    advisory_only: bool
