package com.flowguard.backend.modules.transaction.repository;

import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.transaction.dto.TransactionFilterCriteria;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/**
 * Dynamic JPA Criteria specifications for filtering {@link Transaction} records
 * across status, provider, currency, correlation ID, amount range, and creation window.
 */
public final class TransactionSpecifications {

    private TransactionSpecifications() {
    }

    public static Specification<Transaction> fromCriteria(TransactionFilterCriteria criteria) {
        return (root, query, cb) -> {
            if (query != null && !Long.class.equals(query.getResultType())
                    && !long.class.equals(query.getResultType())) {
                root.fetch("paymentProvider", JoinType.INNER);
            }

            if (criteria == null) {
                return cb.conjunction();
            }

            List<Predicate> predicates = new ArrayList<>();

            if (criteria.status() != null) {
                predicates.add(cb.equal(root.get("status"), criteria.status()));
            }

            if (criteria.providerCode() != null && !criteria.providerCode().isBlank()) {
                Join<Transaction, PaymentProvider> providerJoin = root.join("paymentProvider", JoinType.INNER);
                predicates.add(cb.equal(
                        cb.upper(providerJoin.get("code")),
                        criteria.providerCode().trim().toUpperCase()));
            }

            if (criteria.currency() != null && !criteria.currency().isBlank()) {
                predicates.add(cb.equal(
                        cb.upper(root.get("currency")),
                        criteria.currency().trim().toUpperCase()));
            }

            if (criteria.correlationId() != null && !criteria.correlationId().isBlank()) {
                predicates.add(cb.equal(root.get("correlationId"), criteria.correlationId().trim()));
            }

            if (criteria.minAmount() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("amount"), criteria.minAmount()));
            }

            if (criteria.maxAmount() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("amount"), criteria.maxAmount()));
            }

            if (criteria.createdFrom() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), criteria.createdFrom()));
            }

            if (criteria.createdTo() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), criteria.createdTo()));
            }

            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }
}
