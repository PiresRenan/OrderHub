package io.github.piresrenan.orderhub.customers.application.port.in.directory;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The Customers of a Tenant. Every operation checks the actor's current authority before it touches a Customer. */
public interface CustomerDirectoryUseCase {

    /**
     * Creates the Customer under the identifier and reference the caller chose, or confirms the existing one.
     *
     * @param actor authenticated actor, required to hold CUSTOMERS_MANAGE
     * @param tenantId Tenant of the Customer
     * @param customerId client-chosen identifier
     * @param reference the Tenant's code for the Customer
     * @param correlationId attribution of the evidence
     * @return the Customer and whether this call created it
     * @throws CustomerStateConflictException when the Customer exists with another reference
     * @throws CustomerReferenceInUseException when another Customer of the Tenant has the reference
     */
    Established establish(UUID actor, UUID tenantId, UUID customerId, String reference, UUID correlationId);

    /**
     * Reads one Customer.
     *
     * @param actor authenticated actor, required to hold CUSTOMERS_VIEW
     * @param tenantId Tenant of the Customer
     * @param customerId requested Customer
     * @return the Customer
     * @throws CustomerNotFoundException when the Tenant has no such Customer
     */
    Customer view(UUID actor, UUID tenantId, UUID customerId);

    /**
     * Lists Customers by identifier.
     *
     * @param actor authenticated actor, required to hold CUSTOMERS_VIEW
     * @param tenantId Tenant to list
     * @param afterId exclusive cursor, or null
     * @param reference exact reference to find, or null; not combined with a cursor
     * @param limit page size, 1 to 100
     * @return one page
     */
    Page list(UUID actor, UUID tenantId, UUID afterId, String reference, int limit);

    /**
     * A Customer as the company sees it.
     *
     * @param customerId identifier
     * @param reference the Tenant's code
     * @param createdAt creation instant
     * @param accountLinked whether a User account is linked to it
     */
    record Customer(UUID customerId, String reference, Instant createdAt, boolean accountLinked) {
    }

    /**
     * Outcome of an establishment.
     *
     * @param customer the Customer
     * @param created whether this call created it
     */
    record Established(Customer customer, boolean created) {
    }

    /**
     * One page of Customers.
     *
     * @param items Customers of the page
     * @param nextAfterId cursor of the next page, or null at the end
     */
    record Page(List<Customer> items, UUID nextAfterId) {
    }
}
