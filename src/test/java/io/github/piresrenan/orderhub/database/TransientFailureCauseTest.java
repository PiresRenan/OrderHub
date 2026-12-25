package io.github.piresrenan.orderhub.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLTransientConnectionException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.support.TransactionOperations;

import io.github.piresrenan.orderhub.authorization.application.port.in.current.AuthorizeCurrentTenantActionUseCase;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.catalog.adapter.out.transaction.postgresql.PostgreSqlCatalogAdminTransactionExecutor;
import io.github.piresrenan.orderhub.catalog.application.port.out.CatalogPersistenceException;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.TenantOperationalState;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.TenantMembershipTransitionUnavailableException;
import io.github.piresrenan.orderhub.users.application.port.in.TransitionTenantMembershipUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.out.TenantMembershipAdministrationFacts;
import io.github.piresrenan.orderhub.workforce.application.port.out.WorkforceTransactionExecutor;
import io.github.piresrenan.orderhub.workforce.application.service.TenantMembershipAdministrationService;

/**
 * Why: the classifier reads the chain of causes, so a translation that drops the cause hides the failure.
 * Covers: translations that refusing a connection does not reach.
 * Prevents: a transient database failure answered as a defect or as a denial (#72).
 */
class TransientFailureCauseTest {

    private static CannotGetJdbcConnectionException full() {
        return new CannotGetJdbcConnectionException("synthetic", new SQLTransientConnectionException());
    }

    @Test
    void theCatalogAdministrationExecutorKeepsTheCauseOfAPersistenceFailure() {
        var executor = new PostgreSqlCatalogAdminTransactionExecutor(TransactionOperations.withoutTransaction());

        var failure = catchThrowable(() -> executor.execute(() -> {
            throw new CatalogPersistenceException(full());
        }));

        assertThat(TransientFailures.classify(failure).outcome()).isEqualTo(TransientFailures.Outcome.NOT_WRITTEN);
    }

    @Test
    void theMembershipAdministrationKeepsTheCauseOfARefusedTransition() {
        var authorization = mock(AuthorizeCurrentTenantActionUseCase.class);
        when(authorization.authorizeCurrent(any(), any())).thenReturn(AuthorizationDecision.ALLOW);
        var memberships = mock(IsTenantMembershipOperationallyActiveUseCase.class);
        when(memberships.isOperationallyActive(any())).thenReturn(true);
        var tenants = mock(FindTenantOperationalStateUseCase.class);
        when(tenants.find(any())).thenReturn(Optional.of(TenantOperationalState.ACTIVE));
        var transitions = mock(TransitionTenantMembershipUseCase.class);
        var refused = new TenantMembershipTransitionUnavailableException();
        when(transitions.transition(any(), any(), any(), any(), any())).thenThrow(refused);
        var service = new TenantMembershipAdministrationService(mock(TenantMembershipAdministrationFacts.class),
                authorization, memberships, tenants, transitions, new WorkforceTransactionExecutor() {
                    @Override
                    public <T> T execute(Supplier<T> action) {
                        return action.get();
                    }
                });

        var failure = catchThrowable(() -> service.suspend(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID()));

        assertThat(failure).hasCause(refused);
    }
}
