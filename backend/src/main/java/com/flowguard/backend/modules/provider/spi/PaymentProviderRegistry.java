package com.flowguard.backend.modules.provider.spi;

import com.flowguard.backend.common.exception.ProviderUnavailableException;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Resolves the appropriate {@link PaymentProvider} SPI implementation for a given
 * configured provider code, enabling pluggable simulated providers.
 */
@Component
public class PaymentProviderRegistry {

    private final List<PaymentProvider> providers;

    public PaymentProviderRegistry(List<PaymentProvider> providers) {
        this.providers = List.copyOf(providers);
    }

    public PaymentProvider resolve(String providerCode) {
        return providers.stream()
                .filter(provider -> provider.supports(providerCode))
                .findFirst()
                .orElseThrow(() -> new ProviderUnavailableException(providerCode));
    }
}
