/**
 * Recovery module — classifies transient vs. terminal failures and orchestrates
 * controlled exponential-backoff retries while preventing blind retries on ambiguous
 * provider outcomes.
 */
package com.flowguard.backend.modules.recovery;
