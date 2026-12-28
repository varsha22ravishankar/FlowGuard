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
 * Secure, environment-driven bootstrap initializer for the initial {@code ADMIN} account.
 *
 * <p>Runs ONLY when {@code BOOTSTRAP_ADMIN_USERNAME} and {@code BOOTSTRAP_ADMIN_PASSWORD}
 * are explicitly supplied via environment variables and no account with that username exists
 * yet. Never creates hardcoded default credentials.</p>
 */
@Component
public class AdminBootstrapInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapInitializer.class);

    private final AuthService authService;
    private final UserRepository userRepository;
    private final String username;
    private final String email;
    private final String password;
    private final String fullName;

    public AdminBootstrapInitializer(
            AuthService authService,
            UserRepository userRepository,
            @Value("${flowguard.auth.bootstrap-admin.username:}") String username,
            @Value("${flowguard.auth.bootstrap-admin.email:admin@flowguard.local}") String email,
            @Value("${flowguard.auth.bootstrap-admin.password:}") String password,
            @Value("${flowguard.auth.bootstrap-admin.full-name:FlowGuard Bootstrap Administrator}") String fullName) {
        this.authService = authService;
        this.userRepository = userRepository;
        this.username = username;
        this.email = email;
        this.password = password;
        this.fullName = fullName;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            return;
        }
        String normalizedUsername = username.trim();
        if (userRepository.findByUsername(normalizedUsername).isPresent()) {
            log.info("Bootstrap ADMIN account '{}' already exists; skipping initialization", normalizedUsername);
            return;
        }
        User created = authService.provisionUserInternal(
                normalizedUsername, email.trim().toLowerCase(), password, fullName.trim(), UserRole.ADMIN, "BOOTSTRAP");
        log.info("Initialized bootstrap ADMIN user '{}' (id={})", created.getUsername(), created.getId());
    }
}
