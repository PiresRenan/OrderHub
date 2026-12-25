package io.github.piresrenan.orderhub.support;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Inserts the Customer profile rows a test needs at the current schema. Tests of an older schema version keep the
 * insert of that version.
 */
public final class CustomerProfiles {

    private CustomerProfiles() {
    }

    /**
     * Inserts one profile with a reference derived from its identifier; an existing profile is left as it is.
     *
     * @param jdbc owner connection of the test database
     * @param tenantId Tenant of the profile
     * @param customerId Customer of the profile
     */
    public static void insert(JdbcTemplate jdbc, UUID tenantId, UUID customerId) {
        jdbc.update("INSERT INTO customers.customer_profiles (tenant_id, customer_id, reference) VALUES (?, ?, ?) "
                + "ON CONFLICT (tenant_id, customer_id) DO NOTHING", tenantId, customerId, "TEST-" + customerId);
    }
}
