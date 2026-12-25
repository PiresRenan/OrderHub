package io.github.piresrenan.orderhub.customers.application.port.in;

import java.util.List;
import java.util.UUID;

import org.springframework.modulith.NamedInterface;

/**
 * Lists the Customer accounts linked to one User inside one Tenant.
 */
@NamedInterface("account-binding")
public interface ListOwnCustomerAccountsUseCase {

    /** Most accounts returned. */
    int MAXIMUM_ACCOUNTS = 100;

    /** One Customer the User is linked to. */
    @NamedInterface("account-binding")
    record Account(UUID customerId, String reference) {
    }

    /**
     * Returns at most {@link #MAXIMUM_ACCOUNTS} accounts of the User in the Tenant, ordered by Customer identifier.
     * The caller has already established that the User is an active member of the Tenant.
     */
    List<Account> accounts(UUID tenantId, UUID userId);
}
