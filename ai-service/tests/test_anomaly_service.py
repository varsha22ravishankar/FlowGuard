"""Unit and API tests for FlowGuard AI Anomaly Detection Service."""

from fastapi.testclient import TestClient

from app.main import app


client = TestClient(app)


def test_health_endpoint_reports_up_and_advisory_only():
    response = client.get("/health")
    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "UP"
    assert body["model_ready"] is True
    assert body["advisory_only"] is True


def test_model_info_exposes_strong_synthetic_evaluation_metrics_and_limitations():
    response = client.get("/api/v1/model/info")
    assert response.status_code == 200
    body = response.json()

    assert body["advisory_only"] is True
    assert len(body["limitations"]) >= 4

    tx_metrics = body["transaction_metrics"]
    assert tx_metrics["dataset_type"] == "synthetic_holdout_v1"
    assert tx_metrics["precision"] >= 0.80
    assert tx_metrics["recall"] >= 0.90
    assert tx_metrics["f1_score"] >= 0.85
    assert tx_metrics["roc_auc"] >= 0.95

    prov_metrics = body["provider_metrics"]
    assert prov_metrics["precision"] >= 0.80
    assert prov_metrics["recall"] >= 0.90
    assert prov_metrics["roc_auc"] >= 0.95


def test_normal_transaction_scores_low_and_is_not_anomalous():
    payload = {
        "transaction_id": "11111111-1111-1111-1111-111111111111",
        "reference_code": "FG-TX-NORMAL-001",
        "provider_code": "UPI_SIM_PRIMARY",
        "amount": 320.50,
        "currency": "USD",
        "processing_duration_ms": 310.0,
        "retry_count": 0,
        "provider_failure_frequency": 0.02,
        "provider_response_time_ms": 225.0,
        "provider_timeout_frequency": 0.01,
        "transaction_status": "SUCCESS",
    }

    response = client.post("/api/v1/anomalies/analyze-transaction", json=payload)
    assert response.status_code == 200
    body = response.json()

    assert body["anomalous"] is False
    assert 0.0 <= body["anomaly_score"] < 0.65
    assert body["alert_type"] == "NORMAL_BEHAVIOR"
    assert body["advisory_only"] is True
    assert body["decision_authority"] == "OBSERVABILITY_ONLY_DO_NOT_MUTATE_PAYMENT_STATUS"
    assert len(body["explanations"]) == 6


def test_unusual_processing_delay_is_detected_with_explanations():
    payload = {
        "transaction_id": "22222222-2222-2222-2222-222222222222",
        "reference_code": "FG-TX-DELAY-001",
        "provider_code": "UPI_SIM_PRIMARY",
        "amount": 450.00,
        "currency": "USD",
        "processing_duration_ms": 14500.0,
        "retry_count": 1,
        "provider_failure_frequency": 0.03,
        "provider_response_time_ms": 7200.0,
        "provider_timeout_frequency": 0.04,
        "transaction_status": "SUCCESS",
    }

    response = client.post("/api/v1/anomalies/analyze-transaction", json=payload)
    assert response.status_code == 200
    body = response.json()

    assert body["anomalous"] is True
    assert 0.65 <= body["anomaly_score"] <= 1.0
    assert body["alert_type"] == "UNUSUAL_PROCESSING_DELAY"
    assert body["severity"] in {"MEDIUM", "HIGH", "CRITICAL"}
    assert body["advisory_only"] is True

    top_features = {item["feature"] for item in body["explanations"][:2]}
    assert top_features.intersection({"processing_duration_ms", "provider_response_time_ms"})


def test_abnormal_provider_failure_pattern_on_transaction_is_detected():
    payload = {
        "transaction_id": "33333333-3333-3333-3333-333333333333",
        "reference_code": "FG-TX-FAIL-001",
        "provider_code": "CARD_SIM_DEGRADED",
        "amount": 210.00,
        "currency": "USD",
        "processing_duration_ms": 1800.0,
        "retry_count": 3,
        "provider_failure_frequency": 0.68,
        "provider_response_time_ms": 1350.0,
        "provider_timeout_frequency": 0.31,
        "transaction_status": "FAILED",
    }

    response = client.post("/api/v1/anomalies/analyze-transaction", json=payload)
    assert response.status_code == 200
    body = response.json()

    assert body["anomalous"] is True
    assert body["anomaly_score"] >= 0.78
    assert body["alert_type"] == "ABNORMAL_PROVIDER_FAILURE_PATTERN"
    assert body["severity"] in {"HIGH", "CRITICAL"}


def test_provider_endpoint_distinguishes_healthy_and_degraded_providers():
    healthy = client.post(
        "/api/v1/anomalies/analyze-provider",
        json={
            "provider_code": "UPI_SIM_PRIMARY",
            "failure_frequency": 0.015,
            "timeout_frequency": 0.005,
            "average_response_time_ms": 210.0,
            "base_latency_ms": 200.0,
            "consecutive_failures": 0,
            "total_requests": 240,
        },
    )
    assert healthy.status_code == 200
    assert healthy.json()["anomalous"] is False
    assert healthy.json()["alert_type"] == "PROVIDER_HEALTHY_BEHAVIOR"

    degraded = client.post(
        "/api/v1/anomalies/analyze-provider",
        json={
            "provider_code": "CARD_SIM_OUTAGE",
            "failure_frequency": 0.62,
            "timeout_frequency": 0.28,
            "average_response_time_ms": 3400.0,
            "base_latency_ms": 200.0,
            "consecutive_failures": 7,
            "total_requests": 80,
        },
    )
    assert degraded.status_code == 200
    degraded_body = degraded.json()
    assert degraded_body["anomalous"] is True
    assert degraded_body["anomaly_score"] >= 0.80
    assert degraded_body["alert_type"] == "ABNORMAL_PROVIDER_FAILURE_PATTERN"


def test_batch_analysis_endpoint_scores_mixed_transactions():
    payload = {
        "transactions": [
            {
                "reference_code": "FG-BATCH-OK",
                "provider_code": "UPI_SIM_PRIMARY",
                "amount": 180.0,
                "currency": "USD",
                "processing_duration_ms": 290.0,
                "retry_count": 0,
                "provider_failure_frequency": 0.02,
                "provider_response_time_ms": 200.0,
                "provider_timeout_frequency": 0.01,
            },
            {
                "reference_code": "FG-BATCH-RETRY-STORM",
                "provider_code": "UPI_SIM_PRIMARY",
                "amount": 950.0,
                "currency": "USD",
                "processing_duration_ms": 6200.0,
                "retry_count": 6,
                "provider_failure_frequency": 0.18,
                "provider_response_time_ms": 1100.0,
                "provider_timeout_frequency": 0.05,
            },
        ]
    }

    response = client.post("/api/v1/anomalies/analyze-batch", json=payload)
    assert response.status_code == 200
    body = response.json()
    assert body["total_analyzed"] == 2
    assert body["anomalies_detected"] == 1
    assert body["results"][0]["anomalous"] is False
    assert body["results"][1]["anomalous"] is True


def test_validation_rejects_out_of_range_inputs():
    response = client.post(
        "/api/v1/anomalies/analyze-transaction",
        json={
            "provider_code": "UPI_SIM_PRIMARY",
            "amount": -50.0,
            "currency": "USD",
            "processing_duration_ms": 200.0,
            "retry_count": 0,
            "provider_failure_frequency": 1.5,
            "provider_response_time_ms": 100.0,
        },
    )
    assert response.status_code == 422
