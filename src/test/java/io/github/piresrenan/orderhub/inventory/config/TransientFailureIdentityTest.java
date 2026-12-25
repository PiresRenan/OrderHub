package io.github.piresrenan.orderhub.inventory.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.sql.SQLTransientConnectionException;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.github.piresrenan.orderhub.catalog.adapter.out.persistence.postgresql.PostgreSqlValidateVariantIdentity;
import io.github.piresrenan.orderhub.database.TransientFailures;

/**
 * Why: a variant lock that fails inside a running transaction is not reached by refusing a connection.
 * Covers: the Catalog identity lock and the Inventory translation of its failure.
 * Prevents: a lock wait that ran out on a variant answered as {@code 500} (#72).
 */
class TransientFailureIdentityTest {

    @Test
    void theFailureOfTheVariantLockKeepsItsCauseThroughInventory() {
        var jdbc = new JdbcTemplate() {
            @Override
            public <T> List<T> query(String sql, RowMapper<T> mapper, Object... arguments) {
                throw new CannotGetJdbcConnectionException("synthetic", new SQLTransientConnectionException());
            }
        };
        var validator = new InventoryAdministrationConfiguration()
                .inventoryVariantIdentityValidator(new PostgreSqlValidateVariantIdentity(jdbc));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var failure = catchThrowable(() -> validator.validate(UUID.randomUUID(), UUID.randomUUID()));

            assertThat(TransientFailures.classify(failure).outcome())
                    .isEqualTo(TransientFailures.Outcome.NOT_WRITTEN);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
