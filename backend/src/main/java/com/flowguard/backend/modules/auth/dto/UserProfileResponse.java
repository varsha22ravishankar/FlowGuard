package com.flowguard.backend.modules.auth.dto;

import com.flowguard.backend.common.enums.UserRole;
import com.flowguard.backend.modules.auth.entity.User;
import java.time.Instant;
import java.util.UUID;

public record UserProfileResponse(
        UUID id,
        String username,
        String email,
        String fullName,
        UserRole role,
        boolean active,
        Instant lastLoginAt) {

    public static UserProfileResponse fromEntity(User user) {
        return new UserProfileResponse(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.isActive(),
                user.getLastLoginAt());
    }
}
