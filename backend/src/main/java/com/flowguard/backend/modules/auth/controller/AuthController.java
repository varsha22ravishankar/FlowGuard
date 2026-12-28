package com.flowguard.backend.modules.auth.controller;

import com.flowguard.backend.common.response.ApiResponse;
import com.flowguard.backend.modules.auth.dto.AuthResponse;
import com.flowguard.backend.modules.auth.dto.LoginRequest;
import com.flowguard.backend.modules.auth.dto.RegisterRequest;
import com.flowguard.backend.modules.auth.dto.UserProfileResponse;
import com.flowguard.backend.modules.auth.service.AuthService;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;
    private final Clock clock;

    public AuthController(AuthService authService, Clock clock) {
        this.authService = authService;
        this.clock = clock;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(authService.register(request), Instant.now(clock)));
    }

    @PostMapping("/admin/users")
    public ResponseEntity<ApiResponse<UserProfileResponse>> provisionUserByAdmin(
            @Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(authService.provisionUserByAdmin(request), Instant.now(clock)));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(authService.login(request), Instant.now(clock)));
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<UserProfileResponse>> me(
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        return ResponseEntity.ok(
                ApiResponse.ok(authService.verifyTokenAndGetProfile(authorization), Instant.now(clock)));
    }
}
