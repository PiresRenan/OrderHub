# Verification and delivery gates

Use Java 25 and the checked-in Maven Wrapper. Start Docker with Linux containers;
PostgreSQL acceptance is not replaced by H2. Tests own synthetic, disposable
databases and ephemeral signing keys. No developer `.env` or real issuer is
required by the suite.

```powershell
.\mvnw.cmd -B clean verify
git diff --check
```

Linux/macOS equivalent: `./mvnw -B clean verify`. `clean` is required for the
final candidate so stale classes/reports cannot qualify a different source tree.
Compilation, all JUnit tests, Modulith verification and executable JAR packaging
must pass. A test run with failures or skips is not final qualification.

## Focused development commands

```powershell
.\mvnw.cmd -B "-Dtest=OpenApiContractTest,ProductionHttpPostureTest,ParserEnvironmentBindingTest" test
.\mvnw.cmd -B "-Dtest=FlywayBaselineMigrationTest" test
.\mvnw.cmd -B "-Dtest=LocalDevelopmentAcceptanceTest" test
.\mvnw.cmd -B "-Dtest=OrderHubModularityTests,UsersExposedApiArchitectureTest" test
```

| Evidence | Risks covered |
| --- | --- |
| Domain/application unit tests | Lifecycle invariants, authorization envelopes and failure behavior |
| MVC/JSON tests | Validation, unknown/duplicate fields, numeric parsing, resource bounds and Problem Details |
| Real JWT acceptance | Signature/issuer/audience/time, internal binding, trusted Tenant and persona composition |
| PostgreSQL tests | Actual constraints, transactions, rollback, upgrade and locking rather than database mocks |
| Concurrent and recovery tests | Atomic stock/idempotency, proof races, privilege transitions, replica/restart outcomes |
| Modulith/ArchUnit | Dependency boundaries and exposed interfaces |
| OpenAPI contract tests | Actual handler coverage, unique operation IDs, wire types/errors, UI and production defaults |
| Baseline tests | Full schema/system data, accepted byte checksums, old-history upgrades and later migrations |
| Negative authorization matrix | Every operation of the stored OpenAPI contract over a real socket: no token, unbound identity, a persona without the permission, a persona of another Tenant, and a target that is absent versus one that is not the caller's must refuse alike; an operation without a row (or a justified exception) fails; no case changes data; request bodies are counted in bytes while they are read |
| Local development acceptance | Real issuer + application + disposable DB, authorized stock, Customer Order/replay and denied personas |
| Platform checks | Compose/image hardening, probes/shutdown, Restricted Kubernetes, replica placement, retained HTTPS (CA/SAN negatives, fail-closed Secret, rotation, key canaries) |
| Retained TLS tests | Real Tomcat TLS from external PEM, wrong CA/hostname, plaintext refusal, fail-closed material, JWT semantics over HTTPS, manifest contract |

Test methods explain Why / Covers / Prevents. Behavioral work uses RED before
minimal GREEN, then targeted regression. Metadata/docs claims require source or
executable proof; a passing route-count test does not prove every schema is
correct. Generated OpenAPI is exported to `target/contracts/openapi.json`.
Migration proof artifacts are under `target/migration-proof` when generated.

After `clean verify`, `node scripts/verify-production-artifact-isolation.mjs` inspects the
final repackaged `target/orderhub-*.jar` (entries and application class/resource bytes) and fails
if any development seed class, resource or synthetic subject, or a PEM private key, is present. It reads the
content of `BOOT-INF/classes`; of the libraries it checks only the name. CI runs it right after
full verification, after `node --test scripts/verify-production-artifact-isolation.test.mjs`
proves the guard rejects fixture entries, names, resources and markers in synthetic archives and
accepts legitimate production classes and the real main output.

After generation, `node scripts/verify-openapi-text.mjs` checks normalized text
constraints in ECMAScript with and without the Unicode flag. It prevents a
Java-only regex test from accepting patterns that reject supplementary Unicode
characters in JavaScript clients. This optional local check requires Node.js;
CI runs it using the hosted runner's Node runtime. Maven itself still requires
only Java and Docker.

## CI and review

The protected `pre-release` ruleset requires `ci-build`, `branch-policy` and
`platform-validation`, with an up-to-date target and resolved review threads.
The Java job runs full Wrapper `clean verify`; platform validation builds the
actual hardened image and exercises Compose plus two Kubernetes topologies.
The platform JWT URL is deliberately synthetic/unreachable: healthy probes do
not prove usable authentication. Real JWT and local business acceptance cover
that separate boundary.

Qualify the exact pushed candidate SHA/tree, request GitHub Codex review, resolve
material findings with regressions, then requalify any new HEAD. A previous
commit's green checks or review is not approval of changed code. Task branches
use the enforced `<type>/OH-<number>-<description>` convention and a governed
squash PR into `pre-release`. Only the return of `main` uses a merge commit; it
changes no file, so the evidence of the qualified tree stays valid
([ADR-0003](adr/ADR-0003-branching-versioning-and-release-governance.md)).
[CONTRIBUTING](../CONTRIBUTING.md) and the PR template define the review record.
OH-022 alone handles release/tag/promotion.

Historical OH-020 clean verification ran 1519 tests. Counts and timings change
with the candidate and host; see [OH-021 evidence](oh021-execution-evidence.md)
for actual final results. No capacity/SLA claim follows from a functional test
duration. Repeat a full suite only for a relevant new candidate or unresolved
failure; use focused tests while iterating.

## Test strength and measurements

### Conventions

- Waiting for a database lock: use `LockWaitHarness` (`src/test/java/.../support`). It holds the lock on one
  connection, runs the second operation on another thread, waits (5 s limit, 10 ms polling) until
  `pg_blocking_pids(<second>)` contains the first, and only then releases. Never prove blocking with `sleep`.
- Constraint violations: use `ConstraintViolations.assertViolates(<constraint name>, <action>)`. It checks an
  SQLSTATE of class 23 and the constraint name reported by the server, so a test cannot pass through another
  constraint than the one in its title. Use the real name from the schema.
- Counts on a shared container: filter by the tenant or the identity of the test; never count a whole table. When a
  count must be global (for example every user), read it before and after inside the same test, which
  is only valid because tests run in sequence.
- Tests run in sequence (no parallel forks). Do not enable parallel execution without isolating every shared fixture.

### Coverage (JaCoCo 0.8.16)

`verify` writes the report to `target/site/jacoco` (execution data in `target/jacoco.exec`); CI keeps it for 14 days.
There is no minimum: the report is a measurement, not a gate. Surefire's `argLine` starts with `@{argLine}`, which
is where JaCoCo puts its agent, so the Mockito agent and the TLS `-D` properties stay in place.

Starting measurements, 2026-12-24, commit `884de253` (a complete `clean verify`, 1927 tests):

| Module | Lines | Branches |
| --- | --- | --- |
| (application) | 9% of 11 | 0% of 6 |
| administration | 99% of 97 | 86% of 14 |
| analytics | 90% of 364 | 81% of 154 |
| api | 96% of 253 | 84% of 122 |
| authorization | 88% of 1129 | 68% of 500 |
| bootstrap | 92% of 171 | 84% of 50 |
| catalog | 97% of 1001 | 84% of 379 |
| customers | 98% of 131 | 89% of 38 |
| inventory | 98% of 574 | 89% of 200 |
| migration | 35% of 111 | 32% of 76 |
| orders | 94% of 859 | 78% of 184 |
| organizations | 93% of 430 | 86% of 104 |
| security | 92% of 911 | 86% of 470 |
| tenants | 96% of 263 | 91% of 54 |
| users | 98% of 499 | 89% of 131 |
| workforce | 89% of 1359 | 68% of 448 |
| **all** | 92% of 8163 | 78% of 2930 |

### Mutation testing (PIT 1.31.0)

Not part of `verify`. Run by hand, with `test-compile` in the same command (the Mockito agent path only exists after
that phase):

    mvn test-compile org.pitest:pitest-maven:1.31.0:mutationCoverage -Pmutation

It mutates `security.*` and `authorization.domain.*` with 6 threads. Eleven `security` test classes are excluded
because they need a database or a Spring context: `MlDsaTokenOverSocketTest` and the ten `Security*` classes that
boot the application. Part of the surviving mutants is covered by those classes, so do not chase 100%; kill the ones
that change a security decision.

Starting measurements, 2026-12-24, commit `4d55aef` (8 minutes):

| Module | Mutants | Killed (incl. timed out) | Survived | No coverage |
| --- | --- | --- | --- | --- |
| security.* | 451 | 365 (81%) | 39 | 47 |
| authorization.domain.* | 207 | 193 (93%) | 4 | 10 |

Taken before the two tests below. Two survivors that changed a security decision were killed with new tests:
`JwkSetUriPolicy` accepting plain http for a non-loopback address, and `EffectivePermissionEvaluator` letting any
override grant a permission. The other survivors are, by class: `SecurityConfiguration`,
`SanitizedBearerAccessDeniedHandler` and `SanitizedBearerAuthenticationEntryPoint` (response headers and body of
error replies), `TlsProfileGuard` and `TlsProfileConfiguration` (messages and boundaries; most of it is exercised by
the excluded classes), `BrowserCorsProperties`, `TenantDiscoveryController`, `TenantDiscoveryExceptionHandler` and
`DiscoverSelectableTenantsQuery` (boundaries, problem type and instance), the JWT classes (`JwtTokenProfile`,
`TokenAlgorithm`, `PublicKeySetReader`, `MlDsaVerifier`, `IssuerJwtDecoderFactory`, `BoundedJwkSetSource`,
`JwtValidationPolicy`, `JwtResourceServerProperties`, `AdditionalJwtTrustProperties`: messages, defensive
copies and cancellation), `VerifiedExternalIdentityAuthenticationToken`, and `AuthorizationConstraintContext`
(defensive copies).
