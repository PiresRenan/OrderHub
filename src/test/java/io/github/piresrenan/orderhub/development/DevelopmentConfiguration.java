package io.github.piresrenan.orderhub.development;

import javax.sql.DataSource;

import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import io.github.piresrenan.orderhub.authorization.application.port.in.administration.MutateAdministrativeGrantUseCase;
import io.github.piresrenan.orderhub.catalog.application.service.CatalogAdministrationService;
import io.github.piresrenan.orderhub.catalog.application.service.CatalogCategoryAdministrationService;
import io.github.piresrenan.orderhub.catalog.application.service.CatalogPricingAdministrationService;
import io.github.piresrenan.orderhub.customers.application.port.in.linking.CustomerAccountLinkingUseCase;
import io.github.piresrenan.orderhub.inventory.application.port.in.RecordInventoryMovementUseCase;
import io.github.piresrenan.orderhub.inventory.application.service.InventoryAdministrationReadService;
import io.github.piresrenan.orderhub.inventory.application.service.InventoryPolicyAdministrationService;
import io.github.piresrenan.orderhub.orders.application.port.in.CreateCustomerOrderUseCase;
import io.github.piresrenan.orderhub.support.DatabaseAccounts;
import io.github.piresrenan.orderhub.support.StatementCountingDataSource;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.OrganizationAdministrationUseCase;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformOrganizationUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.PlatformTenantUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.ResolveOrCreateExternalUserUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.ColdStartStaffProvisioningUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.ConsumeStaffProvisioningUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.ManageStaffProvisioningUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.ManageTenantMembershipUseCase;

/** Explicit import only: Spring Boot excludes @TestConfiguration from ordinary component scanning. */
@TestConfiguration(proxyBeanMethods = false)
public class DevelopmentConfiguration {

    /**
     * Owns the actual pool so alternate Hikari/JNDI configuration cannot redirect fixture connections. The
     * application connects as the production application account, never as the schema owner or an administrator,
     * so every operation the end-to-end suites perform proves the privilege matrix of that account.
     */
    @Bean
    com.zaxxer.hikari.HikariDataSource developmentDataSource(PostgreSQLContainer database, Environment environment) {
        var source = new com.zaxxer.hikari.HikariDataSource();
        source.setJdbcUrl(database.getJdbcUrl());
        source.setUsername(DatabaseAccounts.APP);
        source.setPassword(DatabaseAccounts.APP_PASSWORD);
        // Only the two production limits that the proofs need: binding the whole prefix would also take a URL.
        source.setMaximumPoolSize(
                environment.getRequiredProperty("spring.datasource.hikari.maximum-pool-size", Integer.class));
        source.setConnectionTimeout(
                environment.getRequiredProperty("spring.datasource.hikari.connection-timeout", Long.class));
        return source;
    }

    /**
     * Counts the statements of every request the application serves, for the bounded-work proofs. The counting
     * wrapper replaces the pool bean after creation, so the pool itself stays the one this class owns.
     */
    @Bean
    static org.springframework.beans.factory.config.BeanPostProcessor statementCountingPostProcessor() {
        return new org.springframework.beans.factory.config.BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                return "developmentDataSource".equals(name) && bean instanceof DataSource source
                        ? new StatementCountingDataSource(source) : bean;
            }
        };
    }

    /** Seeds once per fresh owned database; a failure aborts startup and disposes the whole fixture. */
    @Bean
    ApplicationRunner developmentSeed(DevelopmentIssuer issuer, PostgreSQLContainer database, DataSource dataSource,
            ResolveOrCreateExternalUserUseCase users, MutateAdministrativeGrantUseCase grants,
            PlatformOrganizationUseCase organizations, OrganizationAdministrationUseCase placements,
            PlatformTenantUseCase tenants, ColdStartStaffProvisioningUseCase coldStart,
            ConsumeStaffProvisioningUseCase staffConsumption, ManageStaffProvisioningUseCase staffProvisioning,
            ManageTenantMembershipUseCase memberships, CatalogAdministrationService catalog,
            CatalogCategoryAdministrationService categories, CatalogPricingAdministrationService pricing,
            InventoryPolicyAdministrationService inventoryPolicy, RecordInventoryMovementUseCase movements,
            InventoryAdministrationReadService inventoryRead, CustomerAccountLinkingUseCase linking,
            io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerDirectoryUseCase directory,
            CreateCustomerOrderUseCase orders) {
        return args -> {
            try (var connection = dataSource.getConnection()) {
                if (!connection.getMetaData().getURL().equals(database.getJdbcUrl())) {
                    throw new IllegalStateException("Development fixture requires its owned disposable database");
                }
            }
            // Each owner commits its own legitimate transaction before the next authorization snapshot.
            // The owned database is discarded if any later step fails; no incomplete fixture is advertised.
            var boundaries = new DevelopmentSeedScenario.Boundaries(users, grants, organizations, placements, tenants,
                    coldStart, staffConsumption, staffProvisioning, memberships, catalog, categories, pricing,
                    inventoryPolicy, movements, inventoryRead, linking, directory, orders);
            // The schema owner connection is for what no application operation does.
            issuer.ready(new DevelopmentSeedScenario(boundaries, issuer, ownerJdbc(database)).apply());
        };
    }

    /** Template connected as the schema owner: only for fixture rows and assertions, never for the application. */
    static JdbcTemplate ownerJdbc(PostgreSQLContainer database) {
        return new JdbcTemplate(new DriverManagerDataSource(database.getJdbcUrl(), DatabaseAccounts.OWNER,
                DatabaseAccounts.OWNER_PASSWORD));
    }
}
