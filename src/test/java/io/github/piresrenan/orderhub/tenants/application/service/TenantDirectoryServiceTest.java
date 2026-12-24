package io.github.piresrenan.orderhub.tenants.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.tenants.application.model.TenantAdministrativeAuditEvidence;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.TenantAdministrationAccessDeniedException;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.TenantAdministrationConflictException;
import io.github.piresrenan.orderhub.tenants.application.port.in.administration.TenantAdministrationNotFoundException;
import io.github.piresrenan.orderhub.tenants.application.port.out.TenantAdministrativeAuditRepository;
import io.github.piresrenan.orderhub.tenants.application.port.out.TenantDirectoryRepository;
import io.github.piresrenan.orderhub.tenants.domain.model.Tenant;

/**
 * Why: the Tenant directory must answer permission first, create once and never change an existing Tenant.
 * Covers: denial before any repository call, new and repeated and conflicting establishment, evidence only on
 * creation, keyset paging with the end signalled only by a null cursor, and the page-size bounds.
 * Prevents: a read before the permission check, a second evidence row for a replay, and a rename through PUT.
 */
class TenantDirectoryServiceTest {
    private static final UUID ACTOR = UUID.randomUUID();

    private final FakeTenants tenants = new FakeTenants();
    private final List<TenantAdministrativeAuditEvidence> evidence = new ArrayList<>();
    private boolean allowed = true;
    private final TenantDirectoryService service = new TenantDirectoryService(
            grant -> allowed && grant.permission() == PermissionCode.PLATFORM_TENANTS_MANAGE
                    ? AuthorizationDecision.ALLOW : AuthorizationDecision.DENY,
            tenants, Supplier::get, evidence::add, UUID::randomUUID);

    @Test
    void deniedActorTouchesNothing() {
        allowed = false;
        var id = UUID.randomUUID();

        assertThatThrownBy(() -> service.get(ACTOR, id)).isInstanceOf(TenantAdministrationAccessDeniedException.class);
        assertThatThrownBy(() -> service.list(ACTOR, null, 10)).isInstanceOf(TenantAdministrationAccessDeniedException.class);
        assertThatThrownBy(() -> service.establish(ACTOR, id, "Name", UUID.randomUUID()))
                .isInstanceOf(TenantAdministrationAccessDeniedException.class);

        assertThat(tenants.calls).isZero();
        assertThat(evidence).isEmpty();
    }

    @Test
    void establishCreatesOnceThenReplaysThenRefusesAnotherName() {
        var id = UUID.randomUUID();

        var first = service.establish(ACTOR, id, "  Acme  ", UUID.randomUUID());
        var replay = service.establish(ACTOR, id, "Acme", UUID.randomUUID());

        assertThat(first.created()).isTrue();
        assertThat(first.tenant().name()).isEqualTo("Acme");
        assertThat(first.tenant().status()).isEqualTo("ACTIVE");
        assertThat(replay.created()).isFalse();
        assertThat(replay.tenant()).isEqualTo(first.tenant());
        assertThatThrownBy(() -> service.establish(ACTOR, id, "Other", UUID.randomUUID()))
                .isInstanceOf(TenantAdministrationConflictException.class);
        assertThat(service.get(ACTOR, id).name()).isEqualTo("Acme");
        assertThat(evidence).hasSize(1);
        assertThat(evidence.getFirst().tenantId()).isEqualTo(id);
    }

    @Test
    void sameNameUnderANewIdentifierIsAnotherTenant() {
        var first = service.establish(ACTOR, UUID.randomUUID(), "Acme", UUID.randomUUID());
        var second = service.establish(ACTOR, UUID.randomUUID(), "Acme", UUID.randomUUID());

        assertThat(first.created()).isTrue();
        assertThat(second.created()).isTrue();
        assertThat(evidence).hasSize(2);
    }

    @Test
    void getOfAnAbsentTenantAfterAuthorizationIsNotFound() {
        assertThatThrownBy(() -> service.get(ACTOR, UUID.randomUUID())).isInstanceOf(TenantAdministrationNotFoundException.class);
    }

    @Test
    void pagesByIdentifierAndSignalsTheEndOnlyWithANullCursor() {
        for (var index = 0; index < 5; index++) {
            service.establish(ACTOR, UUID.randomUUID(), "Tenant " + index, UUID.randomUUID());
        }
        var seen = new ArrayList<UUID>();
        UUID after = null;
        var pages = 0;
        do {
            var page = service.list(ACTOR, after, 2);
            page.items().forEach(item -> seen.add(item.id()));
            after = page.nextAfterId();
            pages++;
        } while (after != null);

        assertThat(pages).isEqualTo(3);
        assertThat(seen).hasSize(5).isSorted().doesNotHaveDuplicates();
        assertThat(service.list(ACTOR, null, 5).nextAfterId()).as("an exactly full last page ends").isNull();
        assertThat(service.list(ACTOR, null, 4).nextAfterId()).isNotNull();
    }

    @Test
    void refusesPageSizesOutsideOneToOneHundred() {
        assertThatThrownBy(() -> service.list(ACTOR, null, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(ACTOR, null, 101)).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.list(ACTOR, null, 100).items()).isEmpty();
    }

    private static final class FakeTenants implements TenantDirectoryRepository {
        private final TreeMap<UUID, Tenant> rows = new TreeMap<>(Comparator.naturalOrder());
        int calls;

        @Override
        public List<Tenant> findPage(UUID afterId, int limit) {
            calls++;
            return rows.values().stream().filter(tenant -> afterId == null || tenant.id().compareTo(afterId) > 0)
                    .limit(limit).toList();
        }

        @Override
        public Optional<Tenant> find(UUID tenantId) {
            calls++;
            return Optional.ofNullable(rows.get(tenantId));
        }

        @Override
        public boolean insertIfAbsent(Tenant tenant) {
            calls++;
            return rows.putIfAbsent(tenant.id(), tenant) == null;
        }
    }
}
