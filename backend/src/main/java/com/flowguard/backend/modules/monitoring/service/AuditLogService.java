package com.flowguard.backend.modules.monitoring.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.response.PagedResponse;
import com.flowguard.backend.modules.auth.context.AuditActorResolver;
import com.flowguard.backend.modules.auth.entity.User;
import com.flowguard.backend.modules.auth.repository.UserRepository;
import com.flowguard.backend.modules.monitoring.dto.AuditLogResponse;
import com.flowguard.backend.modules.monitoring.entity.AuditLog;
import com.flowguard.backend.modules.monitoring.repository.AuditLogRepository;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only application audit log service. Exposes only append ({@link #record}) and
 * read/search operations; audit records are never updated or deleted.
 */
@Service
public class AuditLogService {

    private final AuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    public AuditLogService(
            AuditLogRepository auditLogRepository,
            UserRepository userRepository,
            ObjectMapper objectMapper) {
        this.auditLogRepository = auditLogRepository;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public AuditLog record(
            String actorIdentifier,
            String action,
            String entityType,
            UUID entityId,
            String correlationId,
            Map<String, Object> details,
            Instant occurredAt) {
        UUID authUserId = AuditActorResolver.resolveAuthenticatedUserId();
        User actorUser = authUserId != null ? userRepository.getReferenceById(authUserId) : null;
        String effectiveActor = AuditActorResolver.resolveApiActor(
                (actorIdentifier != null && !actorIdentifier.isBlank()) ? actorIdentifier.trim() : "SYSTEM");
        String serializedDetails = serializeDetails(details);

        AuditLog entry = new AuditLog(
                actorUser,
                effectiveActor,
                action,
                entityType,
                entityId,
                correlationId,
                null,
                serializedDetails,
                occurredAt);
        return auditLogRepository.save(entry);
    }

    @Transactional(readOnly = true)
    public List<AuditLogResponse> getAuditHistoryForEntity(String entityType, UUID entityId) {
        return auditLogRepository
                .findByEntityTypeAndEntityIdOrderByOccurredAtAsc(entityType, entityId)
                .stream()
                .map(AuditLogResponse::fromEntity)
                .toList();
    }

    @Transactional(readOnly = true)
    public PagedResponse<AuditLogResponse> searchAuditLogs(
            String entityType,
            UUID entityId,
            String action,
            String correlationId,
            String actorIdentifier,
            int page,
            int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), 100);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "occurredAt"));

        Specification<AuditLog> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (entityType != null && !entityType.isBlank()) {
                predicates.add(cb.equal(root.get("entityType"), entityType.trim()));
            }
            if (entityId != null) {
                predicates.add(cb.equal(root.get("entityId"), entityId));
            }
            if (action != null && !action.isBlank()) {
                predicates.add(cb.equal(root.get("action"), action.trim()));
            }
            if (correlationId != null && !correlationId.isBlank()) {
                predicates.add(cb.equal(root.get("correlationId"), correlationId.trim()));
            }
            if (actorIdentifier != null && !actorIdentifier.isBlank()) {
                predicates.add(cb.equal(root.get("actorIdentifier"), actorIdentifier.trim()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        Page<AuditLogResponse> result = auditLogRepository.findAll(spec, pageable)
                .map(AuditLogResponse::fromEntity);
        return PagedResponse.from(result);
    }

    private String serializeDetails(Map<String, Object> details) {
        if (details == null || details.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize audit log details", ex);
        }
    }
}
