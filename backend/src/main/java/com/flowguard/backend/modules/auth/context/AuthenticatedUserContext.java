package com.flowguard.backend.modules.auth.context;

import com.flowguard.backend.modules.auth.dto.UserProfileResponse;
import java.util.Optional;

/**
 * Request-scoped ThreadLocal holder populated exclusively from a verified JWT principal
 * by {@code JwtAuthenticationFilter}. Cleared unconditionally in a {@code finally} block.
 */
public final class AuthenticatedUserContext {

    private static final ThreadLocal<UserProfileResponse> CURRENT_USER = new ThreadLocal<>();

    private AuthenticatedUserContext() {
    }

    public static void set(UserProfileResponse user) {
        CURRENT_USER.set(user);
    }

    public static Optional<UserProfileResponse> current() {
        return Optional.ofNullable(CURRENT_USER.get());
    }

    public static void clear() {
        CURRENT_USER.remove();
    }
}
