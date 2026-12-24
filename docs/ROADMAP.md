# OrderHub Engineering Roadmap

This roadmap records the admitted v1 engineering scope and its delivery history.
It is an architectural planning baseline, not a promise to introduce a technology
before a concrete business or operational problem justifies it.

## OH-022 — release qualification in progress

The post-OH-021 authority is `d3aa23a42e949cd2299342f414476d2028ef69a0`.
Qualification closes demonstrated CORS and JWT validity/purpose gaps, executes
continuous journeys and measures runtime contention/recovery. It additionally
admits Cognito App Clients through an explicit allowlist, requires an explicit
token profile, classifies identity failures at their owning boundary, makes the
generated OpenAPI byte-reproducible, expands the disposable development seed
into a documented multi-tenant catalog, covers all 60 public business
operations with real-socket end-to-end suites and a coverage contract, adds
verified usage and integration guides, and gates the production artifact
against development fixtures. It adds no new business domain or migration. The 1.0.0 candidate is not a completed stable
release until the governed main commit, immutable tag and publication exist.
See [ADR-0020](adr/ADR-0020-v1-release-qualification.md) and
[client integration](integration/README.md).

**Scope amendment accepted 2026-09-23.** The v1 closure program originally
covered OH-019 through OH-022 with 60 public operations. The owner explicitly
admitted OH-023, authenticated self-scoped Tenant discovery
([ADR-0021](adr/ADR-0021-self-scoped-tenant-discovery.md), #52), so that secure
first-party/BFF clients can discover their current Tenant contexts from OrderHub
state. The v1 sequence becomes OH-019, OH-020, OH-021, OH-023, then OH-022 final
qualification and promotion on the resulting 61-operation, V1–V45 tree. No other
deferred capability is admitted by this precedent.

**Security/operability amendment accepted 2026-09-24.** The owner additionally
admitted OH-024, the retained first-operator bootstrap
([ADR-0022](adr/ADR-0022-retained-first-operator-bootstrap.md), #55), because a
retained v1.0.0 deployment must be able to establish its first Platform operator
without manual SQL, a backdoor or public signup. The public contract stays at 61
operations; the accepted migrations become V1–V46. OH-022 final qualification and
promotion run on the post-OH-024 tree. No other deferred capability is admitted.

**Security/operability amendment accepted 2026-09-27.** The owner admitted OH-027, the
retained HTTPS transport boundary
([ADR-0023](adr/ADR-0023-retained-https-transport-boundary.md), #60). The accepted BFF
retained envelope requires BFF -> OrderHub over HTTPS, while the retained OrderHub
Service was HTTP-only. 61 operations and V1–V46 remain. OH-022 final qualification and
promotion run on the post-OH-027 tree. No other deferred capability is admitted.

**Scope amendment accepted 2026-09-30.** The owner decided that v1.0.0 is released only with
the capabilities a first-party administration console needs, and that the post-OH-027 contract
is not released on its own. The amendment admits exactly: OH-028, the administrative read model
and retry-safe Platform creation
([ADR-0024](adr/ADR-0024-administrative-read-model-and-retry-safe-creation.md), #62);
first-operator Platform authority for new installations with Platform-scope grant
administration; system functional roles; and an optional administrator-entered Staff label.
OH-028 is frozen by ADR-0024; each of the other three is frozen when its own ADR passes design
review (ADR-0020). OH-022 final qualification and promotion run on the tree that integrates all
four. Customer-related and every other deferred capability stay outside.

## POST-v1 / FUTURE EVOLUTION

Independent machine principals, general Customer registration/CRUD, a complete
Workforce HTTP backoffice, payment/webhook providers, AI/ML, warehouses,
fulfillment, advanced pricing and new infrastructure are explicitly excluded
from OH-022 absent a demonstrated release-blocking defect. The future direction
sections below are not unfinished release features.

## Spring Boot version policy

OrderHub stays on a Spring Boot minor version that is open for support, and at most one minor version behind the
latest. The move to a newer minor version happens before the open support of the one in use ends. Spring Boot 4.2 is
supported in the open until 2027-12-31 (source: `https://api.spring.io/projects/spring-boot/generations`, read on
2026-12-23).

## Decision standard

OrderHub optimizes for defensible engineering decisions rather than minimum code
or maximum technology count.

For every structural evolution, evaluate at least:

- business correctness and financial-loss prevention;
- tenant isolation and privacy;
- authentication and authorization;
- consistency and concurrency;
- failure recovery and idempotency;
- performance and resource consumption;
- availability and graceful degradation;
- horizontal scalability;
- observability and auditability;
- maintainability and modular ownership;
- testability under normal, concurrent and failure conditions;
- operational complexity and rollback cost.

The preferred solution is the smallest one that robustly satisfies the proven
requirements. A simpler design is not automatically better, and a more complex
design is not automatically more professional.

New frameworks, brokers, databases, services and architectural patterns require
an explicit problem, hypothesis and verification plan.

## S1 — Reliable Modular Core

The S1 business flow remains:

```text
trusted actor / tenant context
-> validate request
-> check durable idempotency contract
-> transaction
    -> create order
    -> commit inventory atomically
    -> persist durable idempotency state
    -> persist durable event/outbox state when a concrete consumer exists
-> commit
-> response
```

OH-010 completed authenticated internal identity and trusted Tenant context.
OH-011 established tenant-scoped Catalog/Inventory correctness and atomic Order
commitment. OH-012 closed the ambiguous-client-outcome gap with durable request
idempotency.

### OH-011 — Tenant-scoped catalog, inventory and atomic order commitment

Status: COMPLETED — merged into `pre-release` at
`93c004f82e11e61885ffc969b6a8d1eb9e901a24` on 2026-09-01.

Catalog direction delivered:

- Product is a merchandising/root concept;
- ProductVariant is the concrete sellable unit/SKU;
- Inventory tracks ProductVariant, not abstract Product;
- tenant-scoped Category trees replace fixed group/subgroup fields;
- Products may belong to multiple Categories;
- required commercial identity is separated from optional descriptive metadata;
- standardized identifiers such as GTIN/MPN are optional because legitimate
  products may not possess them;
- price is a dedicated monetary concept with explicit currency and decimal-safe
  representation, not binary floating point;
- pricing structure allows later B2B scopes without prematurely implementing a
  complete pricing engine;
- media is modeled as product/variant metadata/reference; arbitrary remote media
  is not fetched server-side.

Inventory direction delivered:

- tenant + variant scoped positions;
- `onHand`, `committed`, `backordered`, `safetyStock` are distinct quantities;
- physical stock never becomes negative;
- tenant oversell policy supports `DENY` and `ALLOW_BACKORDER`;
- missing inventory/policy fails closed;
- InventoryCommitment provides durable Order-to-Variant allocation traceability;
- multi-item commitment is atomic with Order persistence;
- correctness relies on PostgreSQL transactions/atomic mutations rather than
  process-local locks;
- concurrency, bounded waits, deadlock prevention, cross-Tenant isolation and
  multi-replica behavior have executable evidence.

Temporary reservation/TTL, warehouse sourcing, stock transfer, complete PIM,
full pricing, administrative APIs and order cancellation remain separate
problems.

### OH-012 — Durable order request idempotency and recovery

Status: COMPLETED — merged into `pre-release` at
`40e0283c498ee4e575629cf15326ea1f5937cd73` on 2026-09-02.

`POST /orders` has durable request idempotency before automatic retries,
transactional outbox or external integrations are introduced.

Direction delivered:

- require one client-supplied `Idempotency-Key` for Order creation;
- scope key identity by trusted Tenant and versioned operation;
- persist only a cryptographic digest of the raw key;
- compare a canonical business-command fingerprint rather than raw JSON bytes;
- preserve Order item sequence/multiplicity semantics in the fingerprint;
- coordinate duplicate requests using PostgreSQL uniqueness/transaction semantics;
- commit the successful idempotency outcome atomically with Order and Inventory;
- replay a completed successful result without repeating business effects;
- reject a completed key reused for a different fingerprint;
- bound only idempotency acquisition waiting through a dedicated PostgreSQL
  `lock_timeout`, restoring the prior value before Catalog/Inventory work;
- retain completed records without automatic expiry in the initial implementation;
- never expose raw idempotency keys or fingerprints through logs, metrics or
  Problem Details.

The IETF HTTPAPI `Idempotency-Key` Internet-Draft is treated only as design
precedent. Revision 07 expired on 2026-04-18 and is not an active RFC; OrderHub
owns and documents its concrete public contract explicitly.

OH-012 does not introduce Redis, brokers, distributed mutex products, broad
automatic retries, outbox publication or authorization administration.

## S2 — Identity, Personas and Authorization

The next product boundary is no longer authentication alone. OrderHub now needs
to represent people acting in different capacities, organizational authority,
customer self-service relationships and fine-grained authorization without
collapsing those concerns into the core User identity.

The enduring separation is:

```text
User identity
    != Tenant membership
    != persona
    != workforce position
    != role
    != permission
    != customer/resource relationship
```

Authentication establishes who the actor is. Persona establishes the capacity
in which the actor operates. Organizational position constrains an employee's
authority ceiling. Roles group permissions. Bounded overrides customize access
inside that ceiling. Resource relationships and contextual policies may further
restrict access.

Authorization hierarchy is not blind permission inheritance.

### OH-013 — Identity personas and scoped authorization kernel

Status: COMPLETED — merged into `pre-release` at
`7344c5e1b573f3d79846719cd93aa951716c0f17` on 2026-09-02 via PR #27.

OH-013 introduces a first-class framework-neutral authorization module and the
minimum persona vocabulary required by later workforce and customer domains.

Module ownership:

- `users` retains User identity, TenantMembership and external-identity binding;
- `authorization` owns Permission, RoleDefinition, RoleAssignment, permission
  envelopes, bounded overrides, constraints and authorization decisions;
- `security` remains authentication/trusted-context infrastructure and adapts the
  authenticated internal User into trusted actor context;
- future `workforce` owns StaffProfile, departments, positions, reporting lines
  and employment/promotion lifecycle;
- future `customers` owns CustomerProfile and commercial/self-service
  relationships.

Initial personas:

- `STAFF` — organizational actor whose authority is constrained by scope,
  responsibility and role policy;
- `CUSTOMER` — consumer actor whose self-service access is primarily based on
  ownership/relationship to customer resources, not employee RBAC.

Authorization direction:

- deny by default;
- least privilege;
- explicit permission checks at protected boundaries;
- system-owned/versioned atomic permission catalog;
- predefined roles as reusable permission sets;
- Tenant custom roles may later select only allowed system permissions;
- role assignment is scope-bound, never globally attached to User;
- a User may hold different roles in different Tenants and later organizations;
- authority/position envelopes cap which permissions may be granted;
- permission customization cannot implicitly promote an employee;
- direct `ALLOW` overrides may never exceed the effective envelope;
- direct `DENY` overrides may reduce authority;
- privileged-role assignment is distinct from ordinary user management;
- delegated administrators may grant only within their delegation boundary;
- system/protected roles are not mutable through ordinary Tenant role editing;
- static/dynamic separation-of-duty constraints must be representable;
- future customer authorization must support ownership/relationship and context
  checks without pretending Customers are employee roles;
- raw JWT roles, Tenant claims or arbitrary provider claims never become the
  durable business authorization source of truth.

Tenant-facing role families to be enabled by the model include:

- Tenant Administrator;
- User Manager;
- Catalog Manager;
- Inventory Manager;
- Order Manager;
- Inventory Operator;
- Order Operator;
- Auditor;
- Restricted Staff;
- Tenant-defined custom roles within explicit envelopes.

The exact organizational position taxonomy is intentionally deferred to OH-014;
OH-013 builds the authorization ceiling/envelope mechanism without inventing a
complete workforce hierarchy prematurely.

Privacy/data posture:

- maximize analytical information density, not indiscriminate PII collection;
- personal-data processing must have explicit purpose and satisfy necessity and
  proportionality;
- operational PII is separated from analytical identity/projections;
- activity facts prefer internal/pseudonymous identifiers;
- raw JWTs, request bodies and duplicated email/name/phone/address do not become
  analytical event payloads;
- facts/events remain distinct from later derived employee-performance or
  customer-behavior scores;
- sensitive personal data is deny-by-default for analytics absent a concrete
  lawful purpose and additional safeguards;
- future automated profiling affecting professional or consumer interests must
  have explicit governance, reviewability and impact analysis.

### OH-014 — Tenant workforce administration

Status: COMPLETED — merged into `pre-release` at
`12a7e5353b13894a6b8bffe10bb9d9b34cd4b699` on 2026-09-03 via PR #29.

Build the Staff persona into a complete Tenant workforce model rather than adding
job attributes to User.

Direction:

- StaffProfile scoped to one Tenant relationship;
- departments/business functions coherent with OrderHub operations;
- concrete JobPosition catalog and Tenant-specific positions where justified;
- authority bands such as operational, supervisory, coordination, management
  and Tenant governance;
- reporting/supervisor relationships without using them as implicit access
  grants;
- position-to-permission-envelope mapping;
- predefined functional roles;
- Tenant custom-role administration inside the applicable envelope;
- bounded per-user permission overrides;
- explicit promotion/demotion rather than accidental privilege accumulation;
- position/history snapshots needed for later analysis;
- ordinary versus privileged role assignment;
- last-administrator and self-escalation protections;
- concurrency-safe privilege invariants;
- append-oriented audit evidence for membership, position, role and privilege
  changes.

An employee account must never be able to reach management/governance authority
merely by accumulating custom permissions. Promotion changes the organizational
authority ceiling; permission customization operates only inside the ceiling.

### OH-015 — Customer account and self-service

Status: COMPLETED — merged into `pre-release` at
`db7004a0df6035fa4c4fb886b4e383f4ae967f89` on 2026-09-04 via PR #32;
issue #30 closed as completed.

The completed OH-015 slice is defined by issue #30 and ADR-0013 `TESTED`.
Broader Customer capabilities listed as roadmap direction remain future work unless
admitted by a separately governed slice.

Introduce `customers` as a first-class commercial/self-service domain rather
than treating a consumer as another Staff role.

Direction:

- CustomerProfile distinct from User identity;
- one User may have Customer relationships in multiple Tenants and a Staff
  relationship elsewhere without authority leakage;
- optional binding between a commerce Customer and an authenticated User where
  guest/pre-account lifecycle requires it;
- own profile/preferences and communication settings;
- own Orders and state-dependent allowed actions;
- own addresses, returns/exchanges and other customer-owned resources as those
  domains become concrete;
- purchase history and customer lifecycle projections;
- customer privacy/consent state where a concrete processing purpose requires it;
- relationship/ownership authorization rather than employee RBAC;
- privacy-safe customer activity facts to support later cohort, retention,
  loyalty, affinity and behavior studies.

No Customer persona grants Staff permissions, even when both personas resolve to
the same internal User.

### OH-016 — Privacy-safe operational analytics foundation

Status: COMPLETE — issue #31 and ADR-0014 `TESTED`; initially developed in
parallel from the integrated OH-014 baseline and synchronized on 2026-09-04 with
post-OH-015 `pre-release@db7004a0df6035fa4c4fb886b4e383f4ae967f89` through merge
checkpoint `5b15baac4f0bdfc65253889eb705b7b9ac987c2f`.

The executable slice establishes analytics as an independent module owning
pseudonymous subject identity, versioned fact schemas and retention, and ingests
workforce authority-change evidence through Spring Modulith's durable JDBC event
publication registry: at-least-once delivery over idempotent, fail-closed
analytical fact persistence, recovered by automatic republication of outstanding
publications on application startup. The remaining direction below stays future
scope.

The first concrete producer remains the append-oriented workforce operational
evidence already integrated by OH-014. OH-015 Customer semantics are now present
in the baseline, but synchronization does not silently expand OH-016 scope:
Customer-specific analytical facts remain outside the current executable slice
unless admitted by an explicit governed scope change.

Prepare OrderHub for serious operational, workforce and customer analytics
without converting the transactional database into an indiscriminate personal-
data warehouse.

Direction:

- explicit activity/business facts with purpose and schema ownership;
- pseudonymous/internal analytical subject keys where identification is not
  required by the analytical use case;
- separation of operational PII from analytical facts and derived projections;
- retention/deletion policy per data class and purpose;
- data classification and allowed-consumer metadata;
- employee facts such as workload, processing outcomes, SLA adherence, rework,
  approvals and operational actions when generated by actual system workflows;
- customer facts such as purchase recency/frequency/value, basket behavior,
  returns/cancellations and product/category affinity when generated by actual
  commerce workflows;
- analytical scores/models are derived, versioned artifacts rather than mutable
  truth stored on StaffProfile/CustomerProfile;
- later professional/consumer profiling must support explainability/review and
  privacy-impact governance where applicable;
- no warehouse/lake/streaming platform is selected before measured workload and
  concrete analytical consumers justify it.

## S3 — Hierarchical Administration

### OH-017 — Platform and Organization administration

Status: COMPLETE — issue #33 and ADR-0015 `TESTED`; the final executable
checkpoint includes the forward-only V32 permission-classification correction
and its PostgreSQL regression test. All six review findings were addressed and
resolved against integrated OH-016 baseline
`pre-release@d4beb38d0d03f0b016e12ff7766c2117d0fad42d`.

`Organization` is the canonical multi-Tenant business grouping for this slice;
`Network` is not introduced as a second aggregate without an independent
requirement.

OrderHub is expected to support three administrative experiences without
requiring three independently secured backends:

```text
PLATFORM
  -> NETWORK / ORGANIZATION
      -> TENANT
          -> RESOURCE
```

#### Platform administration

Manages platform-owned lifecycle and operations such as Tenant/network creation,
suspension/recovery, security administration and auditing.

Platform administrators do not automatically receive unrestricted access to
private Tenant business data.

A single logical `PLATFORM_ROOT` / break-glass identity may exist for bootstrap
and catastrophic recovery, but it is not a daily administrator account. Future
controls should include strong authentication, short sessions, explicit reason,
alerts and tamper-resistant auditing.

#### Network / organization administration

Represents a business operator responsible for multiple Tenants, for example a
retail network containing multiple stores.

A network-scoped principal may move between authorized Tenants and administer
resources within that network but cannot manage unrelated networks or platform
ownership/lifecycle.

The model must remain compatible with future relationship-based authorization if
Platform -> Network -> Tenant -> Resource inheritance makes flat RBAC
insufficient.

#### Tenant workspace

Tenant roles established through OH-013/OH-014 remain Tenant-scoped. Network or
Platform authority never silently converts into unrestricted Tenant-private-data
access.

## S4 — Business Administration

### OH-018 — Catalog and Inventory administration

Status: COMPLETE — issue #36 and ADR-0016 `TESTED`; final functional candidate
`94da972902ca426d9e14a1666469112f6dc86bc9` passed Branch Policy, full CI
(`clean verify`) and Platform Validation after the final Unicode regression.
Two material GitHub Codex findings were reproduced and resolved with executable
regressions. A final exact-HEAD review request could not run because Codex review
capacity was exhausted; this is recorded as an external limitation rather than an
approval, and the owner-authorized fallback used resolved threads, exact-HEAD CI
and independent hostile review before governance promotion.

Delivered controlled administration capabilities include:

- create/update and lifecycle administration for Catalog products and variants;
- Category creation, metadata and hierarchy management;
- product Category assignments and bounded Catalog discovery;
- exact base-price management with explicit currency and integer minor units;
- Inventory receipt through durable auditable movement identity;
- signed auditable Inventory adjustment without direct `set quantity` mutation;
- durable retry/replay protection scoped by Tenant + operation identity;
- safety-stock desired-state management;
- Inventory oversell-policy management (`DENY` / `ALLOW_BACKORDER`);
- owner-local append-only Catalog/Inventory evidence in authoritative transactions;
- real Staff/Tenant authorization composition with independent permissions;
- bounded owner-local HTTP and sanitized RFC 9457-style Problem Details;
- PostgreSQL concurrency evidence against the existing atomic Order workflow;
- forward-only V33-V35 migrations and upgrade/integrity acceptance.

Representative permissions remain system-owned capabilities such as
`CATALOG_*`, `INVENTORY_RECEIVE`, `INVENTORY_ADJUST` and
`INVENTORY_POLICY_MANAGE`; Tenant custom roles do not invent equivalent authority.

Inventory changes are represented as auditable movements/adjustments rather than
untraceable `set quantity` operations. Warehouse/location administration remains
future scope until that domain exists.

## Operational data lifecycle and housekeeping — OH-020 COMPLETE

Status: COMPLETE — implementation and review qualified, required checks green,
and governed squash integration into `pre-release` verified.

OH-020 admits only `analytics.workforce_authority_change_facts` to owner-defined
retention. Cleanup is opt-in and requires a positive deployment-supplied window;
the same policy suppresses already-expired replay before subject mapping or fact
persistence. Boolean configuration aliases activate ingestion and cleanup
consistently.

Each fixed-delay invocation executes one batch of 1..1000 rows. PostgreSQL
selects the oldest available eligible rows with deterministic Tenant/event tie
breaks, an inclusive cutoff and `FOR UPDATE SKIP LOCKED`. One atomic statement
preserves rollback/retry correctness. V44 adds the matching retention index.
Metrics use only a fixed dataset and bounded outcomes.

PR [#45](https://github.com/PiresRenan/OrderHub/pull/45) was integrated as
`d722487320354a7fdc3742b1446eba498f4a7a7f`, directly after governed OH-019
`ebb20582542558c06d66c32e9c5a1fc3203c0cb3`. The integrated tree is identical to
the reviewed candidate. Fresh Maven Wrapper verification passed **1519 tests,
zero failures, errors or skips**; CI, Platform CI and Branch Policy passed and
no BLOCKER/MAJOR review finding remains open.

[ADR-0018](adr/ADR-0018-bounded-operational-data-lifecycle.md) is TESTED. The
[execution evidence](oh020-execution-evidence.md) records scope, RED/GREEN,
PostgreSQL concurrency/rollback, replay, configuration, Modulith, review and
integration proofs for Issue [#39](https://github.com/PiresRenan/OrderHub/issues/39).

Completed Modulith publications already use DELETE completion mode;
incomplete/failed publications retain recovery authority. Authoritative state,
workforce audit, privileged evidence, Orders/Inventory idempotency, analytical
subject mappings and Flyway history remain excluded. No generic cleanup
framework, new infrastructure, archive tier or HTTP deletion surface is added.
PostgreSQL autovacuum/ANALYZE and JVM GC tuning remain separate operational
concerns. OH-021 and OH-022 remain outside this completed scope.

## Identity provisioning and account lifecycle — OH-019 COMPLETE

OH-019 completes authorized atomic Staff provisioning, an explicit first-Staff
cold start, one-time Customer account linking, external identity
link/unlink/relink/provider migration, and membership suspension, suspension
recovery and terminal termination. User, membership, Staff, Customer and
authorization ownership remain separate.

Thin HTTP routes reuse the production JWT trust boundary. Proofs are bounded,
digest-only and one-time; owner-local evidence commits atomically with the
business mutation. PostgreSQL concurrency, rollback, anti-enumeration and real
JWT acceptance are covered by the canonical 1502-test clean verification with
zero failures, errors or skips on 2026-09-11.

[ADR-0017](adr/ADR-0017-tenant-identity-provisioning-and-account-lifecycle.md)
is TESTED; the [execution evidence](oh019-execution-evidence.md) and
[HTTP contract](oh019-http-contract.md) record the implemented boundaries.
Issue #38 is closed after governed integration. Implementation completion does
not authorize release. Delivery infrastructure, generic registration,
orphan-account recovery and OH-021/OH-022 remain deferred.

## API contract and production readiness — OH-021 COMPLETE

Status: COMPLETE — implementation qualified and squash-integrated into
`pre-release` as signed/verified commit
`6e6efc1d8bb13f636c5639afee3fb420abf3105e`; the integrated tree
`b11d27346d49f7087fd2d8ec8c7aa1adb067cdeb` is identical to the final qualified
candidate tree.

OH-021 delivers a generated OpenAPI 3.1 contract for all 60 existing business
operations, a disposable authenticated local runtime, a history-preserving B44
fresh-install baseline, runtime/security hardening and coherent engineering and
operations documentation. [ADR-0019](adr/ADR-0019-api-contract-and-production-readiness.md)
is `TESTED`, and the [execution evidence](oh021-execution-evidence.md) records the
RED/GREEN, migration equivalence, review and integration proofs.

Final qualification passed a fresh Maven Wrapper `clean verify` with **1541
tests, zero failures/errors/skips**, independent aggregation across 295 XML
reports, and **320** generated OpenAPI string cases in ECMAScript legacy and
Unicode modes. Exact-head CI, Platform CI and Branch Policy all passed. All
recorded material review findings were resolved; the final corrective delta was
independently reviewed without another Codex invocation after external capacity
was exhausted.

Delivered runtime posture:

- local/development: OpenAPI document and Swagger UI enabled;
- pre-release/staging: enabled only when required and protected by authentication;
- production: interactive Swagger UI disabled and runtime API-document endpoint
  disabled unless an explicit operational/product requirement later changes the
  decision;
- CI: generated OpenAPI contract is checked against real handlers and published
  as a qualification artifact;
- browser documentation does not persist production bearer credentials;
- accepted V migrations remain immutable while B44 provides the qualified fresh
  installation checkpoint and V45+ remains the forward-evolution authority.

OH-021 does not promote `main`, create a release tag or qualify v1.0.0. Those
release actions remain exclusively in OH-022, the next v1 closure step.

## Privileged access and audit — planned and incrementally enforced

High-impact capabilities must be separated from ordinary administration.

Direction:

- immutable/append-oriented audit evidence for privilege changes and privileged
  operations;
- actor, persona, effective scope, action, resource, outcome, reason and
  correlation metadata without copying unnecessary private payloads;
- support/recovery operations should be callable without granting broad read
  access to Tenant data;
- protected/system roles require stronger mutation rules than ordinary roles;
- later evolution may introduce just-in-time privileged activation, expiry,
  approval and periodic access review when operational complexity warrants it.

OH-013 establishes authorization primitives; later slices expand the privileged
operational workflows without bypassing those primitives.

### OH-024 — retained first-operator bootstrap (v1.0.0 amendment, in progress)

[ADR-0022](adr/ADR-0022-retained-first-operator-bootstrap.md),
[#55](https://github.com/PiresRenan/OrderHub/issues/55), parent #53. An offline,
one-shot command establishes the first retained Platform operator from an exact trusted
issuer + subject. It creates one User, one binding and only `PLATFORM_TENANTS_MANAGE`, plus
append-only ceremony evidence, in one PostgreSQL transaction arbitrated by a forward-only
singleton (V46). It adds no public operation (61 remain). Admitted to v1.0.0 by the
2026-09-24 security/operability amendment.

OH-026 ([#58](https://github.com/PiresRenan/OrderHub/issues/58)) fixes the recovery
contract as an ADR-0022 amendment: no OrderHub recovery mutator, break-glass account or
reopen. Each exceptional state R1–R10 maps to normal retry, read-only verification,
normal administration, Identity-side recovery, whole-database restore, or fail-closed
security escalation. No migration, no public operation.
Known v1 limitation for release governance (OH-022): there is no Platform-administrator
succession and no public path to add a second Platform administrator. Credential loss by
the same principal is Identity-owned recovery. Permanent loss of the final authorized
principal is an unsupported security-escalation state.

### OH-027 — retained HTTPS transport boundary

[ADR-0023](adr/ADR-0023-retained-https-transport-boundary.md),
[#60](https://github.com/PiresRenan/OrderHub/issues/60), cross-project BFF-013 (D027).
The retained Kubernetes Service becomes HTTPS-only on `8443`. OrderHub terminates TLS
natively from a deployment-owned `orderhub-tls` Secret, and the `retained` profile fails
closed without it. Local/Compose HTTP is unchanged. There is no public operation, migration,
JWT or authorization change. It was explicitly admitted to v1.0.0 on 2026-09-27 as a bounded
retained security/operability amendment (ADR-0020). 61 operations and V1–V46 remain.

### OH-028 — administrative read model and retry-safe Platform creation (v1.0.0 amendment)

[ADR-0024](adr/ADR-0024-administrative-read-model-and-retry-safe-creation.md),
[#62](https://github.com/PiresRenan/OrderHub/issues/62). Bounded reads for a first-party
administration console (Platform Tenants, Tenant Staff directory, open provisioning intents,
workforce catalog, the caller's administrative capabilities, Organization detail, grants and
discovery) and retry-safe Tenant/Organization creation by client-assigned identifier. Existing
operations keep their behaviour; the two non-retry-safe creation operations are marked
deprecated. Admitted to v1.0.0 by the 2026-09-30 scope amendment (ADR-0020). Design accepted;
implementation pending.

## Durable internal publication — implemented; external delivery deferred

The existing Workforce authority-change notification uses Spring Modulith's
transactional publication registry with an idempotent Analytics consumer and
restart recovery. Owner evidence and publication commit atomically; delivery is
at least once. This is one internal projection boundary, not an external event
stream or generic delivery service. See the [architecture guide](architecture/overview.md)
and [operations runbook](operations/README.md).

A message broker is not introduced merely because events exist.

## External integrations and webhooks — planned

External systems that create Orders should primarily use an authenticated,
idempotent command/API contract.

Inbound webhook adapters may be introduced for systems that naturally deliver
events.

Outbound webhooks require durable outbox/event state first.

Webhook direction:

- versioned event schema;
- delivery/event identifiers;
- HMAC-style signature with timestamp/replay protection;
- duplicate-safe consumers/delivery ledger;
- finite retries with backoff;
- manual redelivery and reconciliation;
- no assumption of exactly-once delivery or global ordering;
- privacy-safe payload minimization.

## Later domain evolution — evidence driven

Potential future capabilities include:

- temporary Inventory reservation with TTL when cart/checkout/payment flows
  justify it;
- warehouses/locations, sourcing and stock transfer;
- receiving, damaged stock and quality-control states;
- richer Product Types/attributes and PIM workflows;
- B2B price lists, customer-group/channel pricing, discounts and promotions;
- fulfillment and shipping;
- richer customer loyalty/benefit models after CustomerProfile exists;
- search indexing when PostgreSQL Catalog discovery stops meeting measured needs;
- horizontal scaling/capacity tuning based on benchmarks rather than assumptions;
- mature custom-role lifecycle, JIT privileged access and access reviews;
- organization/store-group relationship models when multi-Tenant administration
  has a concrete business requirement;
- dedicated analytical storage/processing only when transactional-query workload,
  retention or analytical consumers justify it.

None of these items is automatically in scope merely because it appears in this
roadmap. Each requires a concrete use case, threat/failure model, acceptance
criteria and evidence before implementation.
