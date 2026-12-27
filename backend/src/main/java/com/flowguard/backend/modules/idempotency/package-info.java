/**
 * Idempotency module — enforces safe request replay semantics using client-supplied
 * {@code Idempotency-Key} headers, request payload fingerprinting, and conflict detection.
 */
package com.flowguard.backend.modules.idempotency;
