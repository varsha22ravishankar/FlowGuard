package com.flowguard.backend.modules.provider.repository;

import com.flowguard.backend.common.enums.ProviderStatus;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentProviderRepository extends JpaRepository<PaymentProvider, UUID> {

    Optional<PaymentProvider> findByCode(String code);

    List<PaymentProvider> findByStatusAndActiveTrue(ProviderStatus status);
}
