package com.flowguard.backend.modules.provider.service;

import com.flowguard.backend.modules.provider.dto.CreatePaymentProviderRequest;
import com.flowguard.backend.modules.provider.dto.PaymentProviderResponse;
import com.flowguard.backend.modules.provider.dto.ProviderHealthResponse;
import com.flowguard.backend.modules.provider.dto.UpdatePaymentProviderRequest;
import java.util.List;

/**
 * Manages simulated payment provider configuration profiles and exposes live provider
 * health and reliability telemetry.
 */
public interface ProviderManagementService {

    PaymentProviderResponse createProvider(CreatePaymentProviderRequest request);

    List<PaymentProviderResponse> listProviders();

    PaymentProviderResponse getProviderByCode(String code);

    PaymentProviderResponse updateProvider(String code, UpdatePaymentProviderRequest request);

    ProviderHealthResponse getProviderHealth(String code);

    List<ProviderHealthResponse> getAllProvidersHealth();
}
