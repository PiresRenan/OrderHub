package io.github.piresrenan.orderhub.catalog.adapter.out.persistence.postgresql;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import io.github.piresrenan.orderhub.catalog.adapter.out.transaction.postgresql.PostgreSqlCatalogAdminTransactionExecutor;
import io.github.piresrenan.orderhub.catalog.application.port.in.administration.CatalogAdminContext;
import io.github.piresrenan.orderhub.catalog.application.port.in.administration.CatalogProductMetadata;
import io.github.piresrenan.orderhub.catalog.application.port.in.administration.CatalogVariantMetadata;
import io.github.piresrenan.orderhub.catalog.application.service.CatalogAdministrationReadService;
import io.github.piresrenan.orderhub.catalog.application.service.CatalogAdministrationService;
import io.github.piresrenan.orderhub.support.PostgreSqlTestConfiguration;

/**
 * Why: a read-only administrative route has no reason to block a writer of the same row.
 * Covers: the Product and Variant reads and the Variant list, with the table lock that a row lock request leaves
 * visible in {@code pg_locks}, and the write path that must keep its lock.
 * Prevents: {@code FOR SHARE} on routes that only read (#72).
 */
@SpringBootTest
@Import(PostgreSqlTestConfiguration.class)
@TestPropertySource(properties = {"orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256"})
class PostgreSqlCatalogReadLocksTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;

    @Test
    void pureReadsTakeNoRowLockAndTheWritePathStillDoes() {
        var tx = new TransactionTemplate(manager);
        var repository = new PostgreSqlCatalogAdministrationRepository(jdbc, tx);
        var boundary = new PostgreSqlCatalogAdminTransactionExecutor(tx);
        var service = new CatalogAdministrationService((a, p) -> { }, repository, boundary, Clock.systemUTC());
        var reads = new CatalogAdministrationReadService((a, p) -> { }, repository, boundary);
        var actor = new CatalogAdminContext(UUID.randomUUID(), UUID.randomUUID(), "read-locks");
        var product = UUID.randomUUID();
        var variant = UUID.randomUUID();
        service.createProduct(actor, product, new CatalogProductMetadata("Product", "product-read-locks", null, null));
        service.createVariant(actor, product, variant, new CatalogVariantMetadata("SKU-READ-LOCKS", null, null, null, List.of()));

        for (var table : new String[] {"catalog.products", "catalog.product_variants"}) {
            var read = tx.execute(status -> {
                service.product(actor, product);
                service.variant(actor, variant);
                reads.variants(actor, product, null, 10);
                return rowLocks(table);
            });
            assertThat(read).as("row lock requests on %s after the reads", table).isZero();
        }

        var write = tx.execute(status -> {
            repository.product(actor.tenantId(), product, false);
            return rowLocks("catalog.products");
        });
        assertThat(write).as("row lock requests of the write path").isPositive();
    }

    private int rowLocks(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE pid = pg_backend_pid() AND relation = ?::regclass "
                + "AND mode IN ('RowShareLock', 'RowExclusiveLock')", Integer.class, table);
    }
}
