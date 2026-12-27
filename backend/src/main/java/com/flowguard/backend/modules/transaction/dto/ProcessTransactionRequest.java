package com.flowguard.backend.modules.transaction.dto;

import com.flowguard.backend.modules.provider.spi.SimulationScenario;

/**
 * Optional request body when dispatching a transaction through a simulated payment provider,
 * allowing controlled failure/timeout/pending simulation.
 */
public record ProcessTransactionRequest(
        SimulationScenario simulationScenario) {
}
