package io.github.piresrenan.orderhub.workforce.adapter.out.persistence.postgresql;

import java.util.Objects;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionEnvelope;
import io.github.piresrenan.orderhub.workforce.application.model.ColdStartStaffPlacement;
import io.github.piresrenan.orderhub.workforce.application.port.out.ColdStartStaffRepository;
import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProvisioningIntentPersistenceException;
import io.github.piresrenan.orderhub.workforce.application.service.StaffProvisioningUnavailableException;

/** Serializes first-Staff attempts using the existing owner-local Tenant governance lock. */
public final class PostgreSqlColdStartStaffRepository implements ColdStartStaffRepository {
    private static final String CODE = "INITIAL_GOVERNANCE_V1";
    private static final String OPERATIONS_CODE = "OPERATIONS_V1";
    private final JdbcTemplate jdbc;

    /** Requires the supplied owner contracts; construction performs no lifecycle mutation or independent commit. */
    public PostgreSqlColdStartStaffRepository(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc, "jdbc"); }

    /** Serializes bootstrap and rejects any historical Staff or completed ceremony before mutation. */
    @Override public void lockEmptyTenant(UUID tenantId) {
        requireTransaction();
        try {
            jdbc.queryForObject("SELECT workforce.acquire_governance_tenant_lock(?)", Object.class, tenantId);
            var used = jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM workforce.staff_profiles WHERE tenant_id = ?)
                        OR EXISTS (SELECT 1 FROM workforce.provisioning_events issued
                            JOIN workforce.provisioning_events consumed ON consumed.intent_id = issued.intent_id AND consumed.tenant_id = issued.tenant_id
                            WHERE issued.tenant_id = ? AND issued.action = 'COLD_START_ISSUED' AND consumed.action = 'CONSUMED')
                    """, Boolean.class, tenantId, tenantId);
            if (Boolean.TRUE.equals(used)) { throw new StaffProvisioningUnavailableException(); }
        } catch (DataAccessException exception) {
            throw new StaffProvisioningIntentPersistenceException("Cold-start workforce state is unavailable", exception);
        }
    }

    /**
     * Creates or validates the governor placement, which is returned, and the operations position of ADR-0026,
     * each with its exact ceiling, never an implicit broader default.
     */
    @Override public ColdStartStaffPlacement prepare(UUID tenantId, PermissionEnvelope envelope,
            PermissionEnvelope operationsEnvelope) {
        lockEmptyTenant(tenantId);
        try {
            var governor = placement(tenantId, CODE, "Initial Tenant governance", "Initial Tenant governor",
                    "TENANT_GOVERNANCE", envelope);
            placement(tenantId, OPERATIONS_CODE, "Operations", "Operations staff", "OPERATIONAL", operationsEnvelope);
            return governor;
        } catch (DataAccessException exception) {
            throw new StaffProvisioningIntentPersistenceException("Cold-start placement is unavailable", exception);
        }
    }

    private ColdStartStaffPlacement placement(UUID tenantId, String code, String departmentName, String title,
            String band, PermissionEnvelope envelope) {
        jdbc.update("INSERT INTO workforce.departments (department_id, tenant_id, code, name) VALUES (?, ?, ?, ?) ON CONFLICT (tenant_id, code) DO NOTHING",
                UUID.randomUUID(), tenantId, code, departmentName);
        var department = jdbc.queryForObject("SELECT department_id FROM workforce.departments WHERE tenant_id = ? AND code = ? FOR SHARE",
                UUID.class, tenantId, code);
        var created = jdbc.query("""
                INSERT INTO workforce.job_positions (position_id, tenant_id, code, title, authority_band)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, code) DO NOTHING RETURNING position_id
                """, (row, index) -> row.getObject("position_id", UUID.class), UUID.randomUUID(), tenantId, code, title, band);
        var positions = jdbc.query("SELECT position_id FROM workforce.job_positions WHERE tenant_id = ? AND code = ? AND authority_band = ? FOR UPDATE",
                (row, index) -> row.getObject("position_id", UUID.class), tenantId, code, band);
        if (positions.size() != 1) { throw new StaffProvisioningUnavailableException(); }
        var position = positions.getFirst();
        if (!created.isEmpty()) {
            for (var permission : envelope.permissions()) {
                jdbc.update("INSERT INTO workforce.job_position_permissions (tenant_id, position_id, permission_code) VALUES (?, ?, ?)", tenantId, position, permission.name());
            }
        }
        var actual = jdbc.query("SELECT permission_code FROM workforce.job_position_permissions WHERE tenant_id = ? AND position_id = ? FOR SHARE",
                (row, index) -> row.getString("permission_code"), tenantId, position);
        var expected = envelope.permissions().stream().map(value -> value.name()).collect(java.util.stream.Collectors.toSet());
        if (!java.util.Set.copyOf(actual).equals(expected)) { throw new StaffProvisioningUnavailableException(); }
        return new ColdStartStaffPlacement(department, position);
    }

    /** Rejects autocommit or an unrelated DataSource before authoritative state can be changed. */
    private void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(Objects.requireNonNull(jdbc.getDataSource(), "dataSource"))) {
            throw new IllegalStateException("Cold-start workforce requires its authoritative transaction");
        }
    }
}
