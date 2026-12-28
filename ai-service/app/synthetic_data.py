"""Deterministic synthetic dataset generators for FlowGuard anomaly detection.

IMPORTANT:
- Uses strictly synthetic distributions generated via NumPy RNG.
- Never loads, ingests, or simulates real banking accounts, UPI IDs, cards, or PII.
"""

from typing import Tuple
import numpy as np


TRANSACTION_FEATURE_NAMES = [
    "processing_duration_ms",
    "retry_count",
    "provider_failure_frequency",
    "provider_response_time_ms",
    "provider_timeout_frequency",
    "amount_log",
]

PROVIDER_FEATURE_NAMES = [
    "failure_frequency",
    "timeout_frequency",
    "average_response_time_ms",
    "latency_ratio",
    "consecutive_failures",
]


def _generate_normal_transactions(rng: np.random.Generator, count: int) -> np.ndarray:
    """Normal baseline transaction operational telemetry."""
    provider_resp_ms = np.clip(rng.normal(loc=240.0, scale=75.0, size=count), 40.0, 650.0)
    overhead_ms = np.clip(rng.normal(loc=95.0, scale=35.0, size=count), 15.0, 260.0)
    processing_ms = provider_resp_ms + overhead_ms

    retry_count = rng.choice([0, 1], size=count, p=[0.93, 0.07]).astype(float)
    failure_freq = np.clip(rng.beta(a=1.8, b=55.0, size=count), 0.0, 0.10)
    timeout_freq = np.clip(rng.beta(a=1.1, b=85.0, size=count), 0.0, 0.05)

    # Synthetic positive amounts centered around ~250-1200 generic currency units
    amount = np.clip(rng.lognormal(mean=5.6, sigma=0.75, size=count), 5.0, 8000.0)
    amount_log = np.log1p(amount)

    return np.column_stack(
        [
            processing_ms,
            retry_count,
            failure_freq,
            provider_resp_ms,
            timeout_freq,
            amount_log,
        ]
    )


def _generate_anomalous_transactions(rng: np.random.Generator, count: int) -> np.ndarray:
    """Synthetic anomalous transaction operational patterns across 4 regimes."""
    per_regime = max(1, count // 4)
    remainder = count - (per_regime * 4)

    # Regime 1: Unusual processing delays & slow provider response
    n1 = per_regime + remainder
    r1_resp = rng.uniform(2200.0, 9500.0, size=n1)
    r1_proc = r1_resp + rng.uniform(1200.0, 8000.0, size=n1)
    r1_retry = rng.integers(0, 3, size=n1).astype(float)
    r1_fail = np.clip(rng.uniform(0.02, 0.25, size=n1), 0.0, 1.0)
    r1_to = np.clip(rng.uniform(0.05, 0.35, size=n1), 0.0, 1.0)
    r1_amt = np.log1p(rng.lognormal(mean=5.8, sigma=0.8, size=n1))
    regime1 = np.column_stack([r1_proc, r1_retry, r1_fail, r1_resp, r1_to, r1_amt])

    # Regime 2: Abnormal provider failure & timeout surge
    n2 = per_regime
    r2_resp = rng.uniform(700.0, 4500.0, size=n2)
    r2_proc = r2_resp + rng.uniform(400.0, 2500.0, size=n2)
    r2_retry = rng.integers(1, 5, size=n2).astype(float)
    r2_fail = rng.uniform(0.32, 0.90, size=n2)
    r2_to = rng.uniform(0.15, 0.60, size=n2)
    r2_amt = np.log1p(rng.lognormal(mean=5.6, sigma=0.8, size=n2))
    regime2 = np.column_stack([r2_proc, r2_retry, r2_fail, r2_resp, r2_to, r2_amt])

    # Regime 3: Excessive retry storm
    n3 = per_regime
    r3_resp = rng.uniform(450.0, 2200.0, size=n3)
    r3_proc = r3_resp + rng.uniform(1800.0, 9000.0, size=n3)
    r3_retry = rng.integers(3, 9, size=n3).astype(float)
    r3_fail = rng.uniform(0.15, 0.55, size=n3)
    r3_to = rng.uniform(0.05, 0.30, size=n3)
    r3_amt = np.log1p(rng.lognormal(mean=5.9, sigma=0.9, size=n3))
    regime3 = np.column_stack([r3_proc, r3_retry, r3_fail, r3_resp, r3_to, r3_amt])

    # Regime 4: Extreme amount + unusual latency/retries
    n4 = per_regime
    r4_resp = rng.uniform(900.0, 3800.0, size=n4)
    r4_proc = r4_resp + rng.uniform(600.0, 3200.0, size=n4)
    r4_retry = rng.integers(2, 6, size=n4).astype(float)
    r4_fail = rng.uniform(0.08, 0.40, size=n4)
    r4_to = rng.uniform(0.02, 0.25, size=n4)
    r4_amt = np.log1p(rng.uniform(45000.0, 500000.0, size=n4))
    regime4 = np.column_stack([r4_proc, r4_retry, r4_fail, r4_resp, r4_to, r4_amt])

    return np.vstack([regime1, regime2, regime3, regime4])


def generate_transaction_training_data(
    seed: int = 42, normal_count: int = 2000, contamination_count: int = 60
) -> Tuple[np.ndarray, np.ndarray]:
    """Generate synthetic training matrix (mostly normal + mild anomaly contamination)
    alongside clean normal baseline matrix for z-score attribution."""
    rng = np.random.default_rng(seed)
    normal = _generate_normal_transactions(rng, normal_count)
    contaminated = _generate_anomalous_transactions(rng, contamination_count)
    X_train = np.vstack([normal, contaminated])
    rng.shuffle(X_train)
    return X_train, normal


def generate_transaction_holdout_data(
    seed: int = 1337, normal_count: int = 500, anomaly_count: int = 120
) -> Tuple[np.ndarray, np.ndarray]:
    """Generate independent labeled synthetic holdout dataset for evaluation metrics.

    Labels: 0 = normal, 1 = anomaly.
    """
    rng = np.random.default_rng(seed)
    normal = _generate_normal_transactions(rng, normal_count)
    anomalies = _generate_anomalous_transactions(rng, anomaly_count)
    X = np.vstack([normal, anomalies])
    y = np.concatenate([np.zeros(len(normal), dtype=int), np.ones(len(anomalies), dtype=int)])
    return X, y


def _generate_normal_providers(rng: np.random.Generator, count: int) -> np.ndarray:
    failure_freq = np.clip(rng.beta(a=1.5, b=55.0, size=count), 0.0, 0.08)
    timeout_freq = np.clip(rng.beta(a=1.0, b=85.0, size=count), 0.0, 0.04)
    base_latency = rng.uniform(120.0, 320.0, size=count)
    latency_ratio = np.clip(rng.normal(loc=1.05, scale=0.18, size=count), 0.5, 1.75)
    avg_resp_ms = base_latency * latency_ratio
    consecutive_failures = rng.choice([0, 1], size=count, p=[0.92, 0.08]).astype(float)
    return np.column_stack(
        [failure_freq, timeout_freq, avg_resp_ms, latency_ratio, consecutive_failures]
    )


def _generate_anomalous_providers(rng: np.random.Generator, count: int) -> np.ndarray:
    half = count // 2
    other = count - half

    # Abnormal provider failure pattern
    f1 = rng.uniform(0.25, 0.92, size=half)
    t1 = rng.uniform(0.10, 0.55, size=half)
    r1 = rng.uniform(600.0, 3500.0, size=half)
    lr1 = rng.uniform(2.2, 10.0, size=half)
    cf1 = rng.integers(3, 15, size=half).astype(float)
    regime1 = np.column_stack([f1, t1, r1, lr1, cf1])

    # Severe provider latency / timeout degradation
    f2 = rng.uniform(0.12, 0.45, size=other)
    t2 = rng.uniform(0.18, 0.70, size=other)
    r2 = rng.uniform(1800.0, 9500.0, size=other)
    lr2 = rng.uniform(4.5, 22.0, size=other)
    cf2 = rng.integers(2, 10, size=other).astype(float)
    regime2 = np.column_stack([f2, t2, r2, lr2, cf2])

    return np.vstack([regime1, regime2])


def generate_provider_training_data(
    seed: int = 42, normal_count: int = 1200, contamination_count: int = 40
) -> Tuple[np.ndarray, np.ndarray]:
    rng = np.random.default_rng(seed + 100)
    normal = _generate_normal_providers(rng, normal_count)
    contaminated = _generate_anomalous_providers(rng, contamination_count)
    X_train = np.vstack([normal, contaminated])
    rng.shuffle(X_train)
    return X_train, normal


def generate_provider_holdout_data(
    seed: int = 1337, normal_count: int = 300, anomaly_count: int = 80
) -> Tuple[np.ndarray, np.ndarray]:
    rng = np.random.default_rng(seed + 100)
    normal = _generate_normal_providers(rng, normal_count)
    anomalies = _generate_anomalous_providers(rng, anomaly_count)
    X = np.vstack([normal, anomalies])
    y = np.concatenate([np.zeros(len(normal), dtype=int), np.ones(len(anomalies), dtype=int)])
    return X, y
