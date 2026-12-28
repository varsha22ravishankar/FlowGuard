package com.flowguard.backend.modules.auth.context;

import com.flowguard.backend.modules.auth.dto.UserProfileResponse;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves the authoritative actor identity for audit logs and transaction events.
 *
 * <p><strong>Security invariant:</strong> Never trusts client-supplied actor strings from
 * query parameters or request bodies. When a request carries a verified JWT principal,
 * the actor is derived strictly from that principal; otherwise, a clearly labeled system
 * actor constant is used.</p>
 */
public final class AuditActorResolver {

    public static final String UNAUTHENTICATED_API_ACTOR = "SYSTEM_API";

    private AuditActorResolver() {
    }

    /**
     * Resolves actor identifier for API-initiated actions, strictly ignoring untrusted
     * client-supplied actor strings.
     */
    public static String resolveApiActor(String fallbackSystemActor) {
        Optional<UserProfileResponse> user = AuthenticatedUserContext.current();
        if (user.isPresent()) {
            return user.get().username();
        }
        return (fallbackSystemActor != null && !fallbackSystemActor.isBlank())
                ? fallbackSystemActor
                : UNAUTHENTICATED_API_ACTOR;
    }

    public static UUID resolveAuthenticatedUserId() {
        return AuthenticatedUserContext.current().map(UserProfileResponse::id).orElse(null);
    }
}
