package com.flowguard.backend.modules.auth.service;

import com.flowguard.backend.common.enums.UserRole;
import com.flowguard.backend.modules.auth.entity.User;
import com.flowguard.backend.modules.auth.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Secure, environment-driven bootstrap initializer for the first {@code ADMIN} account.
 *
 * <p><strong>Security invariants:</strong></p>
 * <ul>
 *   <li>Disabled by default in production ({@code flowguard.auth.bootstrap-admin.enabled=false});
 *       enabled for local development via {@code application-dev.yml} or explicit env override.</li>
 *   <li>Requires explicit {@code BOOTSTRAP_ADMIN_USERNAME} and {@code BOOTSTRAP_ADMIN_PASSWORD}
 *       (&ge; 8 characters) from environment variables — never hardcodes default credentials.</li>
 *   <li>Idempotent across restarts: skips silently if the username or email already exists.</li>
 *   <li>Never logs password values.</li>
 * </ul>
 */
@Component
public class AdminBootstrapInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapInitializer.class);
    private static final int MIN_PASSWORD_LENGTH = 8;

    private final AuthService authService;
    private final UserRepository userRepository;
    private final boolean enabled;
    private final String username;
    private final String email;
    private final String password;
    private final String fullName;

    public AdminBootstrapInitializer(
            AuthService authService,
            UserRepository userRepository,
            @Value("${flowguard.auth.bootstrap-admin.enabled:false}") boolean enabled,
            @Value("${flowguard.auth.bootstrap-admin.username:}") String username,
            @Value("${flowguard.auth.bootstrap-admin.email:admin@flowguard.local}") String email,
            @Value("${flowguard.auth.bootstrap-admin.password:}") String password,
            @Value("${flowguard.auth.bootstrap-admin.full-name:FlowGuard Bootstrap Administrator}") String fullName) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.enabled = enabled;
        this.username = username;
        this.email = email;
        this.password = password;
        this.fullName = fullName;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }

        boolean hasUsername = username != null && !username.isBlank();
        boolean hasPassword = password != null && !password.isBlank();

        if (!hasUsername && !hasPassword) {
            if (userRepository.findByRoleAndActiveTrue(UserRole.ADMIN).isEmpty()) {
                log.warn(
                        "No active ADMIN user exists. To bootstrap a local development ADMIN, set "
                                + "BOOTSTRAP_ADMIN_USERNAME and BOOTSTRAP_ADMIN_PASSWORD (>= {} chars) in .env and restart.",
                        MIN_PASSWORD_LENGTH);
            }
            return;
        }

        if (!hasUsername || !hasPassword) {
            throw new IllegalStateException(
                    "Both BOOTSTRAP_ADMIN_USERNAME and BOOTSTRAP_ADMIN_PASSWORD must be provided together");
        }
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException(
                    "BOOTSTRAP_ADMIN_PASSWORD must be at least " + MIN_PASSWORD_LENGTH + " characters");
        }

        String normalizedUsername = username.trim();
        String normalizedEmail = (email != null && !email.isBlank())
                ? email.trim().toLowerCase()
                : normalizedUsername.toLowerCase() + "@flowguard.local";

        if (userRepository.findByUsername(normalizedUsername).isPresent()
                || userRepository.findByEmail(normalizedEmail).isPresent()) {
            log.info("Bootstrap ADMIN account '{}' already exists; skipping initialization", normalizedUsername);
            return;
        }

        User created = authService.provisionUserInternal(
                normalizedUsername, normalizedEmail, password, fullName.trim(), UserRole.ADMIN, "BOOTSTRAP");
        log.info(
                "Initialized bootstrap ADMIN user '{}' (email={}, id={})",
                created.getUsername(),
                created.getEmail(),
                created.getId());
    }
}
