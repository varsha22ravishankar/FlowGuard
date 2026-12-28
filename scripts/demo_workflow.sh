#!/usr/bin/env bash
# ==============================================================================
# FlowGuard End-to-End Demonstration Workflow (Simulated Transactions Only)
#
# Demonstrates:
#   1. Platform health & simulated provider registration
#   2. Idempotent transaction creation, duplicate replay & conflict protection
#   3. Successful simulated payment dispatch
#   4. Timeout handling -> safe provider verification -> zero duplicate charge
#   5. Controlled failure retries -> Dead Letter Queue capture
#   6. Reconciliation run & discrepancy visibility
#   7. Advisory AI anomaly scoring + Kafka Transactional Outbox relay
#
# Usage:
#   ./scripts/demo_workflow.sh [BACKEND_BASE_URL]
#   Default BACKEND_BASE_URL: http://localhost:8080
# ==============================================================================

set -euo pipefail

BASE_URL="${1:-http://localhost:8080}"
PROVIDER_CODE="UPI_DEMO_$(date +%s)"
IDEM_KEY="demo-idem-$(date +%s)"

echo "========================================================================"
echo " FlowGuard Live Demonstration Workflow (Simulated Providers Only)"
echo " Target Backend: ${BASE_URL}"
echo "========================================================================"

echo ""
echo "[1/7] Checking Backend Health & OpenAPI Readiness..."
curl -fsS "${BASE_URL}/api/v1/health" | python3 -m json.tool

echo ""
echo "[2/7] Registering Simulated Payment Provider (${PROVIDER_CODE})..."
curl -fsS -X POST "${BASE_URL}/api/v1/providers" \
  -H "Content-Type: application/json" \
  -d "{
    \"code\": \"${PROVIDER_CODE}\",
    \"name\": \"FlowGuard Demo Simulated UPI\",
    \"status\": \"ACTIVE\",
    \"baseLatencyMs\": 180,
    \"failureRate\": 0.05,
    \"timeoutRate\": 0.02,
    \"maxRetryAttempts\": 2
  }" | python3 -m json.tool

echo ""
echo "[3/7] Creating Transaction with Idempotency-Key (${IDEM_KEY}) & Testing Replay..."
TX1_JSON=$(curl -fsS -X POST "${BASE_URL}/api/v1/transactions" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: ${IDEM_KEY}" \
  -d "{
    \"amount\": 1250.00,
    \"currency\": \"INR\",
    \"providerCode\": \"${PROVIDER_CODE}\",
    \"payerIdentifier\": \"demo.alice@simupi\",
    \"payeeIdentifier\": \"demo.merchant@simupi\",
    \"metadata\": {\"channel\": \"demo-script\"}
  }")
TX1_ID=$(echo "${TX1_JSON}" | python3 -c "import sys, json; print(json.load(sys.stdin)['data']['id'])")
echo "Created TX1_ID=${TX1_ID}"

echo "Replaying identical request with same Idempotency-Key (expecting Idempotency-Replayed: true)..."
curl -fsS -i -X POST "${BASE_URL}/api/v1/transactions" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: ${IDEM_KEY}" \
  -d "{
    \"amount\": 1250.00,
    \"currency\": \"INR\",
    \"providerCode\": \"${PROVIDER_CODE}\",
    \"payerIdentifier\": \"demo.alice@simupi\",
    \"payeeIdentifier\": \"demo.merchant@simupi\",
    \"metadata\": {\"channel\": \"demo-script\"}
  }" | head -n 15

echo ""
echo "Processing TX1 with simulated SUCCESS..."
curl -fsS -X POST "${BASE_URL}/api/v1/transactions/${TX1_ID}/process" \
  -H "Content-Type: application/json" \
  -d '{"simulationScenario": "SUCCESS"}' | python3 -m json.tool

echo ""
echo "[4/7] Testing Timeout Safety (TIMEOUT_THEN_SUCCESS -> Verify -> SUCCESS without blind retry)..."
TX2_ID=$(curl -fsS -X POST "${BASE_URL}/api/v1/transactions" \
  -H "Content-Type: application/json" \
  -d "{
    \"amount\": 750.00,
    \"currency\": \"INR\",
    \"providerCode\": \"${PROVIDER_CODE}\",
    \"payerIdentifier\": \"demo.bob@simupi\",
    \"payeeIdentifier\": \"demo.merchant@simupi\"
  }" | python3 -c "import sys, json; print(json.load(sys.stdin)['data']['id'])")

curl -fsS -X POST "${BASE_URL}/api/v1/transactions/${TX2_ID}/process" \
  -H "Content-Type: application/json" \
  -d '{"simulationScenario": "TIMEOUT_THEN_SUCCESS"}' | python3 -m json.tool

echo "Running safe controlled recovery (verifies provider ledger before any retry)..."
curl -fsS -X POST "${BASE_URL}/api/v1/recovery/transactions/${TX2_ID}/recover?ignoreBackoffWindow=true" | python3 -m json.tool

echo ""
echo "[5/7] Testing Controlled Retries -> Dead Letter Queue Exhaustion..."
TX3_ID=$(curl -fsS -X POST "${BASE_URL}/api/v1/transactions" \
  -H "Content-Type: application/json" \
  -d "{
    \"amount\": 320.00,
    \"currency\": \"INR\",
    \"providerCode\": \"${PROVIDER_CODE}\",
    \"payerIdentifier\": \"demo.carol@simupi\",
    \"payeeIdentifier\": \"demo.merchant@simupi\"
  }" | python3 -c "import sys, json; print(json.load(sys.stdin)['data']['id'])")

curl -fsS -X POST "${BASE_URL}/api/v1/transactions/${TX3_ID}/process" \
  -H "Content-Type: application/json" \
  -d '{"simulationScenario": "FAILURE"}' >/dev/null
curl -fsS -X POST "${BASE_URL}/api/v1/recovery/transactions/${TX3_ID}/recover?simulationScenario=FAILURE&ignoreBackoffWindow=true" >/dev/null
curl -fsS -X POST "${BASE_URL}/api/v1/recovery/transactions/${TX3_ID}/recover?simulationScenario=FAILURE&ignoreBackoffWindow=true" | python3 -m json.tool

echo ""
echo "[6/7] Running Reconciliation & Advisory AI Anomaly Analysis..."
curl -fsS -X POST "${BASE_URL}/api/v1/reconciliation/run" \
  -H "Content-Type: application/json" \
  -d "{\"providerCode\": \"${PROVIDER_CODE}\", \"actor\": \"DEMO_OPERATOR\"}" | python3 -m json.tool

curl -fsS -X POST "${BASE_URL}/api/v1/alerts/analyze/transaction/${TX3_ID}" | python3 -m json.tool
curl -fsS -X POST "${BASE_URL}/api/v1/alerts/analyze/provider/${PROVIDER_CODE}" | python3 -m json.tool

echo ""
echo "[7/7] Relaying Transactional Outbox to Kafka & Fetching Dashboard KPIs..."
curl -fsS -X POST "${BASE_URL}/api/v1/messaging/outbox/relay" | python3 -m json.tool
curl -fsS "${BASE_URL}/api/v1/messaging/status" | python3 -m json.tool

echo ""
echo "Demo complete! Open Swagger UI at ${BASE_URL}/swagger-ui.html or Console at http://localhost:3000"
