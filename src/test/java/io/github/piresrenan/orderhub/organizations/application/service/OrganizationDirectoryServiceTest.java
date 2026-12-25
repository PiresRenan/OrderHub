package io.github.piresrenan.orderhub.organizations.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import io.github.piresrenan.orderhub.authorization.application.port.in.administration.AdministrativeGrantReadUseCase;
import io.github.piresrenan.orderhub.authorization.domain.model.AuthorizationDecision;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;
import io.github.piresrenan.orderhub.organizations.application.port.in.administration.PlatformAdministrationAccessDeniedException;
import io.github.piresrenan.orderhub.organizations.application.port.out.OrganizationDirectoryRepository;
import io.github.piresrenan.orderhub.organizations.domain.model.Organization;

/**
 * Why: a Platform permission must open only its own operation.
 * Covers: every permission held alone against the read, the creation and the grant read of an Organization.
 * Prevents: a weaker permission, such as the view of Organizations, reading who administers one.
 */
class OrganizationDirectoryServiceTest {
    private static final UUID ACTOR = UUID.randomUUID();
    private static final Organization ORGANIZATION = Organization.create(UUID.randomUUID(), "North");

    private final ExistingOrganization organizations = new ExistingOrganization();
    private PermissionCode held;
    private final OrganizationDirectoryService service = new OrganizationDirectoryService(
            grant -> grant.permission() == held ? AuthorizationDecision.ALLOW : AuthorizationDecision.DENY,
            new NoGrants(), organizations, Supplier::get,
            evidence -> { throw new AssertionError("a replay records nothing"); }, UUID::randomUUID);

    @Test
    void eachOperationNeedsItsOwnPermission() {
        var operations = Map.<PermissionCode, Runnable>of(
                PermissionCode.PLATFORM_ORGANIZATIONS_VIEW, () -> service.get(ACTOR, ORGANIZATION.id()),
                PermissionCode.PLATFORM_ORGANIZATIONS_MANAGE,
                () -> service.establish(ACTOR, ORGANIZATION.id(), ORGANIZATION.name(), UUID.randomUUID()),
                PermissionCode.PLATFORM_ORGANIZATION_GRANTS_MANAGE, () -> service.grants(ACTOR, ORGANIZATION.id(), null, 10));

        for (var permission : PermissionCode.values()) {
            held = permission;
            operations.forEach((required, operation) -> {
                organizations.calls = 0;
                if (required == permission) {
                    assertThatCode(operation::run).as("%s with its own permission", required).doesNotThrowAnyException();
                    return;
                }
                assertThatThrownBy(operation::run).as("%s with only %s", required, permission)
                        .isInstanceOf(PlatformAdministrationAccessDeniedException.class);
                assertThat(organizations.calls).as("%s refused before any lookup", required).isZero();
            });
        }
    }

    private static final class ExistingOrganization implements OrganizationDirectoryRepository {
        private int calls;

        @Override
        public Optional<Organization> find(UUID organizationId) {
            calls++;
            return Optional.of(ORGANIZATION);
        }

        @Override
        public boolean insertIfAbsent(Organization organization) {
            calls++;
            return false;
        }

        @Override
        public List<Organization> findActive(Collection<UUID> organizationIds) {
            calls++;
            return List.of(ORGANIZATION);
        }
    }

    private static final class NoGrants implements AdministrativeGrantReadUseCase {
        @Override
        public Capabilities capabilities(UUID userId) {
            return new Capabilities(List.of(), false);
        }

        @Override
        public GrantHolderPage organizationGrantHolders(UUID organizationId, UUID afterUserId, int limit) {
            return new GrantHolderPage(List.of(), null);
        }

        @Override
        public GrantHolderPage platformGrantHolders(UUID afterUserId, int limit) {
            return new GrantHolderPage(List.of(), null);
        }

        @Override
        public OrganizationScan scanAdministeredOrganizations(UUID userId, UUID afterId, int limit) {
            return new OrganizationScan(List.of(), false);
        }
    }
}
