package io.github.piresrenan.orderhub.authorization.application.service;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import io.github.piresrenan.orderhub.authorization.application.port.in.administration.PlatformGrantAdministrationUseCase;
import io.github.piresrenan.orderhub.authorization.application.port.out.AdministrativeGrantMutationResult;
import io.github.piresrenan.orderhub.authorization.application.port.out.AuthorizationTransactionExecutor;
import io.github.piresrenan.orderhub.authorization.application.port.out.PlatformGrantLockRepository;
import io.github.piresrenan.orderhub.authorization.application.port.out.PlatformGrantLockRepository.HeldGrant;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeGrant;
import io.github.piresrenan.orderhub.authorization.domain.model.AdministrativeScope;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;

/** The rules of ADR-0031, decided on locked rows in the transaction of the write and its evidence. */
public final class PlatformGrantAdministrationService implements PlatformGrantAdministrationUseCase {

    private final AuthorizationTransactionExecutor transactions;
    private final PlatformGrantLockRepository locks;
    private final AuditedAdministrativeGrantMutationService mutations;

    /** Wires the rules to the locks and the audited mutation, which joins the same transaction. */
    public PlatformGrantAdministrationService(AuthorizationTransactionExecutor transactions,
            PlatformGrantLockRepository locks, AuditedAdministrativeGrantMutationService mutations) {
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.locks = Objects.requireNonNull(locks, "locks");
        this.mutations = Objects.requireNonNull(mutations, "mutations");
    }

    @Override
    public Outcome grant(UUID actorUserId, UUID targetUserId, PermissionCode permission, UUID correlationId,
            BooleanSupplier targetCanSignIn) {
        var grant = new AdministrativeGrant(targetUserId, AdministrativeScope.platform(), permission);
        Objects.requireNonNull(actorUserId, "actorUserId");
        return transactions.execute(() -> {
            var held = locks.lockActorGrants(actorUserId, permission);
            if (!held.contains(PermissionCode.PLATFORM_GRANTS_MANAGE) || !held.contains(permission)
                    || actorUserId.equals(targetUserId)) {
                return Outcome.DENIED;
            }
            if (!targetCanSignIn.getAsBoolean()) {
                return Outcome.TARGET_NOT_FOUND;
            }
            return mutations.grant(actorUserId, grant, correlationId) == AdministrativeGrantMutationResult.GRANTED
                    ? Outcome.APPLIED : Outcome.NO_CHANGE;
        });
    }

    @Override
    public Outcome revoke(UUID actorUserId, UUID targetUserId, PermissionCode permission, UUID correlationId,
            BooleanSupplier targetExists, Predicate<UUID> canSignIn) {
        var grant = new AdministrativeGrant(targetUserId, AdministrativeScope.platform(), permission);
        Objects.requireNonNull(actorUserId, "actorUserId");
        return transactions.execute(() -> {
            var rows = locks.lockForRevocation(actorUserId, permission);
            if (!rows.contains(new HeldGrant(actorUserId, PermissionCode.PLATFORM_GRANTS_MANAGE))) {
                return Outcome.DENIED;
            }
            if (!targetExists.getAsBoolean()) {
                return Outcome.TARGET_NOT_FOUND;
            }
            var holders = rows.stream().filter(row -> row.permission() == permission).map(HeldGrant::userId).toList();
            if (holders.contains(targetUserId)
                    && holders.stream().filter(holder -> !holder.equals(targetUserId)).noneMatch(canSignIn)) {
                return Outcome.LAST_HOLDER;
            }
            return mutations.revoke(actorUserId, grant, correlationId) == AdministrativeGrantMutationResult.REVOKED
                    ? Outcome.APPLIED : Outcome.NO_CHANGE;
        });
    }
}
