package io.github.piresrenan.orderhub.workforce.application.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Tenant workforce reads for the administration console (ADR-0024 operations 4 to 8). Every read first requires an
 * ACTIVE Tenant, an operationally active membership of the actor and the named Staff permission; any failure,
 * including an absent Tenant, is one and the same {@link TenantMembershipAdministrationUnavailableException}.
 */
@org.springframework.modulith.NamedInterface("membership-administration")
public interface ReadTenantWorkforceUseCase {

    /** Largest page any read returns. */
    int MAX_LIMIT = 100;

    /**
     * Lists the Staff of a Tenant with membership, placement and role codes. Requires TENANT_MEMBERS_VIEW.
     *
     * @param actorUserId authenticated actor
     * @param tenantId Tenant selected by the path
     * @param afterId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     */
    StaffPage staff(UUID actorUserId, UUID tenantId, UUID afterId, int limit);

    /**
     * Lists the open Staff provisioning intents of a Tenant. Requires TENANT_MEMBERS_MANAGE.
     *
     * @param actorUserId authenticated actor
     * @param tenantId Tenant selected by the path
     * @param afterId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page, possibly short or empty while the cursor is not null
     */
    OpenProvisioningPage openProvisioning(UUID actorUserId, UUID tenantId, UUID afterId, int limit);

    /**
     * Lists the departments of a Tenant. Requires TENANT_MEMBERS_MANAGE.
     *
     * @param actorUserId authenticated actor
     * @param tenantId Tenant selected by the path
     * @param afterId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     */
    DepartmentPage departments(UUID actorUserId, UUID tenantId, UUID afterId, int limit);

    /**
     * Lists the job positions of a Tenant. Requires TENANT_MEMBERS_MANAGE.
     *
     * @param actorUserId authenticated actor
     * @param tenantId Tenant selected by the path
     * @param afterId exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     */
    PositionPage positions(UUID actorUserId, UUID tenantId, UUID afterId, int limit);

    /**
     * Lists the roles a provisioning request may name. Requires TENANT_MEMBERS_MANAGE.
     *
     * @param actorUserId authenticated actor
     * @param tenantId Tenant selected by the path
     * @param afterCode exclusive cursor, or null
     * @param limit page size, 1 to {@link #MAX_LIMIT}
     * @return one page
     */
    RolePage roles(UUID actorUserId, UUID tenantId, String afterCode, int limit);

    /**
     * One Staff member of a Tenant.
     *
     * @param staffId Staff identifier
     * @param subjectId internal User identifier used by the membership commands
     * @param staffStatus Staff profile status
     * @param membershipStatus Tenant membership status, null when the User has none
     * @param departmentId department of the placement
     * @param departmentName department name
     * @param positionId position of the placement
     * @param positionTitle position title
     * @param authorityBand authority band of the position
     * @param roleCodes Tenant role codes assigned to the User, sorted
     * @param staffSince when the Staff profile was created, null when no one knows
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record TenantStaffMember(UUID staffId, UUID subjectId, String staffStatus, String membershipStatus, UUID departmentId,
            String departmentName, UUID positionId, String positionTitle, String authorityBand, List<String> roleCodes,
            Instant staffSince, String staffLabel) {
        public TenantStaffMember {
            roleCodes = List.copyOf(roleCodes);
        }

        /** The label is personal data and never reaches a log through this text. */
        @Override
        public String toString() {
            return "TenantStaffMember[staffId=" + staffId + "]";
        }
    }

    /**
     * A page of Staff.
     *
     * @param items the Staff of the page, by Staff identifier
     * @param nextAfterId cursor of the next page, or null at the end
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record StaffPage(List<TenantStaffMember> items, UUID nextAfterId) {
        public StaffPage {
            items = List.copyOf(items);
        }
    }

    /**
     * One open Staff provisioning intent. It carries no credential, digest, fingerprint or correlation.
     *
     * @param intentId intent identifier
     * @param kind INITIAL for the cold-start ceremony, STANDARD otherwise
     * @param operationId client operation identity of the issuance
     * @param departmentId requested department
     * @param positionId requested position
     * @param initialRoleCode requested role code, or null
     * @param issuedByUserId internal User that issued it
     * @param issuedAt when it was issued
     * @param expiresAt when it stops being redeemable
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record OpenProvisioning(UUID intentId, String kind, UUID operationId, UUID departmentId, UUID positionId,
            String initialRoleCode, UUID issuedByUserId, Instant issuedAt, Instant expiresAt, String staffLabel) {

        /** The label is personal data and never reaches a log through this text. */
        @Override
        public String toString() {
            return "OpenProvisioning[intentId=" + intentId + "]";
        }
    }

    /**
     * A page of open intents. It can be short or empty while the cursor is not null, because expired intents are
     * filtered after the scan and still advance the cursor.
     *
     * @param items the open intents of the scanned range, by intent identifier
     * @param nextAfterId cursor of the next page, or null only when the scan reached the end
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record OpenProvisioningPage(List<OpenProvisioning> items, UUID nextAfterId) {
        public OpenProvisioningPage {
            items = List.copyOf(items);
        }
    }

    /**
     * One department.
     *
     * @param id department identifier
     * @param code department code
     * @param name department name
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record Department(UUID id, String code, String name) {
    }

    /**
     * A page of departments.
     *
     * @param items the departments of the page, by identifier
     * @param nextAfterId cursor of the next page, or null at the end
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record DepartmentPage(List<Department> items, UUID nextAfterId) {
        public DepartmentPage {
            items = List.copyOf(items);
        }
    }

    /**
     * One job position.
     *
     * @param id position identifier
     * @param code position code
     * @param title position title
     * @param authorityBand authority band
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record Position(UUID id, String code, String title, String authorityBand) {
    }

    /**
     * A page of positions.
     *
     * @param items the positions of the page, by identifier
     * @param nextAfterId cursor of the next page, or null at the end
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record PositionPage(List<Position> items, UUID nextAfterId) {
        public PositionPage {
            items = List.copyOf(items);
        }
    }

    /**
     * One role a provisioning request may name.
     *
     * @param code role code
     * @param authorityBand authority band
     * @param privileged whether delegation policy treats it as privileged
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record Role(String code, String authorityBand, boolean privileged) {
    }

    /**
     * A page of roles.
     *
     * @param items the roles of the page, by code
     * @param nextAfterCode cursor of the next page, or null at the end
     */
    @org.springframework.modulith.NamedInterface("membership-administration")
    record RolePage(List<Role> items, String nextAfterCode) {
        public RolePage {
            items = List.copyOf(items);
        }
    }
}
