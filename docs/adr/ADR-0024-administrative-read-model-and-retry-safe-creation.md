# ADR-0024 — Administrative read model and retry-safe Platform creation

Status: ACCEPTED — the design review approved this decision on 2026-09-30 with two conditions,
both incorporated below (names are not unique; the Organization reads and the grant index are in
scope). Nothing is implemented yet. The status becomes TESTED only with the qualification evidence
of the implementation.

Task: OH-028, [Issue #62](https://github.com/PiresRenan/OrderHub/issues/62).

Classification: **v1.0.0 release scope**, admitted by the 2026-09-30 scope amendment recorded in
ADR-0020. It is an additive administrative HTTP contract for a first-party administration console
that reaches OrderHub through a BFF client. It does not change the behaviour of any existing
operation; the two existing creation operations only gain a `deprecated` marker.

## Context

On 2026-09-29 the owner decided that the product's first release includes an administration
console for Platform, Organization and Tenant workforce administration, including Staff
activation. Authorization remains exclusively in OrderHub. The console must never guess the
outcome of an administrative command: every command it issues needs either a retry identity or a
side-effect-free read that reconciles an unknown outcome.

On 2026-09-30 the owner further decided that:

- Organization administration becomes operable in retained deployments: new installations give the
  first operator the complete Platform administrative permission set, and Platform-scope grants can
  be administered with self-grant prohibition and last-holder protection;
- system functional roles make least-privilege Staff provisioning possible;
- an optional, administrator-entered Staff label may be recorded at provisioning;
- v1.0.0 is released only with these capabilities.

Each of those three capabilities has its own ADR. This ADR covers only the read model and
retry-safe creation.

The current contract was built for API clients running known journeys, not for an interactive
console.

## Problem (evidence on `pre-release@21788f05`, OpenAPI sha256 `ba175bc7…c1dc8a`)

1. **Two administrative reads only.** `GET /platform/organizations` (`platformListOrganizations`,
   `PLATFORM_ORGANIZATIONS_VIEW`) and `GET /organizations/{organizationId}/tenants`
   (`organizationListTenants`, `ORGANIZATION_TENANTS_VIEW`, anti-enumerating) both return unpaged
   arrays. `OrganizationAdministrationService.listTenants` resolves each attached Tenant with one
   lookup, so its work grows with the Organization.
2. **No Platform read of Tenants.** A Platform operator cannot list Tenants or read one Tenant's
   status or placement.
3. **No Tenant workforce reads.** There is no Staff directory, no read of open provisioning
   intents and no read of the departments, positions and roles that `StaffProvisioningRequest`
   requires (`departmentId` and `positionId` are required; `initialRoleCode` is optional).
   Membership commands address an internal User UUID (`subjectId`) that no read discloses.
4. **No read of one Organization or of its grants, and no Organization discovery.** An
   Organization administrator cannot find the Organizations it administers, and a Platform
   operator cannot read one Organization or its administrative grants.
5. **Creation is not retry-safe.** `platformCreateTenant` and `platformCreateOrganization` assign a
   server-generated id on every call (`AdministrationController.createTenant`,
   `TenantAdministrationService.create`). A retry after a lost `201` creates a second resource, and
   no read tells the client whether the first attempt committed. Their `Location` headers name
   `/platform/tenants/{id}` and `/platform/organizations/{id}`, which are not served.
6. The other administrative commands are already retry-safe or become reconcilable once reads
   exist (table "Reconciliation of existing commands" below).

## Facts that bound the console (verified on `21788f05`)

- **F1 — Platform authority in a retained deployment.** The first-operator ceremony grants exactly
  `PLATFORM_TENANTS_MANAGE` (ADR-0022; `FirstOperatorPlatformAuthorityService.INITIAL_PERMISSION`;
  V46 `CHECK (granted_permission = 'PLATFORM_TENANTS_MANAGE')`). No public operation grants a
  Platform-scope permission: `platformGrantOrganizationPermission` accepts only
  `ORGANIZATION_TENANTS_VIEW` at Organization scope. Operations that require
  `PLATFORM_ORGANIZATIONS_VIEW`, `PLATFORM_ORGANIZATIONS_MANAGE` or
  `PLATFORM_ORGANIZATION_GRANTS_MANAGE` are therefore unreachable in a retained deployment until
  the Platform-authority capability decided on 2026-09-30 is implemented by its own ADR.
- **F2 — Workforce catalog of a retained Tenant.** The only departments, positions and roles are
  those the first-Staff ceremony creates: department and position `INITIAL_GOVERNANCE_V1` (band
  `TENANT_GOVERNANCE`) and the Tenant role `INITIAL_TENANT_GOVERNANCE_V1` with 17 permissions
  (`PostgreSqlColdStartStaffRepository`, `ColdStartStaffAuthorizationService`). No migration seeds
  system roles yet; the system functional roles decided on 2026-09-30 are added by their own ADR.
  No public operation creates departments, positions or roles, or assigns a role after
  provisioning.
- **F3 — No human-readable Staff attribute.** OrderHub stores no name or label for Staff; membership
  commands address internal User UUIDs. The optional Staff label decided on 2026-09-30 is added to
  the Staff directory (operation 4) by its own ADR.

OH-028 neither depends on nor changes F1–F3. Its reads return whatever the other capabilities
later create.

## Decision

### Scope

**In:** the 13 operations below; `deprecated` markers on the two non-retry-safe creation
operations; three additive migrations (V50 to V52): one column and two indexes.

**Out:** any Customer-related operation; creating or changing departments, positions or roles;
assigning or revoking roles after provisioning; the first-operator ceremony change and Platform-scope
grant administration; the seeding of system roles; the Staff label; any change to the behaviour,
payload or status codes of an existing operation.

### Common rules

- **Actor.** The bearer-bound internal User from the existing authentication chain. No
  caller-supplied actor identifier. Provider claims are never consulted.
- **Families and failures.**
  - *Platform family* (`/platform/...`): the Platform permission is evaluated **before** any target
    lookup. Missing permission gives the existing `403 administration-access-denied`; an authorized
    lookup of an absent target gives the existing `404 administrative-target-not-found`; a state
    conflict gives the existing `409 administrative-state-conflict`.
  - *Tenant administration family* (`/administration/tenants/{tenantId}/...`): the Tenant must be
    ACTIVE, the actor membership ACTIVE, and the named Tenant Staff permission effective through
    the existing Workforce and Authorization composition. Every failure, including an absent
    Tenant, gives the existing uniform `403 identity-lifecycle-unavailable`. There is no Tenant or
    target existence oracle.
  - *Self-scoped family* (operations 9 and 13): no per-target error exists; filtering never
    produces 5xx.
  - Malformed parameters give the existing 400 of the family. Persistence failure gives the
    existing sanitized 5xx.
- **Pagination.** `limit` 1–100, default 50; an exclusive cursor named after its key; `next…` is
  `null` only at the end. Where rows are filtered after the index scan, the ADR-0021 scan rules
  apply: short and empty pages with a non-null cursor are valid, filtered rows still advance the
  cursor, and clients must not infer the end from a short page. Pages are current-state reads, not
  snapshots. No total counts.
- **Caching.** Every successful response carries `Cache-Control: no-store`.
- **Bounded work.** Each request issues a fixed number of SQL statements, independent of data
  volume and of how many rows are filtered. Tests assert the count.
- **Ownership.** Each module reads only its own schema. Cross-module data is composed through named
  interfaces in the direction existing dependencies already take (Organizations → Tenants;
  Workforce → Users and Authorization). No cross-schema join. Spring Modulith verification stays
  green.
- **Privacy.** No response contains a credential, secret digest, request fingerprint, correlation
  id, issuer, subject or Customer data. OH-028 adds no personal-data field. Identifiers and names
  never enter logs, metric labels or Problem Details.
- **No new permission code.** The operations reuse `PLATFORM_TENANTS_MANAGE`,
  `PLATFORM_ORGANIZATIONS_VIEW`, `PLATFORM_ORGANIZATIONS_MANAGE`,
  `PLATFORM_ORGANIZATION_GRANTS_MANAGE`, `TENANT_MEMBERS_VIEW` and `TENANT_MEMBERS_MANAGE`.
- **Names are not unique.** `tenants.tenants` and `organizations.organizations` constrain only the
  identifier (primary key) and the format of the name. Two Tenants or two Organizations may share a
  name. Retry safety never relies on names: it comes from the client's per-intention identifier.

### Operations

| # | Operation | operationId | Authority | Success |
|---|---|---|---|---|
| 1 | `GET /platform/tenants?limit&afterId` | `platformListTenants` | `PLATFORM_TENANTS_MANAGE` | `200 PlatformTenantPage` |
| 2 | `GET /platform/tenants/{tenantId}` | `platformGetTenant` | `PLATFORM_TENANTS_MANAGE` | `200 PlatformTenantView` |
| 3 | `PUT /platform/tenants/{tenantId}` | `platformEstablishTenant` | `PLATFORM_TENANTS_MANAGE` | `201` or `200 PlatformTenantView` |
| 4 | `GET /administration/tenants/{tenantId}/staff?limit&afterId` | `identityListTenantStaff` | `TENANT_MEMBERS_VIEW` | `200 TenantStaffPage` |
| 5 | `GET /administration/tenants/{tenantId}/staff-provisioning?limit&afterId` | `identityListOpenStaffProvisioning` | `TENANT_MEMBERS_MANAGE` | `200 OpenStaffProvisioningPage` |
| 6 | `GET /administration/tenants/{tenantId}/workforce/departments?limit&afterId` | `identityListWorkforceDepartments` | `TENANT_MEMBERS_MANAGE` | `200 WorkforceDepartmentPage` |
| 7 | `GET /administration/tenants/{tenantId}/workforce/positions?limit&afterId` | `identityListWorkforcePositions` | `TENANT_MEMBERS_MANAGE` | `200 WorkforcePositionPage` |
| 8 | `GET /administration/tenants/{tenantId}/workforce/roles?limit&afterCode` | `identityListWorkforceRoles` | `TENANT_MEMBERS_MANAGE` | `200 WorkforceRolePage` |
| 9 | `GET /identity/administrative-capabilities` | `identityAdministrativeCapabilities` | self | `200 AdministrativeCapabilities` |
| 10 | `GET /platform/organizations/{organizationId}` | `platformGetOrganization` | `PLATFORM_ORGANIZATIONS_VIEW` | `200 AdministrativeOrganization` |
| 11 | `PUT /platform/organizations/{organizationId}` | `platformEstablishOrganization` | `PLATFORM_ORGANIZATIONS_MANAGE` | `201` or `200 AdministrativeOrganization` |
| 12 | `GET /platform/organizations/{organizationId}/administrative-grants?limit&afterUserId` | `platformListOrganizationGrants` | `PLATFORM_ORGANIZATION_GRANTS_MANAGE` | `200 OrganizationGrantPage` |
| 13 | `GET /organizations?limit&afterId` | `organizationDiscoverAdministered` | self: ACTIVE Organizations where the caller holds an Organization-scope grant | `200 AdministeredOrganizationPage` |

### Retry-safe creation (operation 3; operation 11 identically)

```http
PUT /platform/tenants/{tenantId}
Content-Type: application/json

{"name": "<AdministrativeNameRequest.name>"}
```

- **Identity.** The client assigns the Tenant id, one new id per creation intention. It must be a
  canonical RFC 9562 UUID of version 4 or 7; the nil and max UUIDs and every other version are
  rejected with 400. The body is the existing `AdministrativeNameRequest`.
- **Outcomes.**
  - No Tenant with this id: create it ACTIVE and unattached, append the existing `CREATE_TENANT /
    APPLIED` evidence in the same transaction, and return `201` with `Location:
    /platform/tenants/{tenantId}` and `PlatformTenantView`.
  - A Tenant with this id exists and its stored name equals the normalized requested name: return
    `200` with its current `PlatformTenantView`. Nothing is mutated and no evidence is appended.
  - A Tenant with this id exists with another name: `409 administrative-state-conflict`, the only
    conflict this operation returns. Nothing is mutated and no evidence is appended. Repeating the
    identical request returns the same `409`, because no operation renames or deletes a Tenant.
    OrderHub does not record which client request created a Tenant, so it cannot tell whether the
    existing Tenant came from an earlier request that used this id with different facts (a client
    defect) or from an unrelated request, and the Problem Details disclose neither. A client that
    assigns a fresh random id to each creation intention and never changes the facts of a
    dispatched intention reaches this state only through a defect or a practically impossible
    collision. It must not repeat the request or silently create again under a new id; it may read
    operation 2 to show the existing Tenant, and leaves the decision to the operator.
  - Missing `PLATFORM_TENANTS_MANAGE`: `403` before any lookup.
- **Names are not a retry guard.** A `PUT` with a new id and the name of an existing Tenant creates
  another Tenant, as the existing `POST` does.
- **Never an update.** The operation never changes the status, placement or name of an existing
  Tenant.
- **Concurrency.** One transaction runs `INSERT … ON CONFLICT (id) DO NOTHING RETURNING`. When no
  row is returned, it reads the row and compares names. Two concurrent requests with the same id
  and name yield one `201` and one `200`; with different names, one `201` and one `409`. There is
  no process-local lock.
- **Replay equivalence** is the id plus the normalized name, compared as exact code points. The
  normalization is the existing `String.strip()` of `Tenant.create` and `Organization.create`: it
  removes leading and trailing code points for which `Character.isWhitespace` is true, which are
  U+0009–U+000D, U+001C–U+0020, U+1680, U+2000–U+2006, U+2008–U+200A, U+2028, U+2029, U+205F and
  U+3000. This is exactly the whitespace class of the published `AdministrativeNameRequest`
  pattern. Clients that compare names must use that class, not a platform trim: JavaScript
  `String.prototype.trim()` keeps U+001C–U+001F and removes U+00A0, U+2007, U+202F and U+FEFF. The
  normalization and the published pattern are part of this contract and change together, only in
  a way that keeps previously accepted requests equivalent. No rename operation exists. A future
  rename must preserve this equivalence in the same change, for example by persisting the creation
  name.
- **Legacy creation.** `POST /platform/tenants` and `POST /platform/organizations` keep their exact
  behaviour and are marked `deprecated: true` in the generated contract, with the reason "not
  retry-safe; use the PUT form". Retry-safe consumers must not use them.
- **Reconciliation.** After an unknown outcome the client either repeats the same `PUT`, which
  converges to exactly one Tenant (`201` or `200`), or reads operation 2 without side effects:
  `404` means not created and the same `PUT` may be sent; `200` with the same name means created;
  `200` with another name is the `409` situation above.

The existing issuance commands use a client `operationId` plus a request fingerprint because they
create a server-assigned identifier together with a one-time secret that the client cannot know in
advance. A Tenant or Organization carries no secret, so its own identifier can be the retry
identity. This gives a side-effect-free reconciliation read and needs no separate operation
registry.

### Reads — projections and bounds

**Operations 1–2, `PlatformTenantView`:** `{id, name, status, organizationId}` where
`organizationId` is `null` when unattached. The list is a keyset scan of `tenants.tenants` by
primary key (`id > afterId ORDER BY id LIMIT limit + 1`) plus one batched placement read of the
page's ids through the Organizations primary key `tenant_placements(tenant_id)`. Nothing is
filtered, so pages are full until the end. The detail performs one Tenants read and one placement
read. Tenants owns the scan; Organizations composes the placement, which is the existing dependency
direction.

**Operation 4, `TenantStaffMember`:** `{staffId, subjectId, staffStatus, membershipStatus,
departmentId, departmentName, positionId, positionTitle, authorityBand, roleCodes, staffSince}`.
`subjectId` is the internal User UUID used by the existing membership commands. `staffSince` is the
Staff profile creation time (V50 `created_at`), and `null` when nobody knows the date: a profile that
existed before V50 and has no `CONSUMED` evidence is never given an invented date.

- Workforce scans its own relations for the Tenant by `staff_id` through the existing
  `UNIQUE (tenant_id, staff_id)`; placement, department and position are joined inside the
  Workforce schema.
- Users returns the membership status of the page's User ids through `UNIQUE (tenant_id, user_id)`
  in one statement.
- Authorization returns the Tenant role codes of the page's User ids through
  `idx_authorization_role_assignments_subject_scope (tenant_id, user_id)` in one statement.
- Every Staff of the Tenant is listed whatever its status. Customer-only memberships are never
  listed. No workforce-ceiling filtering is applied to reads; commands keep their ceilings.
- Platform authority never reads a Tenant's Staff directory.

**Operation 5, `OpenStaffProvisioning`:** `{intentId, kind, operationId, departmentId, positionId,
initialRoleCode, issuedByUserId, issuedAt, expiresAt}` where `kind` is `INITIAL` or `STANDARD`.
Open means not consumed, not cancelled and `expires_at` later than the database time of the read.
The scan uses the V51 partial index and keysets by `intent_id`. Expired rows are filtered after the
scan and still advance the cursor. The kind comes from the Workforce issuance evidence in the same
schema. No credential, digest, fingerprint or correlation id is returned.

**Operations 6–8, workforce catalog:** departments `{id, code, name}` and positions `{id, code,
title, authorityBand}` keyset by id inside the Tenant through their existing Tenant-scoped unique
keys. Roles `{code, authorityBand, privileged}` list the Tenant's custom roles plus system roles
that are not `SYSTEM_LOCKED`, ordered and keyset by `code`. `privileged` uses the same rule as
`RoleDelegationPolicy`: `TENANT_PROTECTED` or band `TENANT_GOVERNANCE`. A listed role is not a
promise that the actor may assign it; the provisioning command keeps enforcing delegation. The
authority is `TENANT_MEMBERS_MANAGE`, because the only purpose of these reads is completing a
provisioning request.

**Operation 9, `AdministrativeCapabilities`:** `{userId, platformPermissions, hasOrganizationGrants}`
for the caller only. It is presentation data, never authority, and must not be cached as
authority. It returns the caller's own internal User id, which is already disclosed to its owner
by other operations.

**Operations 10–13, Organizations:** operation 10 returns the existing `AdministrativeOrganization`.
Operation 12 returns one item per User, `{userId, permissionCodes}`, keyset by `userId` over the V52
grant index. Operation 13 follows ADR-0021 exactly: the caller's Organization grants are scanned
through the existing `UNIQUE (user_id, scope_type, scope_id, permission_code)`, one batched
Organizations read keeps ACTIVE Organizations, and filtered rows advance the cursor.

### Migrations V50 to V52 (additive, forward-only)

The design said V47; V47 to V49 were taken by the database-account and digest work, so the
numbers are V50 to V52.

- V50 adds `workforce.staff_profiles.created_at timestamptz` (nullable, default
  `CURRENT_TIMESTAMP` for new rows) and backfills it from the `CONSUMED` provisioning evidence;
  profiles without that evidence stay `NULL`.
- V51 `CREATE INDEX CONCURRENTLY ix_workforce_provisioning_intents_open ON
  workforce.staff_provisioning_intents (tenant_id, intent_id) WHERE consumed_at IS NULL AND
  cancelled_at IS NULL`.
- V52 `CREATE INDEX CONCURRENTLY ix_authorization_administrative_grants_scope ON
  access_control.administrative_grants (scope_type, scope_id, user_id)`.
- V51 and V52 run outside a transaction (`executeInTransaction=false`) with `lock_timeout` of 5 s,
  so a long writer fails the build instead of queueing every other statement behind it.
- Flyway's default PostgreSQL lock is a transaction that stays open during the migration, and a
  concurrent index build waits for every open transaction, itself included: the migration test
  shows it failing with SQLSTATE 55P03. Every migrating path therefore sets
  `spring.flyway.postgresql.transactional-lock=false` (a session advisory lock), and the test shows
  two migrators started together still apply each version once.
- V1 to V49 and B44 remain byte-identical. V50 to V52 are qualified on the historical and
  fresh-install paths.

### Bounded work and plans

Each operation issues a fixed number of statements, whatever the page holds. The test
`SeededAdministrativeReadsBoundsE2ETest` counts the statements of every request through the real
socket and compares a page of one row with a page of up to 100 rows (the Tenant list is measured
with more than 100 Tenants present). The count includes the authentication, authorization and
audit statements of the request.

| Operation | Statements |
|---|---|
| Tenant list / detail / establish | 4 / 4 / 5 |
| Organization detail / establish | 3 / 4 |
| Organization grants / discovery / capabilities | 4 / 3 / 2 |
| Staff / open invitations | 14 / 12 |
| Departments / positions / roles | 12 / 12 / 12 |

The written maximum is 14 statements per request. The workforce reads spend most of that on the
uniform authority check (membership, Tenant state and the current permission envelope).

`EXPLAIN (ANALYZE, BUFFERS)` on PostgreSQL 18.6 with synthetic data (10 000 Tenants; 5 000 Staff
with placements in one Tenant plus 5 000 in others; 5 000 intents of which 10 open, each with
issuance evidence; 5 200 Organization grants, 200 of them on one Organization), after `ANALYZE`:

| Statement | Plan | Execution |
|---|---|---|
| Tenants, first page of 101 | index scan `pk_tenants`, 101 buffers | 0.19 ms |
| Tenants, page after a middle id | index scan `pk_tenants`, 102 buffers | 0.36 ms |
| Staff, page after a middle id | `uq_workforce_staff_tenant_identity`, merge with the placement key, index joins to department and position, 3 104 buffers | 2.2 ms |
| Open intents, first page | `ix_workforce_provisioning_intents_open` (2 buffers) then `uq_provisioning_event_issuance`, 10 rows | 0.14 ms |
| Open intents, page after a middle id | same plan, 6 rows | 0.13 ms |
| Grant holders of one Organization | `ix_authorization_administrative_grants_scope`, incremental sort, group, 101 rows | 0.26 ms |
| Organizations of one User | index-only scan `uq_authorization_administrative_grant_identity` | 0.05 ms |

The open-intent scan reads only open rows, so 4 990 closed intents cost nothing. The Staff read is
the heaviest: the merge with the placement key reads placements up to the page boundary, so its
cost grows with the position of the cursor in a Tenant (3 104 buffers at the middle of 5 000),
not with the page size. It stays at milliseconds for the Tenant sizes in scope; a Tenant with
hundreds of thousands of Staff would need a keyset on the placement key too.

### What was proven

Real PostgreSQL, real signed tokens, real socket: the creation, the 13 reads, the denial paths
(one uniform body for absent, suspended, foreign and unauthorized Tenants), the paging rules
(including empty and short pages with a cursor), the statement counts above, and that no body of
the 13 operations carries a credential, digest, fingerprint, correlation id, issuer or subject.
Not proven here: behavior under the production number of Tenants, and the full qualification
gate, mutation testing and secret scanning, which run on the integrated tree.

### Reconciliation of existing commands the console may use

| Command | Retry identity or reconciliation |
|---|---|
| `platformSuspendTenant`, `platformRecoverTenant` | desired state; read operation 2 |
| `platformAttachTenant` | desired state (same Organization is success); read operation 2 |
| `platformMoveTenant`, `platformDetachTenant` | precondition on the expected Organization; a repeat after success conflicts, so read operation 2 |
| `platformSuspendOrganization`, `platformRecoverOrganization` | desired state; read operation 10 |
| `platformGrantOrganizationPermission`, `platformRevokeOrganizationPermission` | desired state; read operation 12 |
| `identityIssueStaffProvisioning` | client `operationId`; replay returns only the intent id; read operation 5 |
| `identityCancelStaffProvisioning` | `{changed}`; read operation 5 |
| `identityIssueInitialStaffProvisioning`, `identityCancelInitialStaffProvisioning` | Platform cold-start ceremony (explicit `PLATFORM_TENANTS_MANAGE`), so no read applies: operation 5 requires `TENANT_MEMBERS_MANAGE`, and Platform authority never reads a Tenant's Staff directory. Issue keeps its client `operationId`, and a matching replay returns only the intent id, never the credential. After a lost first response: replay to obtain the intent id, cancel it (desired state, `{changed}`), then issue again with a new `operationId` |
| `identitySuspendMembership`, `identityRecoverMembership`, `identityTerminateMembership` | desired state, `{changed}`; read operation 4 |
| `identityBootstrapStaff` | one-time proof; a repeat is "unavailable" even after success, so read `GET /tenants` (existing) |
| `platformCreateTenant`, `platformCreateOrganization` | none; superseded by operations 3 and 11 |

## Design review outcome (2026-09-30)

- **Organization administration in a retained deployment (F1):** the owner chose both the
  first-operator Platform permission set for new installations and Platform-scope grant
  administration. That capability has its own ADR. Operations 10–13 and the grant index are in
  OH-028.
- **Least privilege for provisioned Staff (F2):** the owner chose system functional roles, assigned
  through the existing `initialRoleCode`. Own ADR. Operation 8 lists them once they exist.
- **Staff identification (F3):** the owner chose an optional administrator-entered label. Own ADR,
  including its privacy review; it adds the label to operation 4.
- **Capabilities read (operation 9):** included.
- **Release version:** v1.0.0 is held until these capabilities are integrated (ADR-0020
  amendment of 2026-09-30).

## Alternatives rejected

- **Optional retry field on the existing `POST` operations.** Omitting it silently restores the
  unsafe behaviour, and the server cannot enforce its presence without breaking existing clients.
- **Required retry field on the existing `POST` operations.** A breaking change to a published
  operation.
- **A creation-operation registry keyed by a client `operationId`.** More durable state and a
  special resource just for reconciliation. The resource id already serves as the identity.
- **Unique names as a retry guard.** Names are not unique today, and a legitimate second Tenant may
  share a name. Retry safety belongs to the identifier.
- **New view permission codes for Platform reads.** They add authority vocabulary without need; the
  existing manage and view permissions already bound each read.
- **Platform access to Tenant Staff directories.** Platform privilege does not imply access to
  Tenant-private workforce data.
- **Unpaged lists, cross-schema joins, cached lists, or lists carried in tokens or sessions.**
  Rejected for the same reasons as in ADR-0021.
- **Returning a credential, digest or fingerprint from the open-provisioning read.** A lost
  credential is replaced by cancelling and issuing a new intent, as today.

## Security and privacy impact

- No new authority path: every read requires an existing permission, or is self-scoped.
- Uniform `403` in the Tenant administration family keeps Tenant and target existence private.
- Client-assigned Tenant and Organization ids are restricted to random or time-ordered random UUID
  versions. Authorization never depends on an identifier being secret.
- The directory and catalog expose only internal identifiers and Tenant-configured names. OH-028
  collects no new personal data.
- `no-store` on every response. No identifier or name in logs, metric labels or Problem Details.

## Executable validation (plan)

Real PostgreSQL and real signed JWTs through the production security composition:

- RED first: each new route returns 404 or 405 on the current tree; two `POST` creations with the
  same name create two Tenants, which the `PUT` form must make retry-safe by id.
- Creation: new, replay, conflicting name, same name under a new id (a second resource), invalid
  UUID versions, missing permission, concurrent identical and conflicting requests, evidence
  written exactly once, `Location` dereferenceable.
- Authorization and isolation: every family's denial paths, including absent, suspended and
  foreign Tenants returning the identical `403`; Platform cannot read Staff directories.
- Pagination: limit bounds, cursor continuation, empty and short pages with continuation for
  filtered scans, end signalled only by `null`.
- Projections: no credential, digest, fingerprint, correlation id, issuer or subject in any body;
  `no-store` on every success.
- Query bounds: a statement-count assertion per operation.
- Migrations V50 to V52: fresh-install and upgrade equivalence; `EXPLAIN` evidence recorded here.
- Contract: OpenAPI contract test, the real-socket coverage contract extended to every new
  operation, the development seed extended so each read has non-trivial data, and the
  documentation contracts updated.
- Spring Modulith verification and the production-artifact isolation gate stay green.

## Consequences and compatibility

- Additive only: new paths and schemas; the two legacy creation operations gain only the
  `deprecated` marker. Existing clients are unaffected.
- The canonical OpenAPI checksum changes. Consumers repin only after the integrated tree is
  qualified and the new checksum is published.
- Three additive migrations (V50 to V52).
- OH-028 does not resolve F1–F3; the owner-decided capabilities that do have their own ADRs.

## Rollback

Revert the OH-028 squash commit. V50 to V52 are additive and harmless; any correction is
forward-only. Tenants or Organizations created through the `PUT` form are ordinary rows and are not
removed by a code rollback.
