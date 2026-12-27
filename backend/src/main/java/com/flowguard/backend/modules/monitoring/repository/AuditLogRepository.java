package com.flowguard.backend.modules.monitoring.repository;

import com.flowguard.backend.modules.monitoring.entity.AuditLog;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface AuditLogRepository
        extends JpaRepository<AuditLog, UUID>, JpaSpecificationExecutor<AuditLog> {

    List<AuditLog> findByEntityTypeAndEntityIdOrderByOccurredAtDesc(String entityType, UUID entityId);

    List<AuditLog> findByEntityTypeAndEntityIdOrderByOccurredAtAsc(String entityType, UUID entityId);

    List<AuditLog> findByCorrelationIdOrderByOccurredAtAsc(String correlationId);

    List<AuditLog> findByActorIdOrderByOccurredAtDesc(UUID actorId);
}
