package io.github.piresrenan.orderhub.customers.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerDirectoryUseCase.Customer;

/** Persistence of Customer profiles and of the evidence of their creation. */
public interface CustomerDirectoryRepository {

    /** Inserts the profile and returns its creation instant; empty when the identifier or the reference is taken. */
    Optional<Instant> insert(UUID tenantId, UUID customerId, String reference);

    /** Reads one Customer of the Tenant. */
    Optional<Customer> find(UUID tenantId, UUID customerId);

    /** Reads, in one statement, up to {@code rows} Customers by identifier after the cursor, or with the reference. */
    List<Customer> page(UUID tenantId, UUID afterId, String reference, int rows);

    /** Appends the evidence of one creation. */
    void appendEstablished(UUID tenantId, UUID customerId, UUID actor, UUID correlationId);
}
