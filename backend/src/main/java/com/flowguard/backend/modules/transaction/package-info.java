/**
 * Transaction module — owns financial transaction aggregate state, validated lifecycle
 * transitions, and transaction read/write APIs.
 *
 * <p>Architectural boundary: external modules interact with this module through its
 * public service/API contracts rather than directly accessing its repositories.</p>
 */
package com.flowguard.backend.modules.transaction;
