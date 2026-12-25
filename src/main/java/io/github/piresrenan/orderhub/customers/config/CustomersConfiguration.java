package io.github.piresrenan.orderhub.customers.config;

import io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql.PostgreSqlOwnCustomerAccounts;
import io.github.piresrenan.orderhub.customers.application.port.in.ListOwnCustomerAccountsUseCase;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import io.github.piresrenan.orderhub.customers.application.port.in.linking.CustomerAccountLinkingUseCase;
import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerDirectoryUseCase;
import io.github.piresrenan.orderhub.customers.application.service.CustomerDirectoryService;
import io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql.PostgreSqlCustomerDirectoryRepository;
import io.github.piresrenan.orderhub.customers.application.service.CustomerAccountLinkingService;
import io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql.PostgreSqlCustomerLinkProofRepository;
import io.github.piresrenan.orderhub.customers.adapter.out.transaction.spring.SpringCustomerLinkTransactionExecutor;
import io.github.piresrenan.orderhub.workforce.application.port.in.authorization.AuthorizeStaffTenantActionUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.EnsureActiveTenantMembershipUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateUseCase;

import io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql.PostgreSqlCustomerAccountBindingRepository;
import io.github.piresrenan.orderhub.customers.application.port.in.ResolveCustomerAccountBindingUseCase;
import io.github.piresrenan.orderhub.customers.application.port.out.CustomerAccountBindingRepository;
import io.github.piresrenan.orderhub.customers.application.service.ResolveCustomerAccountBindingService;

@Configuration(proxyBeanMethods = false)
public class CustomersConfiguration {

    /** Composes proof, binding and evidence under one bounded REQUIRED transaction. */
    @Bean
    CustomerAccountLinkingUseCase customerAccountLinkingUseCase(
            JdbcTemplate jdbc, PlatformTransactionManager manager, AuthorizeStaffTenantActionUseCase authority,
            IsTenantMembershipOperationallyActiveUseCase memberships, EnsureActiveTenantMembershipUseCase ensureMembership,
            FindTenantOperationalStateUseCase tenants) {
        var transaction = new TransactionTemplate(manager);
        transaction.setTimeout(15);
        return new CustomerAccountLinkingService(
                new PostgreSqlCustomerLinkProofRepository(jdbc),
                new SpringCustomerLinkTransactionExecutor(transaction),
                authority, memberships, ensureMembership, tenants);
    }

    /** Composes Customer creation and its evidence under one bounded REQUIRED transaction. */
    @Bean
    CustomerDirectoryUseCase customerDirectoryUseCase(JdbcTemplate jdbc, PlatformTransactionManager manager,
            AuthorizeStaffTenantActionUseCase authority, IsTenantMembershipOperationallyActiveUseCase memberships,
            FindTenantOperationalStateUseCase tenants) {
        var transaction = new TransactionTemplate(manager);
        transaction.setTimeout(15);
        return new CustomerDirectoryService(new PostgreSqlCustomerDirectoryRepository(jdbc),
                new SpringCustomerLinkTransactionExecutor(transaction), authority, memberships, tenants);
    }

    @Bean
    CustomerAccountBindingRepository customerAccountBindingRepository(
            JdbcTemplate jdbcTemplate) {

        return new PostgreSqlCustomerAccountBindingRepository(
                jdbcTemplate);
    }

    @Bean
    ResolveCustomerAccountBindingUseCase resolveCustomerAccountBindingUseCase(
            CustomerAccountBindingRepository repository) {

        return new ResolveCustomerAccountBindingService(
                repository);
    }

    @Bean
    ListOwnCustomerAccountsUseCase listOwnCustomerAccountsUseCase(JdbcTemplate jdbcTemplate) {
        return new PostgreSqlOwnCustomerAccounts(jdbcTemplate);
    }

    /** One bounded pass of the purge of Customer account link proofs (ADR-0033). */
    @Bean
    io.github.piresrenan.orderhub.customers.application.port.in.PurgeExpiredCustomerLinkProofsUseCase purgeExpiredCustomerLinkProofsUseCase(JdbcTemplate jdbc) {
        return new io.github.piresrenan.orderhub.customers.application.service.CustomerLinkProofPurgeService(
                new io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql.PostgreSqlExpiredCustomerLinkProofRepository(jdbc), 500, 20);
    }

    /** On unless switched off: the purge is a retention duty. The one-shot commands switch it off. */
    @Bean
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
            name = "orderhub.customers.proof-purge.enabled", havingValue = "true", matchIfMissing = true)
    io.github.piresrenan.orderhub.customers.adapter.in.scheduling.CustomerLinkProofPurgeTrigger customerLinkProofPurgeTrigger(
            io.github.piresrenan.orderhub.customers.application.port.in.PurgeExpiredCustomerLinkProofsUseCase purge,
            org.springframework.beans.factory.ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meters) {
        return new io.github.piresrenan.orderhub.customers.adapter.in.scheduling.CustomerLinkProofPurgeTrigger(purge,
                meters.getIfAvailable(io.micrometer.core.instrument.simple.SimpleMeterRegistry::new));
    }
}
