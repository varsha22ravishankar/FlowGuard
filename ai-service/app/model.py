"""Scikit-learn Isolation Forest anomaly detection & explainability engine.

Architecture & Safety Principles:
1. Trained strictly on deterministic synthetic operational telemetry (no real banking/PII data).
2. Combines unsupervised IsolationForest multivariate density scoring with calibrated
   z-score feature attribution so every anomaly score in [0.0, 1.0] carries transparent,
   human-readable operational explanations.
3. Strictly ADVISORY ONLY: never determines payment success or mutates transaction state.
"""

from datetime import datetime, timezone
import math
from typing import Dict, List, Tuple

import numpy as np
from sklearn.ensemble import IsolationForest
from sklearn.metrics import (
    average_precision_score,
    confusion_matrix,
    f1_score,
    precision_score,
    recall_score,
    roc_auc_score,
)
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import StandardScaler

from app.config import settings
from app.schemas import (
    AnomalyAnalysisResponse,
    FeatureExplanation,
    ModelEvaluationMetrics,
    ModelInfoResponse,
    ProviderMetricsRequest,
    SeverityLevel,
    TransactionFeatureRequest,
)
from app.synthetic_data import (
    PROVIDER_FEATURE_NAMES,
    TRANSACTION_FEATURE_NAMES,
    generate_provider_holdout_data,
    generate_provider_training_data,
    generate_transaction_holdout_data,
    generate_transaction_training_data,
)


MODEL_LIMITATIONS = [
    "Trained on synthetic baseline distributions; production deployment requires periodic retraining on anonymized operational telemetry.",
    "Unsupervised Isolation Forest detects statistical deviations, not confirmed fraud or authoritative payment settlement state.",
    "Cold-start providers with very few requests (< 5) may exhibit noisy failure_frequency estimates.",
    "Threshold trade-offs (default 0.65) balance alert fatigue (false positives) against missed early degradations (false negatives).",
    "Strictly advisory observability signal: AI output must NEVER be used to declare a payment SUCCESS or FAILED.",
]


class AnomalyDetectionEngine:
    """Encapsulates transaction-level and provider-level IsolationForest pipelines."""

    def __init__(self, threshold: float = settings.anomaly_threshold, seed: int = settings.random_seed):
        self.threshold = threshold
        self.seed = seed
        self.model_version = settings.model_version

        # 1. Train transaction anomaly detection pipeline
        X_tx_train, tx_normal = generate_transaction_training_data(seed=seed)
        self.tx_training_samples = int(len(X_tx_train))
        self.tx_baseline_mean = np.mean(tx_normal, axis=0)
        self.tx_baseline_std = np.maximum(np.std(tx_normal, axis=0), 1e-4)

        self.tx_pipeline = Pipeline(
            [
                ("scaler", StandardScaler()),
                (
                    "isolation_forest",
                    IsolationForest(
                        n_estimators=200,
                        contamination=0.04,
                        max_samples="auto",
                        random_state=seed,
                    ),
                ),
            ]
        )
        self.tx_pipeline.fit(X_tx_train)

        # 2. Train provider anomaly detection pipeline
        X_prov_train, prov_normal = generate_provider_training_data(seed=seed)
        self.prov_training_samples = int(len(X_prov_train))
        self.prov_baseline_mean = np.mean(prov_normal, axis=0)
        self.prov_baseline_std = np.maximum(np.std(prov_normal, axis=0), 1e-4)

        self.prov_pipeline = Pipeline(
            [
                ("scaler", StandardScaler()),
                (
                    "isolation_forest",
                    IsolationForest(
                        n_estimators=150,
                        contamination=0.04,
                        max_samples="auto",
                        random_state=seed + 1,
                    ),
                ),
            ]
        )
        self.prov_pipeline.fit(X_prov_train)

        # 3. Compute deterministic holdout evaluation metrics
        self.transaction_metrics = self._evaluate_transaction_model()
        self.provider_metrics = self._evaluate_provider_model()

    # ------------------------------------------------------------------
    # Scoring & calibration helpers
    # ------------------------------------------------------------------

    @staticmethod
    def _sigmoid(x: float) -> float:
        x_clamped = max(-30.0, min(30.0, x))
        return 1.0 / (1.0 + math.exp(-x_clamped))

    def _score_vector(
        self,
        pipeline: Pipeline,
        vector: np.ndarray,
        baseline_mean: np.ndarray,
        baseline_std: np.ndarray,
    ) -> Tuple[float, np.ndarray]:
        """Return calibrated anomaly score in [0.0, 1.0] and positive-tail z-scores."""
        sample = vector.reshape(1, -1)
        # decision_function > 0 for inliers, < 0 for outliers
        raw_margin = float(-pipeline.decision_function(sample)[0])
        # Shift so decision boundary (~0.0) maps near 0.62, normal (~-0.12) near 0.15, strong outliers (>0.12) > 0.88
        iforest_score = self._sigmoid(14.0 * raw_margin + 0.5)

        z_scores = (vector - baseline_mean) / baseline_std
        # Guard against single-feature extreme operational spikes getting diluted across 5 normal axes
        max_pos_z = float(np.max(np.maximum(z_scores, 0.0)))
        univariate_guard = self._sigmoid(0.65 * (max_pos_z - 5.5)) if max_pos_z > 4.0 else 0.0

        combined = max(iforest_score, 0.45 * iforest_score + 0.55 * univariate_guard)
        calibrated = round(max(0.0, min(1.0, combined)), 4)
        return calibrated, z_scores

    @staticmethod
    def _map_severity(score: float) -> SeverityLevel:
        if score >= 0.90:
            return "CRITICAL"
        if score >= 0.78:
            return "HIGH"
        if score >= 0.65:
            return "MEDIUM"
        return "LOW"

    def _build_explanations(
        self,
        feature_names: List[str],
        values: np.ndarray,
        baseline_mean: np.ndarray,
        z_scores: np.ndarray,
        descriptions: Dict[str, str],
    ) -> List[FeatureExplanation]:
        # Positive deviations drive operational risk (higher latency, retries, failure rate, etc.)
        magnitudes = np.maximum(z_scores, 0.0)
        # Also consider strong negative anomalies on amount_log if any
        for idx, name in enumerate(feature_names):
            if name == "amount_log":
                magnitudes[idx] = abs(z_scores[idx])

        total_mag = float(np.sum(magnitudes))
        explanations: List[FeatureExplanation] = []
        for idx, name in enumerate(feature_names):
            z = float(z_scores[idx])
            val = float(values[idx])
            mean = float(baseline_mean[idx])
            contrib = float(magnitudes[idx] / total_mag) if total_mag > 1e-6 else (1.0 / len(feature_names))
            label = descriptions.get(name, name)
            if z >= 3.0:
                reason = f"{label} ({val:.2f}) is +{z:.1f}σ above synthetic baseline ({mean:.2f})"
            elif z <= -3.0:
                reason = f"{label} ({val:.2f}) is {z:.1f}σ below synthetic baseline ({mean:.2f})"
            else:
                reason = f"{label} ({val:.2f}) is within normal operating range (baseline {mean:.2f})"
            explanations.append(
                FeatureExplanation(
                    feature=name,
                    observed_value=round(val, 4),
                    baseline_mean=round(mean, 4),
                    z_score=round(z, 2),
                    contribution=round(contrib, 4),
                    reason=reason,
                )
            )
        explanations.sort(key=lambda e: e.contribution, reverse=True)
        return explanations

    # ------------------------------------------------------------------
    # Transaction Anomaly Analysis
    # ------------------------------------------------------------------

    def analyze_transaction(self, req: TransactionFeatureRequest) -> AnomalyAnalysisResponse:
        vector = np.array(
            [
                req.processing_duration_ms,
                float(req.retry_count),
                req.provider_failure_frequency,
                req.provider_response_time_ms,
                req.provider_timeout_frequency,
                math.log1p(req.amount),
            ],
            dtype=float,
        )

        score, z_scores = self._score_vector(
            self.tx_pipeline, vector, self.tx_baseline_mean, self.tx_baseline_std
        )
        anomalous = score >= self.threshold
        severity = self._map_severity(score)

        descriptions = {
            "processing_duration_ms": "Processing duration (ms)",
            "retry_count": "Retry count",
            "provider_failure_frequency": "Provider failure frequency",
            "provider_response_time_ms": "Provider response latency (ms)",
            "provider_timeout_frequency": "Provider timeout frequency",
            "amount_log": "Log transaction amount",
        }
        explanations = self._build_explanations(
            TRANSACTION_FEATURE_NAMES,
            vector,
            self.tx_baseline_mean,
            z_scores,
            descriptions,
        )

        alert_type = self._classify_transaction_anomaly(anomalous, req, z_scores)
        summary = self._build_transaction_summary(anomalous, alert_type, score, explanations, req)

        return AnomalyAnalysisResponse(
            anomalous=anomalous,
            anomaly_score=score,
            threshold=self.threshold,
            severity=severity,
            alert_type=alert_type,
            summary=summary,
            explanations=explanations,
            model_version=self.model_version,
            advisory_only=True,
            analyzed_at=datetime.now(timezone.utc),
            subject_id=req.transaction_id or req.reference_code,
            provider_code=req.provider_code,
        )

    @staticmethod
    def _classify_transaction_anomaly(
        anomalous: bool, req: TransactionFeatureRequest, z_scores: np.ndarray
    ) -> str:
        if not anomalous:
            return "NORMAL_BEHAVIOR"

        # Indices match TRANSACTION_FEATURE_NAMES
        z_proc, z_retry, z_fail, z_resp, z_timeout, _ = z_scores

        if req.provider_failure_frequency >= 0.25 or req.provider_timeout_frequency >= 0.15 or max(z_fail, z_timeout) >= max(z_proc, z_retry, z_resp) and max(z_fail, z_timeout) >= 3.5:
            return "ABNORMAL_PROVIDER_FAILURE_PATTERN"
        if max(z_proc, z_resp) >= 3.5 and max(z_proc, z_resp) >= z_retry:
            return "UNUSUAL_PROCESSING_DELAY"
        if req.retry_count >= 3 or z_retry >= 3.5:
            return "EXCESSIVE_RETRY_PATTERN"
        return "UNUSUAL_TRANSACTION_BEHAVIOR"

    @staticmethod
    def _build_transaction_summary(
        anomalous: bool,
        alert_type: str,
        score: float,
        explanations: List[FeatureExplanation],
        req: TransactionFeatureRequest,
    ) -> str:
        subject = req.reference_code or req.transaction_id or "transaction"
        if not anomalous:
            return (
                f"Advisory AI check: {subject} on {req.provider_code} shows normal telemetry "
                f"(score={score:.4f})."
            )
        top_reasons = [e.reason for e in explanations[:2] if abs(e.z_score) >= 2.5]
        driver = "; ".join(top_reasons) if top_reasons else explanations[0].reason
        return (
            f"AI detected {alert_type} for {subject} on {req.provider_code} "
            f"(score={score:.4f}): {driver}."
        )

    # ------------------------------------------------------------------
    # Provider Anomaly Analysis
    # ------------------------------------------------------------------

    def analyze_provider(self, req: ProviderMetricsRequest) -> AnomalyAnalysisResponse:
        latency_ratio = req.average_response_time_ms / max(req.base_latency_ms, 1.0)
        vector = np.array(
            [
                req.failure_frequency,
                req.timeout_frequency,
                req.average_response_time_ms,
                latency_ratio,
                float(req.consecutive_failures),
            ],
            dtype=float,
        )

        score, z_scores = self._score_vector(
            self.prov_pipeline, vector, self.prov_baseline_mean, self.prov_baseline_std
        )
        anomalous = score >= self.threshold
        severity = self._map_severity(score)

        descriptions = {
            "failure_frequency": "Provider failure frequency",
            "timeout_frequency": "Provider timeout frequency",
            "average_response_time_ms": "Average provider latency (ms)",
            "latency_ratio": "Observed-to-baseline latency ratio",
            "consecutive_failures": "Consecutive circuit-breaker failures",
        }
        explanations = self._build_explanations(
            PROVIDER_FEATURE_NAMES,
            vector,
            self.prov_baseline_mean,
            z_scores,
            descriptions,
        )

        if not anomalous:
            alert_type = "PROVIDER_HEALTHY_BEHAVIOR"
            summary = (
                f"Advisory AI check: provider {req.provider_code} operates within baseline "
                f"(score={score:.4f})."
            )
        else:
            z_fail, z_timeout, z_resp, z_ratio, z_consec = z_scores
            if max(z_fail, z_consec) >= max(z_resp, z_ratio) or req.failure_frequency >= 0.25:
                alert_type = "ABNORMAL_PROVIDER_FAILURE_PATTERN"
            elif max(z_resp, z_ratio, z_timeout) >= 3.0:
                alert_type = "UNUSUAL_PROCESSING_DELAY"
            else:
                alert_type = "PROVIDER_ANOMALY_DETECTED"
            top_reasons = [e.reason for e in explanations[:2] if abs(e.z_score) >= 2.5]
            driver = "; ".join(top_reasons) if top_reasons else explanations[0].reason
            summary = (
                f"AI detected {alert_type} for provider {req.provider_code} "
                f"(score={score:.4f}): {driver}."
            )

        return AnomalyAnalysisResponse(
            anomalous=anomalous,
            anomaly_score=score,
            threshold=self.threshold,
            severity=severity,
            alert_type=alert_type,
            summary=summary,
            explanations=explanations,
            model_version=self.model_version,
            advisory_only=True,
            analyzed_at=datetime.now(timezone.utc),
            subject_id=req.provider_code,
            provider_code=req.provider_code,
        )

    # ------------------------------------------------------------------
    # Holdout Evaluation & Model Info
    # ------------------------------------------------------------------

    def _evaluate_model(
        self,
        pipeline: Pipeline,
        X_eval: np.ndarray,
        y_true: np.ndarray,
        baseline_mean: np.ndarray,
        baseline_std: np.ndarray,
        training_samples: int,
    ) -> ModelEvaluationMetrics:
        scores = np.array(
            [
                self._score_vector(pipeline, row, baseline_mean, baseline_std)[0]
                for row in X_eval
            ]
        )
        y_pred = (scores >= self.threshold).astype(int)
        tn, fp, fn, tp = confusion_matrix(y_true, y_pred, labels=[0, 1]).ravel()

        return ModelEvaluationMetrics(
            dataset_type="synthetic_holdout_v1",
            training_samples=training_samples,
            holdout_normal_samples=int(np.sum(y_true == 0)),
            holdout_anomaly_samples=int(np.sum(y_true == 1)),
            precision=round(float(precision_score(y_true, y_pred, zero_division=0)), 4),
            recall=round(float(recall_score(y_true, y_pred, zero_division=0)), 4),
            f1_score=round(float(f1_score(y_true, y_pred, zero_division=0)), 4),
            roc_auc=round(float(roc_auc_score(y_true, scores)), 4),
            pr_auc=round(float(average_precision_score(y_true, scores)), 4),
            true_positives=int(tp),
            false_positives=int(fp),
            true_negatives=int(tn),
            false_negatives=int(fn),
            threshold=self.threshold,
        )

    def _evaluate_transaction_model(self) -> ModelEvaluationMetrics:
        X_eval, y_true = generate_transaction_holdout_data(seed=1337)
        return self._evaluate_model(
            self.tx_pipeline,
            X_eval,
            y_true,
            self.tx_baseline_mean,
            self.tx_baseline_std,
            self.tx_training_samples,
        )

    def _evaluate_provider_model(self) -> ModelEvaluationMetrics:
        X_eval, y_true = generate_provider_holdout_data(seed=1337)
        return self._evaluate_model(
            self.prov_pipeline,
            X_eval,
            y_true,
            self.prov_baseline_mean,
            self.prov_baseline_std,
            self.prov_training_samples,
        )

    def get_model_info(self) -> ModelInfoResponse:
        baseline_stats: Dict[str, Dict[str, float]] = {}
        for idx, name in enumerate(TRANSACTION_FEATURE_NAMES):
            baseline_stats[name] = {
                "mean": round(float(self.tx_baseline_mean[idx]), 4),
                "std": round(float(self.tx_baseline_std[idx]), 4),
            }
        return ModelInfoResponse(
            service=settings.service_name,
            version=settings.service_version,
            model_version=self.model_version,
            algorithm="Scikit-learn StandardScaler + IsolationForest with calibrated z-score attribution",
            transaction_features=list(TRANSACTION_FEATURE_NAMES),
            provider_features=list(PROVIDER_FEATURE_NAMES),
            advisory_only=True,
            transaction_metrics=self.transaction_metrics,
            provider_metrics=self.provider_metrics,
            limitations=list(MODEL_LIMITATIONS),
            baseline_stats=baseline_stats,
        )
