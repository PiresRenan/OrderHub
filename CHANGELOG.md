# Changelog

All notable OrderHub changes are documented in this file.

The project follows Semantic Versioning.

## [Unreleased]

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
