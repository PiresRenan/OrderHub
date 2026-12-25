package io.github.piresrenan.orderhub.authorization.config;

import java.util.UUID;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlAdministrativeGrantAuditRepository;
import io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlAdministrativeGrantRepository;
import io.github.piresrenan.orderhub.authorization.adapter.out.transaction.spring.SpringAuthorizationTransactionExecutor;
import io.github.piresrenan.orderhub.authorization.application.port.in.AuthorizeCustomerOwnedResourceActionUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.in.administration.AuthorizeAdministrativeActionUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.in.administration.MutateAdministrativeGrantUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.out.AdministrativeGrantAuditRepository;
import io.github.piresrenan.orderhub.authorization.application.port.out.AdministrativeGrantRepository;
import io.github.piresrenan.orderhub.authorization.application.port.out.AuthorizationTransactionExecutor;
import io.github.piresrenan.orderhub.authorization.application.service.AdministrativeAuthorizationService;
import io.github.piresrenan.orderhub.authorization.application.service.AuditedAdministrativeGrantMutationService;
import io.github.piresrenan.orderhub.authorization.application.service.CustomerOwnedResourceAuthorizationService;
import io.github.piresrenan.orderhub.authorization.application.port.in.current.AuthorizeCurrentTenantActionUseCase;
import io.github.piresrenan.orderhub.authorization.application.service.DurableTenantAuthorizationService;
import io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlRoleAssignmentRepository;
import io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlRoleDefinitionRepository;
import io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlUserPermissionOverrideRepository;
import io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlAuthorizationDecisionReadTransaction;
import io.github.piresrenan.orderhub.authorization.adapter.out.observability.MicrometerAuthorizationDecisionObserver;
import io.github.piresrenan.orderhub.authorization.domain.constraint.AuthorizationConstraint;
import io.micrometer.core.instrument.MeterRegistry;
import io.github.piresrenan.orderhub.authorization.application.port.in.provisioning.StaffProvisioningAuthorizationUseCase;
import io.github.piresrenan.orderhub.authorization.application.service.StaffProvisioningAuthorizationService;
import io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlStaffProvisioningAuthorizationRepository;

@Configuration(proxyBeanMethods = false)
public class AuthorizationConfiguration {

    /** Composes the explicit first-Staff policy over Authorization-owned repositories and evidence. */
    @Bean
    io.github.piresrenan.orderhub.authorization.application.port.in.provisioning.ColdStartStaffAuthorizationUseCase coldStartStaffAuthorizationUseCase(
            JdbcTemplate jdbc) {
        return new io.github.piresrenan.orderhub.authorization.application.service.ColdStartStaffAuthorizationService(
                new io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlColdStartStaffAuthorizationRepository(jdbc),
                new PostgreSqlRoleDefinitionRepository(jdbc), new PostgreSqlRoleAssignmentRepository(jdbc),
                new io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlStaffProvisioningAuthorizationRepository(jdbc));
    }

    /** Composes the Tenant role reads that Staff administration needs, one statement per call. */
    @Bean
    io.github.piresrenan.orderhub.authorization.application.port.in.provisioning.ReadTenantRolesUseCase readTenantRolesUseCase(
            JdbcTemplate jdbc) {
        return new io.github.piresrenan.orderhub.authorization.application.service.ReadTenantRolesService(
                new io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlTenantRoleReadRepository(jdbc));
    }

    /** Composes initial-role policy and evidence without suspending the caller's mutation transaction. */
    @Bean
    StaffProvisioningAuthorizationUseCase staffProvisioningAuthorizationUseCase(
            JdbcTemplate jdbc, List<AuthorizationConstraint> constraints) {
        return new StaffProvisioningAuthorizationService(new PostgreSqlRoleAssignmentRepository(jdbc),
                new PostgreSqlRoleDefinitionRepository(jdbc), new PostgreSqlUserPermissionOverrideRepository(jdbc),
                new PostgreSqlStaffProvisioningAuthorizationRepository(jdbc), constraints);
    }

    /** Composes the current-ceiling entry using the existing snapshot, repositories and evaluator. */
    @Bean
    AuthorizeCurrentTenantActionUseCase authorizeCurrentTenantActionUseCase(
            JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager,
            MeterRegistry meterRegistry, List<AuthorizationConstraint> constraints) {
        return new DurableTenantAuthorizationService(
                new PostgreSqlRoleAssignmentRepository(jdbcTemplate),
                new PostgreSqlRoleDefinitionRepository(jdbcTemplate),
                new PostgreSqlUserPermissionOverrideRepository(jdbcTemplate), constraints,
                new PostgreSqlAuthorizationDecisionReadTransaction(transactionManager),
                new MicrometerAuthorizationDecisionObserver(meterRegistry));
    }

    @Bean
    AuthorizeCustomerOwnedResourceActionUseCase authorizeCustomerOwnedResourceActionUseCase() {

        return new CustomerOwnedResourceAuthorizationService();
    }

    @Bean
    AdministrativeGrantRepository administrativeGrantRepository(
            JdbcTemplate jdbcTemplate) {

        return new PostgreSqlAdministrativeGrantRepository(
                jdbcTemplate);
    }

    @Bean
    io.github.piresrenan.orderhub.authorization.application.port.out.AdministrativeGrantReadRepository administrativeGrantReadRepository(
            JdbcTemplate jdbcTemplate) {

        return new io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlAdministrativeGrantReadRepository(
                jdbcTemplate);
    }

    @Bean
    io.github.piresrenan.orderhub.authorization.application.port.in.administration.AdministrativeGrantReadUseCase administrativeGrantReadUseCase(
            io.github.piresrenan.orderhub.authorization.application.port.out.AdministrativeGrantReadRepository grants) {

        return new io.github.piresrenan.orderhub.authorization.application.service.AdministrativeGrantReadService(grants);
    }

    @Bean
    AdministrativeGrantAuditRepository administrativeGrantAuditRepository(
            JdbcTemplate jdbcTemplate) {

        return new PostgreSqlAdministrativeGrantAuditRepository(
                jdbcTemplate);
    }

    @Bean
    AuthorizationTransactionExecutor authorizationTransactionExecutor(
            PlatformTransactionManager transactionManager) {

        return new SpringAuthorizationTransactionExecutor(
                transactionManager);
    }

    @Bean
    AuditedAdministrativeGrantMutationService auditedAdministrativeGrantMutationService(
            AuthorizationTransactionExecutor transactions,
            AdministrativeGrantRepository grants,
            AdministrativeGrantAuditRepository audit) {

        return new AuditedAdministrativeGrantMutationService(
                transactions,
                grants,
                audit,
                UUID::randomUUID);
    }

    @Bean
    io.github.piresrenan.orderhub.authorization.application.port.in.administration.PlatformGrantAdministrationUseCase platformGrantAdministrationUseCase(
            AuthorizationTransactionExecutor transactions,
            JdbcTemplate jdbcTemplate,
            AuditedAdministrativeGrantMutationService mutations) {
        return new io.github.piresrenan.orderhub.authorization.application.service.PlatformGrantAdministrationService(
                transactions,
                new io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlPlatformGrantLockRepository(jdbcTemplate),
                mutations);
    }

    @Bean
    MutateAdministrativeGrantUseCase mutateAdministrativeGrantUseCase(
            AuditedAdministrativeGrantMutationService service) {
        return new MutateAdministrativeGrantUseCase() {
            /** Joins the existing administrative audit boundary when granting durable authority. */
            @Override
            public void grant(UUID actorUserId,
                    io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeGrant grant,
                    UUID correlationId) {
                service.grant(actorUserId, grant, correlationId);
            }

            /** Joins the existing administrative audit boundary when revoking durable authority. */
            @Override
            public void revoke(UUID actorUserId,
                    io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeGrant grant,
                    UUID correlationId) {
                service.revoke(actorUserId, grant, correlationId);
            }
        };
    }

    /** Composes the ADR-0022 first-operator grant, which only joins the bootstrap caller transaction. */
    @Bean
    io.github.piresrenan.orderhub.authorization.application.port.in.bootstrap.FirstOperatorPlatformAuthorityUseCase firstOperatorPlatformAuthorityUseCase(
            JdbcTemplate jdbcTemplate, AdministrativeGrantRepository grants) {
        return new io.github.piresrenan.orderhub.authorization.application.service.FirstOperatorPlatformAuthorityService(
                new io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlFirstOperatorAuthorityRepository(jdbcTemplate),
                grants);
    }

    @Bean
    AuthorizeAdministrativeActionUseCase authorizeAdministrativeActionUseCase(
            AdministrativeGrantRepository grants) {

        return new AdministrativeAuthorizationService(
                grants);
    }

    /** Erasure of a person, used only by the erase-person command (ADR-0033). */
    @org.springframework.context.annotation.Bean
    io.github.piresrenan.orderhub.authorization.application.port.in.erasure.HoldsAdministrativeGrantUseCase holdsAdministrativeGrantUseCase(org.springframework.jdbc.core.JdbcTemplate jdbc) {
        return new io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql.PostgreSqlAdministrativeGrantPresenceRepository(jdbc);
    }
}
