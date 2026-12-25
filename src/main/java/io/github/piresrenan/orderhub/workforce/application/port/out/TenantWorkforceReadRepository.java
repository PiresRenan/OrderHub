package io.github.piresrenan.orderhub.workforce.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Workforce-owned keyset reads, each in one statement and every one limited to the Tenant. */
public interface TenantWorkforceReadRepository {

    /**
     * Reads Staff with placement, department and position by Staff identifier.
     *
     * @param tenantId the Tenant
     * @param afterStaffId exclusive cursor, or null
     * @param limit rows to read
     * @return rows in order
     */
    List<StaffRow> staff(UUID tenantId, UUID afterStaffId, int limit);

    /**
     * Scans intents that are neither consumed nor cancelled by intent identifier, joined with their issuance
     * evidence. Expiry is compared with the database time and reported, not filtered.
     *
     * @param tenantId the Tenant
     * @param afterIntentId exclusive cursor, or null
     * @param limit rows to read
     * @return rows in order
     */
    List<IntentRow> openIntents(UUID tenantId, UUID afterIntentId, int limit);

    /**
     * Reads departments by identifier.
     *
     * @param tenantId the Tenant
     * @param afterId exclusive cursor, or null
     * @param limit rows to read
     * @return rows in order
     */
    List<DepartmentRow> departments(UUID tenantId, UUID afterId, int limit);

    /**
     * Reads job positions by identifier.
     *
     * @param tenantId the Tenant
     * @param afterId exclusive cursor, or null
     * @param limit rows to read
     * @return rows in order
     */
    List<PositionRow> positions(UUID tenantId, UUID afterId, int limit);

    /** A Staff row; placement fields are null when the profile has no placement. */
    record StaffRow(UUID staffId, UUID userId, String status, Instant createdAt, UUID departmentId, String departmentName,
            UUID positionId, String positionTitle, String authorityBand, String staffLabel) {

        /** A member without a label. */
        public StaffRow(UUID staffId, UUID userId, String status, Instant createdAt, UUID departmentId,
                String departmentName, UUID positionId, String positionTitle, String authorityBand) {
            this(staffId, userId, status, createdAt, departmentId, departmentName, positionId, positionTitle,
                    authorityBand, null);
        }

        /** The label is personal data and never reaches a log through this text. */
        @Override
        public String toString() {
            return "StaffRow[staffId=" + staffId + "]";
        }
    }

    /** An intent row; {@code open} is true while {@code expires_at} is later than the database time. */
    record IntentRow(UUID intentId, String action, UUID operationId, UUID departmentId, UUID positionId,
            String initialRoleCode, UUID issuedByUserId, Instant issuedAt, Instant expiresAt, boolean open,
            String staffLabel) {

        /** An intent without a label. */
        public IntentRow(UUID intentId, String action, UUID operationId, UUID departmentId, UUID positionId,
                String initialRoleCode, UUID issuedByUserId, Instant issuedAt, Instant expiresAt, boolean open) {
            this(intentId, action, operationId, departmentId, positionId, initialRoleCode, issuedByUserId, issuedAt,
                    expiresAt, open, null);
        }

        /** The label is personal data and never reaches a log through this text. */
        @Override
        public String toString() {
            return "IntentRow[intentId=" + intentId + "]";
        }
    }

    /** A department row. */
    record DepartmentRow(UUID id, String code, String name) {
    }

    /** A job position row. */
    record PositionRow(UUID id, String code, String title, String authorityBand) {
    }
}
