# ADR-0020 — v1 release qualification and client trust

Status: DESIGNED — final release gates remain pending.

Task: OH-022, [Issue #41](https://github.com/PiresRenan/OrderHub/issues/41).

## Evidence and scope

Discovery started from integrated OH-021 `d3aa23a42e949cd2299342f414476d2028ef69a0`.
The initial Wrapper clean verify passed 1,541 tests without failures/errors/skips;
the JavaScript gate passed 320 generated string cases. Source and generated
OpenAPI agree on 60 operations across six business controllers. All 42 accepted
V1–V44 migration hashes match; B44 remains immutable.

Those tests did not establish direct cross-origin frontend support. Real HTTP
preflights on Orders and both identity-bootstrap paths returned 401 without
origin admission. Signed-token/filter regressions also demonstrated acceptance
of absent expiry and, under matching issuer/audience, ID-token purpose. These
are bounded transport/authentication corrections, not a new product phase.

## Scope amendment — OH-023 admitted to v1.0.0 (2026-09-23)

The evidence above is the historical qualification baseline. It covered
**60 operations** and migrations V1–V44, and it remains accurate for that
candidate.

On 2026-09-23 the owner admitted OH-023, authenticated self-scoped Tenant
discovery ([ADR-0021](ADR-0021-self-scoped-tenant-discovery.md), #52), into v1.0.0
as a single, explicit scope amendment. This is not a correction of a defect in
the original 60 operations. Orders, Catalog and Inventory require a Tenant
selector, and without an OrderHub-owned discovery capability a secure
first-party or BFF client would have to derive Tenant authority outside OrderHub.

Consequences for OH-022:

- the final v1.0.0 contract has **61 operations**, and the accepted migrations
  are **V1–V45** (V45 is the additive discovery index);
- the final OpenAPI artifact, checksum and release evidence are regenerated
  from the post-OH-023 `pre-release` tree;
- qualification of the earlier 60-operation candidate is historical evidence
  only and is not qualification of the final tree;
- the OH-022 final GO waits for full qualification of the integrated OH-023
  tree, including any index-maintenance impact of V45 on write paths;
- OH-022 still owns final qualification, promotion to `main`, the exact release
  tree, the `v1.0.0` tag and the release notes;
- the amendment admits only OH-023 and sets no precedent for other deferred
  capabilities.

## Scope amendment — OH-024 admitted to v1.0.0 (2026-09-24)

The OH-023 amendment above qualified a **61-operation, V1–V45** baseline. That
text is historical and remains accurate for that candidate.

On 2026-09-24 the owner explicitly admitted OH-024, the retained first-operator
bootstrap ([ADR-0022](ADR-0022-retained-first-operator-bootstrap.md), #55, parent
#53), into v1.0.0 as a release-blocking **security and operability** amendment.
Without it, a retained v1.0.0 deployment cannot establish its first Platform
operator except through manual SQL, a backdoor or public signup, all of which
are rejected.

Consequences for OH-022:

- the public HTTP contract stays at **61 operations**; OH-024 adds no route;
- the accepted migrations become **V1–V46** (V46 is the bootstrap ceremony state
  and evidence; V1–V45 and B44 are unchanged);
- the final GO, OpenAPI artifact/checksum and release evidence must be produced
  from the post-OH-024 `pre-release` tree; earlier qualifications are
  historical only;
- OH-022 still owns final qualification, promotion, the release tree, tag and
  notes;
- the amendment admits only OH-024 and sets no precedent for other deferred
  capabilities.

## Scope amendment — OH-027 admitted to v1.0.0 (2026-09-27)

The OH-024 amendment above established the post-OH-024 release authority:

- **61 public operations**;
- migrations **V1–V46**;
- ADR-0021 and ADR-0022 both TESTED.

That text is historical and remains accurate for that tree.

On 2026-09-27 the owner explicitly admitted OH-027, the retained HTTPS transport
boundary ([ADR-0023](ADR-0023-retained-https-transport-boundary.md), #60), into v1.0.0.
It is a single, bounded, release-blocking **security and operability** amendment.

The accepted OrderHub-Web-BFF retained envelope (BFF ADR-0009, D027) requires BFF ->
OrderHub over HTTPS. The previously promoted OrderHub retained Kubernetes Service
exposed only plaintext HTTP. A retained v1 topology with the accepted BFF therefore
could not satisfy its governed transport contract without this correction.

OH-027 adds none of the following: a business capability, public API, domain,
migration, authorization rule, Tenant semantic or infrastructure product.

Consequences for OH-022:

- the public HTTP contract stays at **61 operations**, and the OpenAPI semantic
  contract is unchanged;
- the canonical LF OpenAPI sha256 stays
  `ba175bc784ddd2d519b54cf9cbc7a8a28a51065bacb5d1210f4f7d4df7c1dc8a`, subject to
  final verification;
- migrations stay **V1–V46**;
- JWT semantics, business authorization and Tenant authorization are unchanged;
- the retained Kubernetes BFF-facing Service becomes **HTTPS-only** (`https:8443`,
  TLS terminated by OrderHub);
- ADR-0023 becomes part of the v1 release authority, alongside ADR-0021 and
  ADR-0022;
- the final GO must qualify the post-OH-027 `pre-release` tree;
- all pre-OH-027 release qualifications are historical for retained transport;
- OH-022 still exclusively owns the final GO, the `pre-release` -> `main` promotion,
  the exact release tree, the immutable `v1.0.0` tag and the GitHub Release notes;
- the amendment admits only OH-027 and sets no precedent for other deferred
  capabilities.

## Scope amendment — administration capabilities admitted to v1.0.0 (2026-09-30)

The OH-027 amendment above established the post-OH-027 release authority:

- **61 public operations**, canonical LF OpenAPI sha256
  `ba175bc784ddd2d519b54cf9cbc7a8a28a51065bacb5d1210f4f7d4df7c1dc8a`;
- migrations **V1–V46**;
- ADR-0021, ADR-0022 and ADR-0023 TESTED.

That text is historical and remains accurate for that tree.

On 2026-09-29 the owner decided that the product's first release includes an administration
console for Platform, Organization and Tenant workforce administration. On 2026-09-30 the owner
decided that OrderHub v1.0.0 is released only with the capabilities that console needs, and that
no release of the post-OH-027 contract is made. This is one explicit, bounded scope amendment. It
admits exactly these capabilities:

- **OH-028 — administrative read model and retry-safe Platform creation**
  ([ADR-0024](ADR-0024-administrative-read-model-and-retry-safe-creation.md),
  [#62](https://github.com/PiresRenan/OrderHub/issues/62));
- **first-operator Platform authority for new installations and Platform-scope grant
  administration**, with self-grant prohibition, last-holder protection, a closed list of grantable
  permissions and append-only evidence;
- **system functional roles** assignable through the existing Staff provisioning within the current
  delegation policy;
- **an optional administrator-entered Staff label**, a new personal-data field with its own privacy
  review.

All four are frozen and implemented: OH-028 by ADR-0024, Platform grant administration by
[ADR-0031](ADR-0031-platform-grant-administration.md), the functional roles by
[ADR-0026](ADR-0026-functional-staff-roles.md) and the Staff label by
[ADR-0027](ADR-0027-staff-label.md). They are not qualified for release yet: the final OH-022 qualification
runs on the tree that integrates them.

Consequences for OH-022:

- the final v1.0.0 contract is the post-OH-027 contract plus the operations these ADRs freeze;
  migrations are V1–V46 plus the forward-only migrations they add, starting at V47; V1–V46 and B44
  stay byte-identical;
- the final OpenAPI artifact, checksum and release evidence are regenerated from the `pre-release`
  tree that integrates all admitted capabilities;
- every earlier qualification, including the post-OH-027 one, is historical for the final release;
- the OH-022 final GO waits for full qualification of that tree;
- OH-022 still owns final qualification, promotion to `main`, the exact release tree, the
  immutable `v1.0.0` tag and the release notes;
- Customer-related operations and every other deferred capability stay outside; the amendment
  admits only the capabilities listed above and sets no precedent.

## Scope amendment — Customer ordering admitted to v1.0.0

The amendment above left Customer-related operations outside v1.0.0. This amendment admits them,
and only them: OH-046, Customer ordering from end to end
([ADR-0032](ADR-0032-customer-ordering.md), [#80](https://github.com/PiresRenan/OrderHub/issues/80)).

The reason is that without them v1.0.0 cannot take an Order without manual database writes: no
operation creates a Customer, a Customer cannot see what may be ordered or what it ordered, the
company cannot see what it received, and an Order keeps no price or date.

The operations, permissions and forward-only migrations are the ones ADR-0032 freezes. The earlier
statement that CustomerProfile provisioning is an existing controlled prerequisite is historical
once ADR-0032 is implemented. Everything else stays outside, as ADR-0032 lists.

ADR-0032 is implemented; its "Delivery" section says where each part is proved.

## Decision

Use Spring CORS processing on the existing business and bootstrap chains with an
empty-by-default exact-origin allowlist. Admit only explicit HTTPS origins or
literal HTTP loopback development origins, fixed API methods/headers and no
cookie credentials. Expose Location, bearer challenge and Retry-After headers.
CORS does not grant identity or domain authority and does not expose management
or documentation endpoints. Rejected CORS traffic can have a framework transport
response rather than an application Problem Detail.

Require expiry through Spring's timestamp validator for every provider, retaining
its clock skew and optional not-before behavior. Nimbus continues to verify
signatures against operator-configured keys. Add an explicit per-issuer
`GENERIC`/`COGNITO` profile; Cognito requires access-token purpose and an HTTPS
resource audience plus a string `client_id` in that issuer's explicit
`allowed-client-ids` (empty list fails startup). `aud` identifies the Resource
Server and `client_id` the admitted App Client; neither is business authority.
The profile must be configured explicitly for every issuer; omission fails
startup rather than defaulting to `GENERIC`. No app-client-ID audience fallback
or claim-to-business-role mapping is introduced. Existing generic providers and mixed migration remain
supported. These changes were preceded by failing signed/filter regressions.

Browser/mobile human clients use Cognito code+PKCE and resource-bound access
tokens. A BFF is an optional client custody decision. Independent service
principals/client-credentials, payment adapters, AI/ML, general Customer signup
and a full Workforce backoffice HTTP API remain POST-v1. Existing controlled
User/CustomerProfile/Platform provisioning is a prerequisite, not an invisible
public endpoint. The continuous journey explicitly conditions only its owned
test fixture, then exercises admitted APIs and verifies durable effects.

No domain, database, broker, cache, migration or process-local locking change is
needed for these corrections. Stable package/OpenAPI/image metadata is 1.0.0.

A controlled connection-pool outage found another boundary defect: unchecked
identity lookup failures escaped the bearer filter, logged the persistence
cause and ended as a misleading 401 on error dispatch. A signed-filter RED
reproduced that escape. The converter now maps only the typed identity-persistence
failure to sanitized OAuth temporary unavailability; the entry point emits 503
with no-store and `Retry-After: 1` as a backoff floor. An unexpected
identity-resolution defect is a sanitized 500 without retry advice. Missing bindings remain 401. No
business effect is admitted while identity cannot be established.

## Qualification and consequences

Run `ReleaseSecurityBoundaryTest`, `ReleaseSecurityEnvironmentTest` and
`ReleaseQualificationJourneyTest`, then complete Wrapper clean verify, Modulith,
migration, OpenAPI/JavaScript, image, Compose and Kubernetes gates. The release
experiment in `scripts/qualification/OperationalProbe.java` reports all repeated
stages and recovery observations; its co-located tiny-dataset results are not
production capacity promises. Actual Cognito account/TLS/ingress and database
operations require deployment-specific qualification.

ADR-0003 remains authoritative: task squash into pre-release, qualified
pre-release PR into main using a merge commit, exact tree verification, then
immutable `v1.0.0`. An unqualified candidate, missing review or incomplete
mandatory check cannot be represented as GO. Final evidence and completion
status are recorded only after those gates run.
