# ADR-0031 — Platform authority of the first operator and administration of Platform grants

Status: ACCEPTED. The status becomes TESTED only with the qualification evidence of the implementation.

Task: OH-030, [Issue #62](https://github.com/PiresRenan/OrderHub/issues/62).

Classification: **v1.0.0 release scope**, admitted by the 2026-09-30 scope amendment recorded in ADR-0020.
It amends the grant of [ADR-0022](ADR-0022-retained-first-operator-bootstrap.md) and adds three operations.

## Context

The first operator received only `PLATFORM_TENANTS_MANAGE`, and no public operation could grant a Platform
permission. Organization administration was therefore inoperable in a retained deployment, and nobody could
ever succeed or join the first operator.

## Decision

### The permission

`PLATFORM_GRANTS_MANAGE` is a new Platform-scope permission: it administers Platform grants and nothing else.
`PLATFORM_ORGANIZATION_GRANTS_MANAGE` is not reused, because that would silently turn whoever manages the grants
of an Organization into an owner of the Platform.

### The first operator

The ceremony of ADR-0022 grants the five Platform permissions, each newly applied, in the same transaction:
`PLATFORM_ORGANIZATIONS_VIEW`, `PLATFORM_ORGANIZATIONS_MANAGE`, `PLATFORM_TENANTS_MANAGE`,
`PLATFORM_ORGANIZATION_GRANTS_MANAGE` and `PLATFORM_GRANTS_MANAGE`. Its evidence records the whole list in
`granted_permissions`; `granted_permission` keeps its value, so the previous application version can still
write during a rollout.

Installations whose ceremony completed with the earlier single permission are not supported; none exists.

### Operations

| Method and path | Operation | Answer |
|---|---|---|
| `GET /platform/administrative-grants?limit&afterUserId` | `platformListPlatformGrants` | `200`, one item per User with its permission codes |
| `PUT /platform/administrative-grants/{userId}/permissions/{permissionCode}` | `platformGrantPlatformPermission` | `204` |
| `DELETE /platform/administrative-grants/{userId}/permissions/{permissionCode}` | `platformRevokePlatformPermission` | `204` |

All three require `PLATFORM_GRANTS_MANAGE`, evaluated before any lookup of a target. The grantable list is
closed: the five Platform permissions. Any other code, including an Organization or a Tenant permission, is the
`400` of the administration family. `PUT` and `DELETE` state the wanted state, so a repeat is safe.

### Rules, decided inside the transaction of the write and its evidence

Grant:

1. the rows of the actor — `PLATFORM_GRANTS_MANAGE` and the requested code — are locked in
   `(user_id, permission_code)` order and read again; without both the answer is `403`;
2. the target is not the actor (`403`);
3. the target can sign in: it has an active external identity at an issuer that the server configuration still
   names (`404`);
4. the grant and its evidence are written; an existing grant writes `NO_CHANGE` evidence.

Revoke:

1. every row of the requested code and the actor's `PLATFORM_GRANTS_MANAGE` row are locked in the same order;
   without that last row the answer is `403`;
2. the target is an existing User (`404`);
3. another holder of the code can sign in (`409`); the actor may remove itself when one can;
4. the deletion and its evidence are written; an absent grant writes `NO_CHANGE` evidence.

Both acquire their locks in one order, so they cannot deadlock. A second transaction that waited reads what the
first one committed: a revoked actor is refused, and a holder that disappeared is no longer counted. A holder
committed while a revocation waits may not be counted, which can only refuse a revocation, never allow one.

A holder keeps the ability to sign in: a grant requires it, and unlinking the last usable external identity of a
User is refused by `ExternalIdentityLifecycleService.unlink`. Only taking an issuer out of the server
configuration can end it, so a revocation counts the holders who can sign in and not the rows.

### Recent passkey proof

OrderHub cannot prove from the token that the person used a passkey recently. The BFF requires it
(its ADR-0013). **Every client registered to issue these commands must require a recent passkey proof**; a
client that cannot must not be registered for them.

## Threat model

| Threat | Control | Residual risk |
|---|---|---|
| Self-grant | a grant to the actor is refused, and the actor must hold what it grants | none through the API |
| Collusion | two holders are needed to move authority to a third; every change is append-only evidence naming the actor | two colluding holders can grant each other what each already holds |
| Race between revocations | the rows of the code are locked in one order and read again | a waiting revocation can be refused and retried |
| Loss of the last holder | no revocation leaves a permission without a holder who can sign in; identity unlink protects the last identity | loss of the credentials of every holder is Identity recovery; loss of every person remains unsupported (ADR-0022) |
| Implicit permission | no wildcard and no hierarchy: each operation requires one named permission | a new Platform permission is held by nobody until the ceremony and this list name it |
| Token without recent passkey proof | required of every registered client | OrderHub trusts that registration; a stolen unexpired token of a holder can issue these commands |

## Migrations

V53 inserts the permission, widens the two closed lists of the grant evidence and adds `granted_permissions`,
with `NOT VALID` checks; V54 validates them. The previous application version may run at the same time.

## Rejected alternatives

- **Reusing `PLATFORM_ORGANIZATION_GRANTS_MANAGE`:** a silent escalation.
- **A grant of every Platform permission with one command:** the list stays explicit, one permission per command.
- **A recovery endpoint or emergency account:** a standing bypass.
