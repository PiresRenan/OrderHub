package io.github.piresrenan.orderhub.authorization.application.service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.authorization.application.port.in.administration.AdministrativeGrantReadUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.out.AdministrativeGrantReadRepository;

/** Reads grants with one statement per call and one extra row to detect the end of a scan. */
public final class AdministrativeGrantReadService implements AdministrativeGrantReadUseCase {
    private final AdministrativeGrantReadRepository grants;

    /** Wires the read repository. */
    public AdministrativeGrantReadService(AdministrativeGrantReadRepository grants) {
        this.grants = Objects.requireNonNull(grants, "grants");
    }

    @Override
    public Capabilities capabilities(UUID userId) {
        var row = grants.capabilities(Objects.requireNonNull(userId, "userId"));
        return new Capabilities(row.platformPermissions(), row.hasOrganizationGrants());
    }

    @Override
    public GrantHolderPage organizationGrantHolders(UUID organizationId, UUID afterUserId, int limit) {
        Objects.requireNonNull(organizationId, "organizationId");
        checkLimit(limit);
        return page(grants.holders(organizationId, afterUserId, limit + 1), limit);
    }

    @Override
    public GrantHolderPage platformGrantHolders(UUID afterUserId, int limit) {
        checkLimit(limit);
        return page(grants.platformHolders(afterUserId, limit + 1), limit);
    }

    private static GrantHolderPage page(List<AdministrativeGrantReadRepository.HolderRow> rows, int limit) {
        var page = rows.stream().limit(limit).map(row -> new GrantHolder(row.userId(), row.permissionCodes())).toList();
        return new GrantHolderPage(page, rows.size() > limit ? page.getLast().userId() : null);
    }

    @Override
    public OrganizationScan scanAdministeredOrganizations(UUID userId, UUID afterId, int limit) {
        Objects.requireNonNull(userId, "userId");
        checkLimit(limit);
        var ids = grants.organizationIds(userId, afterId, limit + 1);
        return new OrganizationScan(ids.stream().limit(limit).toList(), ids.size() > limit);
    }

    private static void checkLimit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit");
        }
    }
}
