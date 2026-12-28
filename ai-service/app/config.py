"""Environment-driven configuration for FlowGuard AI Anomaly Detection Service."""

from dataclasses import dataclass
import os


@dataclass(frozen=True)
class Settings:
    service_name: str = os.getenv("AI_SERVICE_NAME", "flowguard-ai-anomaly-service")
    service_version: str = os.getenv("AI_SERVICE_VERSION", "1.0.0")
    model_version: str = os.getenv("AI_MODEL_VERSION", "isolation-forest-v1.0-synthetic")
    anomaly_threshold: float = float(os.getenv("AI_ANOMALY_THRESHOLD", "0.65"))
    random_seed: int = int(os.getenv("AI_MODEL_SEED", "42"))
    cors_allowed_origins: tuple = tuple(
        origin.strip()
        for origin in os.getenv(
            "AI_CORS_ALLOWED_ORIGINS", "http://localhost:8080,http://localhost:5173"
        ).split(",")
        if origin.strip()
    )


settings = Settings()
