package io.github.piresrenan.orderhub.storefront.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import io.github.piresrenan.orderhub.authorization.application.port.in.AuthorizeCustomerOwnedResourceActionUseCase;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ReadBasePricesUseCase;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ReadSellableVariantCandidatesUseCase;
import io.github.piresrenan.orderhub.customers.application.port.in.ListOwnCustomerAccountsUseCase;
import io.github.piresrenan.orderhub.customers.application.port.in.ResolveCustomerAccountBindingUseCase;
import io.github.piresrenan.orderhub.inventory.application.port.in.ReadUnitAvailabilityUseCase;
import io.github.piresrenan.orderhub.storefront.application.port.in.ReadStorefrontUseCase;
import io.github.piresrenan.orderhub.storefront.application.service.ReadStorefrontService;

/** Composes the storefront reads. */
@Configuration(proxyBeanMethods = false)
public class StorefrontConfiguration {

    @Bean
    ReadStorefrontUseCase readStorefrontUseCase(ResolveCustomerAccountBindingUseCase bindings,
            ListOwnCustomerAccountsUseCase accounts, AuthorizeCustomerOwnedResourceActionUseCase authorization,
            ReadSellableVariantCandidatesUseCase candidates, ReadBasePricesUseCase prices,
            ReadUnitAvailabilityUseCase availability) {
        return new ReadStorefrontService(bindings, accounts, authorization, candidates, prices, availability);
    }
}
