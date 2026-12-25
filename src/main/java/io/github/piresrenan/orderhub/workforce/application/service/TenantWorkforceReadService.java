package io.github.piresrenan.orderhub.workforce.application.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.authorization.application.port.in.current.AuthorizeCurrentTenantActionUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.in.provisioning.ReadTenantRolesUseCase;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationPersona;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionEnvelope;
import io.github.piresrenan.orderhub.authorization.domain.model.TenantAuthorizationRequest;
import io.github.piresrenan.orderhub.authorization.domain.model.TenantAuthorizationScope;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateQuery;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.TenantOperationalState;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveQuery;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.ReadTenantMembershipStatusesUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.ReadTenantWorkforceUseCase;
import io.github.piresrenan.orderhub.workforce.application.port.in.TenantMembershipAdministrationUnavailableException;
import io.github.piresrenan.orderhub.workforce.application.port.out.TenantWorkforceReadRepository;
import io.github.piresrenan.orderhub.workforce.application.port.out.WorkforcePermissionEnvelopeRepository;

/**
 * Tenant workforce reads (ADR-0024 operations 4 to 8). Workforce scans its own schema and composes Users (membership
 * status) and Authorization (role codes) with one statement each for the page.
 */
public final class TenantWorkforceReadService implements ReadTenantWorkforceUseCase {
    private static final String INITIAL_ISSUANCE = "COLD_START_ISSUED";

    private final TenantWorkforceReadRepository workforce;
    private final WorkforcePermissionEnvelopeRepository envelopes;
    private final AuthorizeCurrentTenantActionUseCase authorization;
    private final IsTenantMembershipOperationallyActiveUseCase memberships;
    private final FindTenantOperationalStateUseCase tenants;
    private final ReadTenantMembershipStatusesUseCase membershipStatuses;
    private final ReadTenantRolesUseCase roles;

    /** Wires the read repository and the owner contracts it composes. */
    public TenantWorkforceReadService(TenantWorkforceReadRepository workforce, WorkforcePermissionEnvelopeRepository envelopes,
            AuthorizeCurrentTenantActionUseCase authorization, IsTenantMembershipOperationallyActiveUseCase memberships,
            FindTenantOperationalStateUseCase tenants, ReadTenantMembershipStatusesUseCase membershipStatuses,
            ReadTenantRolesUseCase roles) {
        this.workforce = Objects.requireNonNull(workforce, "workforce");
        this.envelopes = Objects.requireNonNull(envelopes, "envelopes");
        this.authorization = Objects.requireNonNull(authorization, "authorization");
        this.memberships = Objects.requireNonNull(memberships, "memberships");
        this.tenants = Objects.requireNonNull(tenants, "tenants");
        this.membershipStatuses = Objects.requireNonNull(membershipStatuses, "membershipStatuses");
        this.roles = Objects.requireNonNull(roles, "roles");
    }

    @Override
    public StaffPage staff(UUID actorUserId, UUID tenantId, UUID afterId, int limit) {
        require(actorUserId, tenantId, PermissionCode.TENANT_MEMBERS_VIEW);
        checkLimit(limit);
        var rows = workforce.staff(tenantId, afterId, limit + 1);
        var page = rows.stream().limit(limit).toList();
        var users = page.stream().map(TenantWorkforceReadRepository.StaffRow::userId).toList();
        Map<UUID, String> statuses = membershipStatuses.statuses(tenantId, users);
        Map<UUID, List<String>> codes = roles.roleCodes(tenantId, users);
        var items = page.stream().map(row -> new TenantStaffMember(row.staffId(), row.userId(), row.status(),
                statuses.get(row.userId()), row.departmentId(), row.departmentName(), row.positionId(), row.positionTitle(),
                row.authorityBand(), codes.getOrDefault(row.userId(), List.of()), row.createdAt(), row.staffLabel())).toList();
        return new StaffPage(items, rows.size() > limit ? page.getLast().staffId() : null);
    }

    @Override
    public OpenProvisioningPage openProvisioning(UUID actorUserId, UUID tenantId, UUID afterId, int limit) {
        require(actorUserId, tenantId, PermissionCode.TENANT_MEMBERS_MANAGE);
        checkLimit(limit);
        var rows = workforce.openIntents(tenantId, afterId, limit + 1);
        var page = rows.stream().limit(limit).toList();
        // Expired intents are filtered after the scan and still advance the cursor.
        var items = page.stream().filter(TenantWorkforceReadRepository.IntentRow::open)
                .map(row -> new OpenProvisioning(row.intentId(), INITIAL_ISSUANCE.equals(row.action()) ? "INITIAL" : "STANDARD",
                        row.operationId(), row.departmentId(), row.positionId(), row.initialRoleCode(), row.issuedByUserId(),
                        row.issuedAt(), row.expiresAt(), row.staffLabel())).toList();
        return new OpenProvisioningPage(items, rows.size() > limit ? page.getLast().intentId() : null);
    }

    @Override
    public DepartmentPage departments(UUID actorUserId, UUID tenantId, UUID afterId, int limit) {
        require(actorUserId, tenantId, PermissionCode.TENANT_MEMBERS_MANAGE);
        checkLimit(limit);
        var rows = workforce.departments(tenantId, afterId, limit + 1);
        var page = rows.stream().limit(limit).map(row -> new Department(row.id(), row.code(), row.name())).toList();
        return new DepartmentPage(page, rows.size() > limit ? page.getLast().id() : null);
    }

    @Override
    public PositionPage positions(UUID actorUserId, UUID tenantId, UUID afterId, int limit) {
        require(actorUserId, tenantId, PermissionCode.TENANT_MEMBERS_MANAGE);
        checkLimit(limit);
        var rows = workforce.positions(tenantId, afterId, limit + 1);
        var page = rows.stream().limit(limit)
                .map(row -> new Position(row.id(), row.code(), row.title(), row.authorityBand())).toList();
        return new PositionPage(page, rows.size() > limit ? page.getLast().id() : null);
    }

    @Override
    public RolePage roles(UUID actorUserId, UUID tenantId, String afterCode, int limit) {
        require(actorUserId, tenantId, PermissionCode.TENANT_MEMBERS_MANAGE);
        checkLimit(limit);
        var page = roles.roles(tenantId, afterCode, limit);
        return new RolePage(page.roles().stream().map(role -> new Role(role.code(), role.authorityBand(), role.privileged())).toList(),
                page.nextAfterCode());
    }

    /** Every failure, including an absent Tenant, is the same unavailable outcome. */
    private void require(UUID actor, UUID tenant, PermissionCode permission) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(tenant, "tenant");
        if (!active(actor, tenant)) {
            throw new TenantMembershipAdministrationUnavailableException();
        }
        var request = new TenantAuthorizationRequest(actor, AuthorizationPersona.STAFF, new TenantAuthorizationScope(tenant), permission);
        var decision = authorization.authorizeCurrent(request,
                (user, scope) -> active(user, scope) ? envelopes.find(user, scope) : PermissionEnvelope.none());
        if (decision != AuthorizationDecision.ALLOW) {
            throw new TenantMembershipAdministrationUnavailableException();
        }
    }

    private boolean active(UUID user, UUID tenant) {
        return memberships.isOperationallyActive(new IsTenantMembershipOperationallyActiveQuery(user, tenant))
                && tenants.find(new FindTenantOperationalStateQuery(tenant)).orElse(null) == TenantOperationalState.ACTIVE;
    }

    private static void checkLimit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit");
        }
    }
}
