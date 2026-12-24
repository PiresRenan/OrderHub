package io.github.piresrenan.orderhub.workforce.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.authorization.application.port.in.provisioning.ReadTenantRolesUseCase;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionEnvelope;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.TenantOperationalState;
import io.github.piresrenan.orderhub.workforce.application.port.in.TenantMembershipAdministrationUnavailableException;
import io.github.piresrenan.orderhub.workforce.application.port.out.TenantWorkforceReadRepository;

/**
 * Why: the Tenant workforce reads must refuse uniformly before reading anything, keep expired invitations out of
 * the page while the cursor still advances, and compose Users and Authorization once per page.
 * Covers: denial for an inactive Tenant, a missing permission and an inactive membership with no repository call,
 * the INITIAL and STANDARD kinds, expired intents filtered after the scan, a null cursor only at the end and one
 * membership read and one role read per Staff page.
 * Prevents: a read before authority, an existence oracle through a different refusal, and a per-row lookup.
 */
class TenantWorkforceReadServiceTest {
    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID TENANT = UUID.randomUUID();

    private final Repository repository = new Repository();
    private final AtomicInteger statusReads = new AtomicInteger();
    private final AtomicInteger roleReads = new AtomicInteger();
    private TenantOperationalState state = TenantOperationalState.ACTIVE;
    private boolean member = true;
    private PermissionEnvelope envelope = PermissionEnvelope.of(List.of(PermissionCode.TENANT_MEMBERS_VIEW, PermissionCode.TENANT_MEMBERS_MANAGE));

    private final TenantWorkforceReadService service = new TenantWorkforceReadService(repository,
            (user, tenant) -> envelope,
            (request, source) -> source.resolve(request.userId(), request.scope().tenantId()).allows(request.permission())
                    ? AuthorizationDecision.ALLOW : AuthorizationDecision.DENY,
            query -> member, query -> Optional.of(state),
            (tenant, users) -> {
                statusReads.incrementAndGet();
                return Map.of();
            },
            new ReadTenantRolesUseCase() {
                @Override public Map<UUID, List<String>> roleCodes(UUID tenantId, java.util.Collection<UUID> userIds) {
                    roleReads.incrementAndGet();
                    return Map.of();
                }

                @Override public RolePage roles(UUID tenantId, String afterCode, int limit) {
                    return new RolePage(List.of(new Role("ROLE_A", "OPERATIONAL", false)), null);
                }
            });

    @Test
    void everyRefusalIsTheSameAndNothingIsRead() {
        state = TenantOperationalState.SUSPENDED;
        assertRefusedEverywhere();
        state = TenantOperationalState.ACTIVE;
        member = false;
        assertRefusedEverywhere();
        member = true;
        envelope = PermissionEnvelope.none();
        assertRefusedEverywhere();
        assertThat(repository.calls).isZero();
        assertThat(statusReads.get() + roleReads.get()).isZero();
    }

    @Test
    void viewOnlyActorsReadStaffButNotTheProvisioningCatalogs() {
        envelope = PermissionEnvelope.of(List.of(PermissionCode.TENANT_MEMBERS_VIEW));

        assertThat(service.staff(ACTOR, TENANT, null, 10).items()).isEmpty();
        assertThatThrownBy(() -> service.openProvisioning(ACTOR, TENANT, null, 10))
                .isInstanceOf(TenantMembershipAdministrationUnavailableException.class);
        assertThatThrownBy(() -> service.roles(ACTOR, TENANT, null, 10))
                .isInstanceOf(TenantMembershipAdministrationUnavailableException.class);
    }

    @Test
    void expiredIntentsAreFilteredAfterTheScanAndStillAdvanceTheCursor() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var third = UUID.randomUUID();
        repository.intents = List.of(intent(first, "COLD_START_ISSUED", false), intent(second, "ISSUED", false),
                intent(third, "ISSUED", true));

        var page = service.openProvisioning(ACTOR, TENANT, null, 2);

        assertThat(page.items()).isEmpty();
        assertThat(page.nextAfterId()).isEqualTo(second);
        repository.intents = List.of(intent(first, "COLD_START_ISSUED", true), intent(second, "ISSUED", true));
        var all = service.openProvisioning(ACTOR, TENANT, null, 2);
        assertThat(all.items()).extracting(item -> item.kind()).containsExactly("INITIAL", "STANDARD");
        assertThat(all.nextAfterId()).as("an exactly full last page ends").isNull();
    }

    @Test
    void aStaffPageReadsMembershipsAndRolesOncePerPage() {
        repository.staff = new ArrayList<>();
        for (var index = 0; index < 4; index++) {
            repository.staff.add(new TenantWorkforceReadRepository.StaffRow(UUID.randomUUID(), UUID.randomUUID(), "ACTIVE",
                    null, null, null, null, null, null));
        }

        var page = service.staff(ACTOR, TENANT, null, 3);

        assertThat(page.items()).hasSize(3);
        assertThat(page.items().getFirst().staffSince()).as("nobody knows the date").isNull();
        assertThat(page.nextAfterId()).isEqualTo(page.items().getLast().staffId());
        assertThat(statusReads.get()).isEqualTo(1);
        assertThat(roleReads.get()).isEqualTo(1);
    }

    @Test
    void refusesPageSizesOutsideOneToOneHundred() {
        assertThatThrownBy(() -> service.departments(ACTOR, TENANT, null, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.positions(ACTOR, TENANT, null, 101)).isInstanceOf(IllegalArgumentException.class);
    }

    private void assertRefusedEverywhere() {
        var refusal = TenantMembershipAdministrationUnavailableException.class;
        assertThatThrownBy(() -> service.staff(ACTOR, TENANT, null, 10)).isInstanceOf(refusal);
        assertThatThrownBy(() -> service.openProvisioning(ACTOR, TENANT, null, 10)).isInstanceOf(refusal);
        assertThatThrownBy(() -> service.departments(ACTOR, TENANT, null, 10)).isInstanceOf(refusal);
        assertThatThrownBy(() -> service.positions(ACTOR, TENANT, null, 10)).isInstanceOf(refusal);
        assertThatThrownBy(() -> service.roles(ACTOR, TENANT, null, 10)).isInstanceOf(refusal);
    }

    private static TenantWorkforceReadRepository.IntentRow intent(UUID id, String action, boolean open) {
        return new TenantWorkforceReadRepository.IntentRow(id, action, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                null, UUID.randomUUID(), Instant.now(), Instant.now().plusSeconds(60), open);
    }

    private static final class Repository implements TenantWorkforceReadRepository {
        int calls;
        List<StaffRow> staff = List.of();
        List<IntentRow> intents = List.of();

        @Override public List<StaffRow> staff(UUID tenantId, UUID afterStaffId, int limit) {
            calls++;
            return staff.stream().limit(limit).toList();
        }

        @Override public List<IntentRow> openIntents(UUID tenantId, UUID afterIntentId, int limit) {
            calls++;
            return intents.stream().limit(limit).toList();
        }

        @Override public List<DepartmentRow> departments(UUID tenantId, UUID afterId, int limit) {
            calls++;
            return List.of();
        }

        @Override public List<PositionRow> positions(UUID tenantId, UUID afterId, int limit) {
            calls++;
            return List.of();
        }
    }
}
