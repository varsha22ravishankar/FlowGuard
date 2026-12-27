package com.flowguard.backend.modules.auth.repository;

import com.flowguard.backend.common.enums.UserRole;
import com.flowguard.backend.modules.auth.entity.User;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByUsername(String username);

    Optional<User> findByEmail(String email);

    List<User> findByRoleAndActiveTrue(UserRole role);
}
