package io.github.piresrenan.orderhub.workforce.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import io.github.piresrenan.orderhub.support.PostgreSqlTestConfiguration;
import io.github.piresrenan.orderhub.users.application.port.in.ResolveExternalIdentityQuery;
import io.github.piresrenan.orderhub.users.application.port.in.ResolveOrCreateExternalUserUseCase;
import io.github.piresrenan.orderhub.workforce.adapter.out.persistence.postgresql.PostgreSqlWorkforcePositionChangeRepository;
import io.github.piresrenan.orderhub.workforce.application.model.IssueStaffProvisioningIntentCommand;
import io.github.piresrenan.orderhub.workforce.application.model.StaffProvisioningIssuance;
import io.github.piresrenan.orderhub.workforce.application.port.in.ColdStartStaffProvisioningUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.ConsumeStaffProvisioningUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.ManageStaffProvisioningUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.ManageTenantMembershipUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.out.WorkforceTransactionExecutor;

/**
 * Why: a position change and the membership routines of the same Tenant must take the governance lock before the
 * Staff rows, or each can wait for the other and PostgreSQL ends one of them with a deadlock.
 * Covers: 32 rounds in which the position of a governor changes while the same member is suspended, recovered and
 * terminated by the Tenant manager.
 * Prevents: a lock order that makes concurrent administrative work fail with a deadlock (#72).
 */
@SpringBootTest
@Import(PostgreSqlTestConfiguration.class)
@TestPropertySource(properties = {"orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256"})
class WorkforcePositionChangeLockOrderTest {
    private static final String ISSUER = "https://synthetic-lock-order.test";

    @Autowired private ManageTenantMembershipUseCase memberships;
    @Autowired private ManageStaffProvisioningUseCase staffIssuance;
    @Autowired private ColdStartStaffProvisioningUseCase coldStart;
    @Autowired private ConsumeStaffProvisioningUseCase staffConsumption;
    @Autowired private ResolveOrCreateExternalUserUseCase users;
    @Autowired private WorkforceTransactionExecutor transactions;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void positionChangesAndMembershipRoutinesNeverDeadlockInThirtyTwoRounds() throws Exception {
        var platform = user();
        var tenant = UUID.randomUUID();
        jdbc.update("INSERT INTO tenants.tenants (id, name, status) VALUES (?, 'Synthetic lock order', 'ACTIVE')", tenant);
        jdbc.update("INSERT INTO access_control.administrative_grants (grant_id, user_id, scope_type, scope_id, permission_code) "
                + "VALUES (?, ?, 'PLATFORM', NULL, 'PLATFORM_TENANTS_MANAGE')", UUID.randomUUID(), platform);
        var bootstrap = (StaffProvisioningIssuance.Issued) coldStart.issue(platform, tenant, UUID.randomUUID(), UUID.randomUUID());
        var managerStaff = staffConsumption.consume(bootstrap.credential(), ISSUER, UUID.randomUUID().toString());
        var manager = jdbc.queryForObject("SELECT user_id FROM workforce.staff_profiles WHERE tenant_id = ? AND staff_id = ?",
                UUID.class, tenant, managerStaff);
        var placement = jdbc.queryForMap("SELECT department_id, position_id FROM workforce.staff_placements WHERE tenant_id = ?", tenant);
        var department = (UUID) placement.get("department_id");
        var governance = (UUID) placement.get("position_id");
        var other = UUID.randomUUID();
        jdbc.update("INSERT INTO workforce.job_positions (position_id, tenant_id, code, title, authority_band) "
                + "VALUES (?, ?, 'LOCK-ORDER', 'Lock order', 'TENANT_GOVERNANCE')", other, tenant);
        jdbc.update("INSERT INTO workforce.job_position_permissions (tenant_id, position_id, permission_code) "
                + "VALUES (?, ?, 'CATALOG_VIEW')", tenant, other);
        var repository = new PostgreSqlWorkforcePositionChangeRepository(jdbc);

        var deadlocks = new ArrayList<String>();
        for (var round = 0; round < 32; round++) {
            var proof = (StaffProvisioningIssuance.Issued) staffIssuance.issue(new IssueStaffProvisioningIntentCommand(
                    tenant, manager, department, governance, "INITIAL_TENANT_GOVERNANCE_V1", UUID.randomUUID(), UUID.randomUUID()));
            var targetStaff = staffConsumption.consume(proof.credential(), ISSUER, UUID.randomUUID().toString());
            var targetUser = jdbc.queryForObject("SELECT user_id FROM workforce.staff_profiles WHERE tenant_id = ? AND staff_id = ?",
                    UUID.class, tenant, targetStaff);

            var barrier = new CyclicBarrier(2);
            var failure = new AtomicReference<Throwable>();
            var executor = Executors.newFixedThreadPool(2);
            try {
                var change = executor.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    try {
                        transactions.execute(() -> {
                            repository.loadForUpdate(tenant, managerStaff, targetStaff, other);
                            repository.changePosition(tenant, targetStaff, governance, other);
                            return null;
                        });
                    } catch (RuntimeException exception) {
                        record(failure, exception);
                    }
                    return null;
                });
                var routines = executor.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    for (var action : List.of("suspend", "recover", "terminate")) {
                        try {
                            switch (action) {
                                case "suspend" -> memberships.suspend(manager, tenant, targetUser, UUID.randomUUID());
                                case "recover" -> memberships.recover(manager, tenant, targetUser, UUID.randomUUID());
                                default -> memberships.terminate(manager, tenant, targetUser, UUID.randomUUID());
                            }
                        } catch (RuntimeException exception) {
                            record(failure, exception);
                        }
                    }
                    return null;
                });
                change.get(30, TimeUnit.SECONDS);
                routines.get(30, TimeUnit.SECONDS);
            } finally {
                executor.shutdownNow();
            }
            if (failure.get() != null) {
                deadlocks.add("round " + round);
            }
        }

        assertThat(deadlocks).as("rounds that ended with a deadlock").isEmpty();
    }

    @Test
    void aPositionChangeWaitsForTheGovernanceLockBeforeItLocksAnyStaffRow() throws Exception {
        var platform = user();
        var tenant = UUID.randomUUID();
        jdbc.update("INSERT INTO tenants.tenants (id, name, status) VALUES (?, 'Synthetic lock order wait', 'ACTIVE')", tenant);
        jdbc.update("INSERT INTO access_control.administrative_grants (grant_id, user_id, scope_type, scope_id, permission_code) "
                + "VALUES (?, ?, 'PLATFORM', NULL, 'PLATFORM_TENANTS_MANAGE')", UUID.randomUUID(), platform);
        var bootstrap = (StaffProvisioningIssuance.Issued) coldStart.issue(platform, tenant, UUID.randomUUID(), UUID.randomUUID());
        var managerStaff = staffConsumption.consume(bootstrap.credential(), ISSUER, UUID.randomUUID().toString());
        var manager = jdbc.queryForObject("SELECT user_id FROM workforce.staff_profiles WHERE tenant_id = ? AND staff_id = ?",
                UUID.class, tenant, managerStaff);
        var placement = jdbc.queryForMap("SELECT department_id, position_id FROM workforce.staff_placements WHERE tenant_id = ?", tenant);
        var governance = (UUID) placement.get("position_id");
        var proof = (StaffProvisioningIssuance.Issued) staffIssuance.issue(new IssueStaffProvisioningIntentCommand(
                tenant, manager, (UUID) placement.get("department_id"), governance, "INITIAL_TENANT_GOVERNANCE_V1",
                UUID.randomUUID(), UUID.randomUUID()));
        var targetStaff = staffConsumption.consume(proof.credential(), ISSUER, UUID.randomUUID().toString());
        var other = UUID.randomUUID();
        jdbc.update("INSERT INTO workforce.job_positions (position_id, tenant_id, code, title, authority_band) "
                + "VALUES (?, ?, 'LOCK-WAIT', 'Lock wait', 'TENANT_GOVERNANCE')", other, tenant);
        jdbc.update("INSERT INTO workforce.job_position_permissions (tenant_id, position_id, permission_code) "
                + "VALUES (?, ?, 'CATALOG_VIEW')", tenant, other);
        var repository = new PostgreSqlWorkforcePositionChangeRepository(jdbc);

        var executor = Executors.newSingleThreadExecutor();
        try (var holder = jdbc.getDataSource().getConnection(); var probe = jdbc.getDataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (var statement = holder.prepareStatement("SELECT workforce.acquire_governance_tenant_lock(?)")) {
                statement.setObject(1, tenant);
                statement.execute();
            }
            var change = executor.submit(() -> transactions.execute(() -> {
                repository.loadForUpdate(tenant, managerStaff, targetStaff, other);
                repository.changePosition(tenant, targetStaff, governance, other);
                return null;
            }));
            var waiting = false;
            for (var attempt = 0; attempt < 500 && !waiting; attempt++) {
                waiting = jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted",
                        Integer.class) > 0;
                if (!waiting) {
                    Thread.sleep(10);
                }
            }
            assertThat(waiting).as("the position change waits for the governance lock").isTrue();

            probe.setAutoCommit(false);
            String refusal = null;
            try (var statement = probe.prepareStatement("SELECT 1 FROM workforce.staff_profiles "
                    + "WHERE tenant_id = ? AND staff_id IN (?, ?) FOR UPDATE NOWAIT")) {
                statement.setObject(1, tenant);
                statement.setObject(2, managerStaff);
                statement.setObject(3, targetStaff);
                statement.executeQuery().close();
            } catch (SQLException exception) {
                refusal = exception.getSQLState();
            } finally {
                probe.rollback();
                holder.rollback();
            }
            change.get(30, TimeUnit.SECONDS);

            assertThat(refusal).as("a Staff row locked while waiting for the governance lock").isNull();
        } finally {
            executor.shutdownNow();
        }
    }

    private static void record(AtomicReference<Throwable> failure, RuntimeException exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            if (cause instanceof SQLException sql && "40P01".equals(sql.getSQLState())) {
                failure.compareAndSet(null, cause);
                return;
            }
        }
    }

    private UUID user() {
        return users.resolveOrCreate(new ResolveExternalIdentityQuery(ISSUER, UUID.randomUUID().toString())).userId();
    }
}
