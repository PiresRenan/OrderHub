# Changelog

All notable OrderHub changes are documented in this file.

The project follows Semantic Versioning.

## [Unreleased]

### Promotion path and release checks (#41)

- After a release, the contract check and the previous-version check compare with the published version or fail. Only a
  tag `vMAJOR.MINOR.PATCH` is a release, and it must be in the history of the commit: `main` returns to `pre-release`
  by a merge commit, as ADR-0003 now says. The first promotion is compared with the version before the promoted one.
- The contract check refuses 26 more kinds of change that `docs/api/compatibility.md` forbids in 1.x, such as removing
  an operation that is already deprecated.
- The contract uses no `allOf`, no `anyOf` and no keyword beside a `$ref` other than `description` and `summary`. The
  contract check refuses them, because it does not see every break there.
- Two checks of Platform CI save a log before they search it, so their answer no longer depends on timing. The search for
  key material covers the image, OrderHub's own content in the JAR and the application pods before they are replaced or
  removed, and a search that fails is refused.
- `mvnw` is executable, and four pages carry the permission notice of the `LICENSE`.

### The contract says what the server sends (#41)

- The document now declares what the server already did: null on 21 more response fields, the required fields of 19 more
  response schemas, `413` on every operation with a body, and null in the list of `expectedPolicy`.
- Three `400` bodies gain a `type` and a `code` (`REQUEST_BINDING_FAILED`): a missing query parameter on `GET /orders`
  and on `GET /storefront/variants`, which are in no release yet, and a blank identifier on `GET /orders/{orderId}`.
- A multipart body is refused with `415`, like any other body that is not JSON, and no longer with a `500`.
- The cursor `afterCode` of the roles list is checked against the pattern of the contract, and another value is a `400`.
  No other response changes.
- `docs/api/compatibility.md` says what is closed in a response for all of 1.x, by name, and a test compares it with
  the contract. A status, a type, a kind or an authority band names its known values in the description, without an
  `enum`; `Retry-After` and `WWW-Authenticate` are plain text; `InventoryMovement.delta` does not exclude zero; and only
  `ProductVariantAttribute`, which a request uses too, keeps a length and a pattern for its text.
- Ten workforce schemas have public names, such as `TenantStaffPage` for `ReadTenantWorkforceUseCaseStaffPage`.
- The end-to-end tests compare the status, the media type and the body of each response that passes through their shared
  client with the committed contract.

### License and project metadata (#76)

- OrderHub is proprietary software: the terms are in `LICENSE`, and the README and the integration guides point to it.
- The POM declares OrderHub's own license, developer and addresses, and the build fails if one of them is inherited
  from the Spring Boot parent again.

### Data terms, purge and erasure (#81)

- One-time proofs are removed 30 days after they expire (proposed term); a retry with the `operationId` of a removed
  proof is a new request. The database refuses to remove a proof that has not been expired for 24 hours.
- The Kubernetes base switches the analytical purge on, with a window of 12 months (proposed term).
- New one-shot command `erase-person`; it runs with the migration account.
- The application account gains `DELETE` on the three proof tables and may now update only `active` of an identity
  binding.
- V69 to V73 add three indexes built `CONCURRENTLY`, the delete guards and the `ERASED` evidence.
- [Data retention](docs/operations/data-retention.md) lists every table and its proposed term.

### Customer accounts and catalog (#80)

- `GET /storefront/customer-accounts` lists the caller's Customer accounts in the Tenant.
- `GET /storefront/variants` lists what a Customer may order, with the price in one currency and whether one unit would
  be accepted now; it needs `CUSTOMER_CATALOG_VIEW` and the exact account link, and refuses with
  `CUSTOMER_CATALOG_ACCESS_DENIED`.
- V67 and V68 add two indexes built `CONCURRENTLY`.

### Customers of a company (#80)

- `PUT /administration/tenants/{tenantId}/customers/{customerId}` creates a Customer under the Tenant's own
  reference; `GET` on the same path and on `.../customers` reads them.
- New permissions `CUSTOMERS_VIEW`, `CUSTOMERS_MANAGE` and `CUSTOMER_CATALOG_VIEW`, and the functional role
  `ORDERS_OPERATOR`.
- Account-linking proofs are issued, cancelled and consumed under `CUSTOMERS_MANAGE` or `TENANT_MEMBERS_MANAGE`.
- V62 to V66 add the reference and creation date (existing profiles receive `legacy-<customerId>`), the append-only
  creation evidence and the permissions.

### Customer orders: frozen price, date and lists (#80)

- `POST /orders` accepts `currencyCode` and `expectedTotalMinorUnits` and freezes the unit prices and total; it refuses
  a missing, changed or oversized price before storing anything. Order responses add `createdAt`, `currencyCode`,
  `totalMinorUnits` and `unitPriceMinorUnits`.
- `GET /orders` lists a Customer's Orders; `GET /administration/tenants/{tenantId}/orders` and
  `.../orders/{orderId}` show the company the Orders it received, under `ORDERS_VIEW`.
- V58 to V61 add the columns, their checks and two indexes built `CONCURRENTLY`. See
  `docs/adr/ADR-0032-customer-ordering.md`.

### Platform grants, functional Staff roles and Staff label (#62)

- The first-operator ceremony grants the five Platform permissions, `PLATFORM_GRANTS_MANAGE` among them, and records
  them in `granted_permissions`. An installation whose ceremony ran with the single earlier permission is not
  supported (ADR-0031).
- Three operations list, grant and revoke Platform permissions, with self-grant refused and no permission left
  without a holder (OH-030).
- Five functional Staff roles and the position `OPERATIONS_V1` in every Tenant (OH-031, ADR-0026).
- A Staff invitation may carry `staffLabel`, erased when it is no longer needed (OH-032, ADR-0027).
- V53 to V57. See `docs/operations/migrations.md`.

### Telemetry and structured logs (#73)

- With `ORDERHUB_OTLP_ENDPOINT` set, metrics and traces are sent over OTLP to a collector with the JDK HTTP client;
  without it nothing is sent. `ORDERHUB_TRACE_SAMPLING_RATIO` decides the sampled fraction. There is no metrics route.
- The console is ECS JSON (text under the development profile), with the trace id, six fixed event codes and stack
  traces without exception messages. A failure that nothing answered gives the documented `500` problem. A refusal to
  start still gives the reason that the service wrote, and a stack trace names the path of a file that cannot be read.
- ADR-0030 records the choice.

### Production limits and transient failures (#72)

- Database connections: a pool of 10 per replica (`ORDERHUB_DB_POOL_SIZE`), bounded lock, statement and transaction
  times, and a separate connection for readiness.
- The session limits are set before the pool settings are read, so `SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT`
  no longer stops the start, and `options`, in the database URL or in `data-source-properties`, is refused.
- A transient database failure answers `503` with `Retry-After: 1` and `TEMPORARILY_UNAVAILABLE`; a lost connection
  does so only on order creation. The cause is kept through every translation, so this holds at any step of a request,
  and a test guards the `catch` blocks. `docs/api/errors.md` lists every code.
- A category hierarchy is at most ten levels deep (`409`, `CATEGORY_DEPTH_EXCEEDED`, type
  `urn:orderhub:problem:category-depth-exceeded`). Catalog problem types are lower case with hyphens, like those of the
  other modules.
- Pure catalog reads take no row locks, and the position change takes the governance lock first.
- The JVM heap follows the container limit (50%) and the process exits on out-of-memory. The base manifest asks for
  `768Mi` of memory, request and limit: with `512Mi` a full heap got the container killed. Its CPU limit is one core
  instead of half.
  `docs/operations/release-qualification.md` has the measurements.

### Administrative read model and retry-safe creation (#62)

- Thirteen additive operations for the administration console: list, read and create Tenants and Organizations,
  Organization grants and discovery, the caller's administrative capabilities, and the Tenant workforce (Staff, open
  invitations, departments, positions and roles). `PUT /platform/tenants/{id}` and `PUT /platform/organizations/{id}`
  create with a client-chosen identifier, so a repeat after a lost response is safe. The two `POST` creations are
  marked deprecated. ADR-0024 records the bounds and plans.
- V50 to V52 add `staff_profiles.created_at` and two indexes built `CONCURRENTLY`. Migrations now set
  `spring.flyway.postgresql.transactional-lock=false`, because Flyway's transactional lock blocks a concurrent index
  build; two migrators started together still serialize on a session lock. See `docs/operations/migrations.md`.

### Production shape on Kubernetes (#74)

- Staging and production overlays reference images by digest, with their own migration overlay.
- The namespace network is closed by default, with explicit allows for the BFF, DNS, the database, the token issuer and
  the telemetry collector. **A deployment that applies this base must add the rules for what is not a labelled pod of
  the namespace, and the egress of its other workloads** (see `docs/operations/README.md`).
- A dedicated `ServiceAccount` without a token, a 5 s `preStop` pause and a 35 s grace period.
- The startup probe allows two minutes instead of 30 s, which killed a slow but healthy start, and the progress
  deadline is 300 s.
- Platform CI validates every overlay on the API server and against the rules of
  `scripts/check-production-manifests.mjs`, proves the policies with connections and replaces every replica under
  continuous requests.

### Stronger tests and checked module boundaries (#71, #78)

- Lock tests observe the wait in PostgreSQL instead of sleeping, and a test of refused data names the constraint.
- Every module declares its dependencies. Tests guard the layers of each module, the two writers of the memberships and the
  tenant in every SQL statement; ADR-0028 defers row-level security.
- Production code that nothing used is gone, the separation of duties constraint among it. `docs/testing.md` has the starting
  coverage and mutation numbers.

### Database accounts, migration step and SHA-384 digests (#68)

- The application connects as `orderhub_app`, which holds only the privileges its code needs; the
  schema owner `orderhub_owner` is used only to migrate. `infra/postgres/roles.sql` creates both,
  and `afterMigrate.sql` applies the privileges after every migration. V47 refuses `TRUNCATE` on the
  four audit tables that still accepted it.
- Migrations run as a separate step: the `migrate` command, a Kubernetes Job with its own Secret
  and a Compose service. The retained application no longer migrates; it refuses to start while a
  migration is pending or failed, and accepts a newer schema. A failed migration prints
  `MIGRATE: FAILED stage=... version=... sqlstate=...`. A Compose database created before this
  change needs the two accounts added once (see `docs/operations/README.md`).
- `docs/operations/migrations.md` states the online-migration rules, the rollback rule N-1 and the
  point of no return. CI runs `squawk` on every migration above V46 and starts the previous
  version on the migrated schema.
- **Digests move from SHA-256 to SHA-384.** V48 and V49 let the eight digest and fingerprint
  columns hold 48 bytes (96 hexadecimal characters) besides the old size, without changing a row.
  The code now writes and looks up only SHA-384. As a result, a credential that was issued before
  the change and is still pending (customer account link, external identity link or Staff
  provisioning), an Idempotency-Key used for an Order before the change, an inventory movement
  operation recorded with fingerprint version 1 and a repeated first-operator request after a
  completed ceremony are no longer recognized: a pending credential is refused like an unknown one and must be issued again, and a
  repeated old Idempotency-Key or movement operation id is treated as a new request or a conflict.
  This is acceptable because no version has been published yet. Removing the 32-byte size from the
  checks is left for after 1.0.0.

### Token algorithms per issuer and ML-DSA-87 (#69)

- Breaking configuration change: `orderhub.security.jwt.algorithms` (`ORDERHUB_SECURITY_JWT_ALGORITHMS`)
  and the same key on every additional issuer are mandatory, from the closed list `ML-DSA-87`, `RS256`.
  Existing deployments add `RS256`. The algorithm comes from the configuration, never from the token.
- ML-DSA-87 tokens are accepted: `AKP` keys (RFC 9964) are read from the same key set and verified with
  the JDK signature. A key set carrying a private part, in any key family (RSA or EC `d`, a symmetric key,
  `priv`), is refused whole. `server.max-http-request-header-size` is 16 KB.
- The `/identity/bootstrap/*` routes answer `503` `authentication-unavailable` with `Retry-After: 5` when no
  public key of the issuer can be obtained, as every other route does, instead of a `401`. The OpenAPI
  document declares that `503` on both routes.
### Request body limit and refusal matrix (#70)

- A request body above `orderhub.http.max-request-body-bytes` (default 1 MiB) is refused with `413`
  (`request-too-large`). The bytes are counted while the body is read, so a body without `Content-Length` is
  cut too, and the check runs after authentication: a request without a valid token is still a `401`.
- A test now derives one refusal case per operation from the stored OpenAPI contract (no token, unbound identity,
  no permission, another Tenant, absent versus not-yours) and fails for an operation that has no row.

### Bounded public key retrieval (#69)

- The public keys of each token issuer are fetched with the JDK HTTP client under hard limits: up to 1 s
  to connect and 3.5 s in total (body included), status `200` only, no redirects, at most 64 KiB, and at
  most one fetch per window (30 s after a success, 5 s after a failure). The keys are cached for 5 minutes with refresh ahead and
  stay usable for 1 hour while the issuer is down. With no key held, because the issuer is down or publishes none, requests now get
  `503` with `Retry-After` instead of a `500`; a token with an unknown `kid` is a `401` and cannot cause
  a `503`. A `jwk-set-uri` with plain `http` outside loopback no longer starts. The deadlines are
  `orderhub.security.jwt.key-fetch.connect-timeout` and `.response-timeout`, and their sum may not exceed
  5 s. See ADR-0029.

### Transport profile: TLS 1.3 with ML-KEM-1024 (#69)

- Breaking operational change: every TLS connection of the application, inbound and outbound, uses TLS 1.3, the
  cipher suite `TLS_AES_256_GCM_SHA384` and the key exchange groups `MLKEM1024` and `SecP384r1MLKEM1024`
  (today the JDK offers the hybrid one). The image sets this in its `ENTRYPOINT`, so the `migrate` and
  first-operator commands follow it. Certificates, and the signatures on them, are ECDSA P-384 with SHA-384: a
  database or a key endpoint with another certificate is refused, and a listener with one does not start. The
  `retained` profile reads what is in effect and does not start outside the profile. An external token issuer that offers no such group is reached
  through a gateway that does: point `jwk-set-uri` at it. See `docs/operations/README.md`.
- The database URL of a `retained` deployment must set `sslmode=verify-full`, `channelBinding=require` and
  `sslrootcert`, also for the migration Job and the first-operator command, and
  the database must serve TLS 1.3 with a P-384 certificate (the Kubernetes base mounts the authority from a new
  `orderhub-database-ca` Secret). Clients of the listener, such as `curl`, need `--curves SecP384r1MLKEM1024`, and the
  probes need Kubernetes 1.36 or newer. See `docs/operations/README.md`.
- `bootstrap-first-operator` runs under the `retained` profile without the certificate and private key of the server,
  which it does not use. Before, it stopped with `PERSISTENCE_FAILURE` when they were absent.
- A request without a valid token never makes the server read its body: the form filter of the framework, which read a
  form sent with `PUT`, `PATCH` or `DELETE` before the token was checked, is off.
- The contract names both waits of a `503`: `Retry-After` is `1` or `5` seconds.
- The request body buffer grows with the bytes that arrive instead of reserving the declared length, and
  activating a Product that does not exist in the Tenant answers `404`, as the contract declares.

### Security documents and guards (#79)

- New `docs/security/threat-model.md` links each threat to a control and to a test that exists; a test checks
  every citation. The security overview now states that separation of duties does not exist in 1.0.0, the
  procedure for a person who comes back to a Tenant, and where the attempt rate of the bootstrap routes is limited.
- The Staff invitation now lives for 15 minutes by default (it was 30), like every other one-time credential.
  `orderhub.workforce.staff-provisioning.intent-ttl` keeps its meaning; a deployment that sets it explicitly is
  not changed.
- Anonymous API documentation is also refused under the `retained` profile, besides `production`, `prod`,
  `staging` and `pre-release`.
- `SECURITY.md` says how to report a vulnerability in private, through GitHub's private vulnerability reporting, and
  when to expect an answer.

### Build rules and support policy (#77)

- The Maven build enforces dependency convergence, a JDK in `[25,26)`, bytecode for Java 25, Maven
  `[3.9.16,4)` and no repeated dependency version in the POM. `docs/ROADMAP.md` states the Spring
  Boot version policy.

### Spring Boot 4.2.1 and Java 25 (#67)

- The application moves to Spring Boot 4.2.1 (Spring Modulith 2.2.0, ArchUnit 1.5.1, springdoc
  3.3.0) and Java 25, with Tomcat 11.0.30, Jackson 3.1.9 (Jackson 2 leaves the application), Flyway
  12.11.0, PostgreSQL driver 42.7.15, HikariCP 7.1.0 and JUnit 6.1.3. This closes 5 CRITICAL and 5
  HIGH CVEs of the previous dependency set, in Tomcat and Jackson. The image uses Eclipse Temurin 25
  on Ubuntu 26.04 with the operating system packages taken from a fixed archive date and without the
  unused `pebble` program of that base, and CI uses the JDK extracted from the image build stage.
  The HTTP contract is unchanged. Mockito is attached as an agent at test startup.

### Breaking-change check and compatibility policy (#75)

- `scripts/check-contract-breaking-changes.sh` runs the pinned `oasdiff` between the contract
  copy at the latest `vMAJOR.MINOR.PATCH` tag and the generated document in CI; without a tag it
  says there is nothing to compare with. `docs/api/compatibility.md` states the 1.x policy.

### Image vulnerability gate and weekly scan (#77)

- Platform CI scans the image with the pinned Trivy and fails on a fixable HIGH or CRITICAL
  vulnerability; findings without a fix are listed in the job summary. Exceptions
  (`security/scan-exceptions.txt`) expire within 30 days. A weekly workflow scans the image and lists
  the findings of its base images, and all workflows run on `ubuntu-26.04`.

### Dependency updates and review (#77)

- Dependabot proposes Maven, Docker and GitHub Actions updates monthly, grouped, with a 7-day
  cooldown; each pull request is a notice. The branch policy accepts `dependabot/...` branches
  only from `dependabot[bot]`, and a dependency review fails pull requests that add a HIGH or
  CRITICAL advisory.

### Committed contract copy and digest (#75)

- `docs/api/openapi.snapshot.json` is the canonical copy of the generated OpenAPI document and
  `OpenApiSnapshotTest` fails, naming the changed paths, when the document drifts from it.
  `info.x-contract-digest` publishes its SHA-384, kept in `contract/openapi.digest`.

### Exact JSON integer bound for prices and stock (#75)

- A price (`minorUnits`) or a stock quantity above 9007199254740991 (2^53 - 1) is now
  refused with `400` and nothing is stored; the OpenAPI schemas declare the `maximum`.
  A receipt or adjustment that would take stock beyond the limit conflicts with `409`.

### Base image security update (OH-029, security)

- Both `eclipse-temurin` base images (build and runtime) move from `21.0.12_8` to the
  official `21.0.12.1_1` images, pinned by digest. They ship `libssl3t64` and `openssl`
  `3.0.13-0ubuntu3.16` (Ubuntu USN-8847-1, CVE-2026-84782) and the Java 21.0.12.1 security
  update.
- No package-manager step is added. No application code, public contract, migration or
  configuration change.

### Retained HTTPS transport boundary (OH-027, v1 security/operability amendment)

- The retained Kubernetes Deployment activates the `retained` profile. OrderHub then
  terminates TLS on its embedded Tomcat listener (`8443`) from PEM material in the
  deployment-owned `orderhub-tls` Secret, mounted read-only.
- The `orderhub` Service exposes only `https:8443`. Probes keep their paths and use
  HTTPS on the same listener. Missing or unusable TLS material prevents startup, with
  no HTTP fallback.
- Local Compose and the development launcher remain plaintext HTTP on loopback `8080`.
- No public operation, migration, JWT, authorization or Tenant change. See ADR-0023.
- Admitted to v1.0.0 by an explicit amendment (ADR-0020, ADR-0023).

### Retained first-operator bootstrap (OH-024, v1 security/operability amendment)

- The offline, one-shot command `bootstrap-first-operator` establishes the first
  retained Platform operator from a deployment-owned receipt holding an exact trusted
  issuer + subject. It creates one User, one exact binding and only
  `PLATFORM_TENANTS_MANAGE`, plus append-only ceremony evidence, in one PostgreSQL
  transaction.
- V46 adds the `bootstrap` schema: a forward-only singleton (`OPEN -> COMPLETED`) and
  single-success evidence. It seeds no identity or authority. A completed ceremony is
  replayed from its stored operation id and request fingerprint, never from current
  bindings or current issuer trust.
- The command never migrates the schema. V46 must be applied by the deployment
  migration step first. Its only output is one outcome line, and every log event is
  discarded regardless of configured logger levels.
- No HTTP route, startup seed or password handling is added. The public contract stays
  at 61 operations.
- Admitted to v1.0.0 by an explicit amendment (ADR-0020, ADR-0022). The accepted
  migrations become V1–V46.

### Tenant discovery (OH-023, v1 scope amendment)

- `GET /tenants` lets the authenticated internal User discover the Tenants in
  which it currently holds an ACTIVE membership and whose Tenant is ACTIVE, as
  `{id, name}` with `Cache-Control: no-store`. Discovery never grants authority,
  and every Tenant-scoped request still establishes trusted Tenant context.
- Bounded scan pagination: `limit` 1–100 (default 50), exclusive `afterId`, and
  `nextAfterId` set to the last scanned membership. Pages may be short or empty
  while more remain, and only a null `nextAfterId` ends the scan.
- V45 adds an additive `(user_id, status, tenant_id)` index on
  `users.tenant_memberships`.
- Admitted to v1.0.0 by an explicit scope amendment (ADR-0020, ADR-0021). The
  final contract has 61 operations.

### Release qualification

- OH-022 adds explicit browser-origin admission without a mandatory BFF,
  requires JWT expiry, and supports a per-issuer Cognito access-token profile
  while retaining generic provider migration.
- Continuous real HTTP qualification connects Platform/Organization, first
  Staff, Catalog, Inventory, Customer linking, Orders and Tenant recovery,
  with durable state and authority-boundary assertions.
- Human Cognito/PKCE guidance distinguishes delegated human access from
  POST-v1 machine, payment and AI/ML capabilities.
- A reproducible mixed-workload experiment measures contention, pool saturation
  and recovery. Artifact metadata is aligned to the 1.0.0 candidate; stable
  publication remains subject to recorded qualification gates.
- The Cognito profile admits only App Client IDs on an explicit per-issuer
  allowlist, and the JWT token profile must be configured explicitly instead of
  defaulting to the generic policy.
- Identity failures are classified at their owning boundary: a typed Users
  persistence failure becomes a sanitized 503, an unbound identity stays 401 and
  an unexpected defect is a sanitized 500 without retry advice.
- The generated OpenAPI is byte-reproducible across JVMs.
- The disposable development launcher seeds a multi-tenant catalog: three
  Organizations, five Tenants, thirteen documented personas, Staff, Customers,
  catalog and inventory states, Orders covering every allocation outcome and
  outstanding proofs, published through a deterministic fixture manifest.
- Real-socket end-to-end suites cover all 60 public business operations, with a
  coverage contract that fails when a served operation has no classified test.
- Verified system usage, frontend integration and application integration
  guides, with executable documentation contracts.
- A production-artifact isolation gate rejects development seed classes,
  resources or markers in the packaged JAR.

### Added

- OH-021 generated OpenAPI 3.1 contract for all 60 business operations, opt-in
  development Swagger UI, and executable contract/documentation drift checks.
- Disposable local PostgreSQL/JWT development launcher with synthetic
  personas, owner-mediated seed data, and real HTTP acceptance coverage.
- Frozen Flyway B44 fresh-install baseline with historical checksum,
  schema/permission equivalence, upgrade and future-migration proofs.
- Engineering entry point and API, architecture, security, development,
  configuration, migration and operations guides.
- Two-stage integration and release governance using `pre-release` and `main`.
- Task-based branch naming and hierarchical integration workflow.
- Automated CI verification for Java 21 and Maven.
- Automated branch-source and pull-request-title policies.
- Pull request engineering template.
- Semantic Versioning and immutable release-tag policy.
- Hardened Orders create-order HTTP vertical slice with explicit application ports, RFC 9457 errors and architecture verification.
- Configurable JSON parser and Orders request resource-safety limits.

### Changed

- Development version lifecycle formalized for the pre-1.0 phase.

### Security

- GitHub Actions dependencies are pinned to immutable commit SHAs.
- Production promotion requires validation before reaching `main`.
- Orders rejects duplicate JSON properties, unsafe numeric coercion and
  excessive parser/request resource consumption.
- API error responses avoid reflecting rejected private values and internal
  exception details.

### Fixed

- JSON parser environment aliases now configure the actual Jackson limits.
- Resource Server authentication and access denials return bounded Problem
  Details without reflecting credentials, selectors or internal causes.
- Pull request CI now fetches the Git history required to compare changes
  against the exact pull request base commit during repository hygiene checks.
