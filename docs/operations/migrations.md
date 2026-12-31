# Database installation and upgrades

Flyway owns the PostgreSQL schema, including the Spring Modulith publication registry.
Spring Boot 4.2.1 resolves Flyway **12.11.0**. PostgreSQL **18.6** is the pinned development
and test engine. The accepted history contains **44 versioned scripts** up to V46, plus V47 (audit
tables), V48 and V49 (SHA-384 digests), V50 to V52 (the administrative read model), V53 and V54 (Platform grant
administration), V55 (functional Staff roles), V56 and V57 (Staff label) and V58 to V61 (Order date, price and list
indexes); V19 and V20 are deliberately absent and must not be reused. Where this page says
"the application", it means the retained application: it never migrates, a Job does
([ADR-0025](../adr/ADR-0025-production-database-access-and-migration-execution.md)).

## Two installation paths, one accepted schema

The application discovers both `classpath:db/migration` and `classpath:db/baseline`.

| Database state | What `migrate` does |
| --- | --- |
| Empty, without Flyway history | Runs `B44__orderhub_schema.sql`, then versioned migrations newer than 44, then `afterMigrate.sql`. |
| Already managed by Flyway | Ignores B44 and applies only outstanding versioned migrations. |
| Already current | Validates history and performs no schema changes. |
| Nonempty, without Flyway history | Fails closed; it is not automatically adopted or overwritten. |

B44 is a frozen, generated projection of V1–V44. It creates the final schema directly,
including functions, triggers, constraints, indexes, defaults, and the 24 canonical
permission rows. It includes no users, tenants, credentials, sample orders, or other
development fixtures. A fresh installation records one `SQL_BASELINE` history row at
version 44; it does not fabricate 42 historical execution records.

This is Flyway's **baseline migration** feature. It is different from the `baseline`
command, which marks an existing database as having reached a version without executing
its migrations. B44 and V44 may share a version. The feature is available in Community;
no paid license or extra dependency is required. See the official
[baseline migration semantics](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/baseline-migrations),
[feature matrix](https://documentation.red-gate.com/flyway/learn-more-about-flyway/feature-summary),
and [baseline command](https://documentation.red-gate.com/flyway/reference/commands/baseline).

## Immutable history and future changes

Do not edit, delete, rename, or renumber accepted V scripts. Do not change B44 after its
acceptance. `V1-V44.sha256` records the accepted source bytes; `.gitattributes` keeps SQL
line endings at LF across platforms. Tests verify all 42 hashes.

Future schema or canonical-data changes belong in V45 and later. OH-023 (v1.0.0 scope
amendment) adds `V45__index_tenant_memberships_by_user_status.sql`, an additive index for
self-scoped Tenant discovery ([ADR-0021](../adr/ADR-0021-self-scoped-tenant-discovery.md)),
so the v1.0.0 migration history is V1–V45.
OH-024 adds `V46__establish_first_operator_bootstrap.sql`: the `bootstrap` schema holding the
forward-only singleton ceremony row (seeded `OPEN`, with no identity) and its append-only
success evidence ([ADR-0022](../adr/ADR-0022-retained-first-operator-bootstrap.md),
[runbook](first-operator-bootstrap.md)). It seeds no User, binding, grant or secret.
The 2026-09-24 OH-024 amendment (ADR-0020) makes the v1.0.0 migration history V1–V46;
V1–V45 and B44 are unchanged.
It builds with a plain `CREATE INDEX` inside the Flyway transaction, which blocks writes to
`users.tenant_memberships` for the duration of the build. Both installation paths
then apply those same migrations after reaching version 44. B44 is not regenerated for
each change. Historical migration tests continue to use `classpath:db/migration` alone;
the dedicated baseline tests use both locations. Moving B44 into `db/migration` would
change the meaning of tests that reconstruct an older schema.

Never use `repair`, `baselineOnMigrate`, out-of-order execution, checksum suppression,
or manual history-table edits to conceal drift. B44 is a fresh-install convenience
requested for OH-021; it is not a measured startup-performance guarantee.

## Reproduce and review the snapshot

The generator requires PowerShell and a running Docker engine. From the repository root,
choose an output file that does not exist:

```powershell
.\scripts\generate-baseline.ps1 -OutputPath "$env:TEMP\B44__orderhub_schema.candidate.sql"
git diff --no-index -- src/main/resources/db/baseline/B44__orderhub_schema.sql "$env:TEMP\B44__orderhub_schema.candidate.sql"
```

The first command verifies the accepted file hashes, creates a disposable PostgreSQL
18.6 container with no published ports, mounts the migration directory read-only, and
executes each accepted script in version order with `psql --single-transaction` and
`ON_ERROR_STOP`. It waits for TCP readiness rather than assuming a fixed startup delay.
It never connects to an application database, overwrites an existing output file, or
changes accepted migration files. Its synthetic password belongs only to that disposable
container, which is removed on completion or failure.

The candidate combines `pg_dump --schema-only --no-owner --no-privileges` with a
column-explicit insert dump of `access_control.permissions` alone. Transport `\restrict`
and `\unrestrict` lines and dump header/version/footer metadata are removed. Dump session
directives become `SET LOCAL`, and the generated `set_config` search-path directive uses
transaction-local scope. The companion `.sql.conf` requires transactional execution.
This prevents dump timeouts/security settings from leaking into reused application pool
connections; a regression test borrows both migration-pool connections after execution.
Object definitions, function bodies, and object comments retain their semantics. The
Flyway history table is excluded. There are no sequence/identity generators, custom
types, or extensions introduced by V1–V44; the complete schema comparison would detect
them if this frozen source changed.

Dump files are copied from the container as bytes and processed with LF-only separators.
PostgreSQL emits literal carriage returns inside Unicode whitespace-check strings;
ordinary line-oriented stdout capture would corrupt those constraints. Direct constraint
catalog equality verifies those characters as well as the operators and bounds.
The generator replaces only the nine exact dumped trim-set literals with the original
`U&'\0009\000A...'` Unicode-escape notation. It checks the occurrence count and preserves
every code point, avoiding hidden control characters and trailing whitespace in reviewed
SQL. It removes extra EOF newlines without rewriting other SQL literals or expressions.

The generator uses the immutable V files as input. The test independently replays those
same files using **Flyway**, so successful generation alone is not the acceptance proof.
Review a regenerated candidate; do not replace an accepted B44 with it.

## Executable acceptance proof

```powershell
.\mvnw.cmd -B '-Dtest=FlywayBaselineMigrationTest' test
```

The test uses the pinned PostgreSQL image and the application's Flyway dependency. It
checks:

- Fresh installation executes exactly one B44, validates, and has no work on a second run.
- A complete `pg_dump` schema and column/constraint catalog comparisons are identical
  between V1–V44 replay and B44, including column ordinals, nullability, generated/identity
  attributes, types, defaults, and collations.
- All 24 permission rows match exactly, the publication registry exists, and every other
  application table is empty.
- A V42 database upgrades through V43/V44 with both locations, retaining every preexisting
  history row and checksum, revoked identity ownership, suspended membership, and customer
  binding data; no B44 execution is recorded.
- A synthetic V45 applies once to both fresh and historical installations and produces the
  same final schema. That probe uses temporary copies of the accepted prefix so an actual
  future V45 will not collide with it.
- Accepted migration bytes remain unchanged and B44 remains outside the historical location.
- Dump session settings do not replace configured timeouts, function-body checks, or row
  security on either reused pool connection.

PostgreSQL deparses `BETWEEN` as nested `AND` nodes and flattens those associative nodes
when restoring its own output. The complete dump comparison therefore restores the
historical dump into another disposable database and dumps it again before comparison;
it never strips or rewrites expression parentheses. Direct column catalogs and PostgreSQL's
pretty-printed constraint definitions are also compared between the original V-chain
database and B44. Original, canonical reference, and B44 dumps are retained under
`target/migration-proof/` for inspection.

These tests run during normal `clean verify`. Runtime bootstrap and health acceptance
also exercise the application's dual-location configuration. This evidence qualifies
OH-021's migration behavior; release promotion and production approval remain OH-022 work.

## Upgrade and recovery procedure

1. Record the application artifact and current Flyway version/history. Confirm the database
   is a managed installation and that a restore-tested backup is available.
2. Review outstanding V migrations and their locking/data effects before the rollout, against
   the rules below.
3. Run the migration Job with the schema owner credential (see [Operating OrderHub](README.md)
   for the order of the commands) and wait for it to complete. Then apply the new application
   version; it refuses to start while a migration is pending or failed. Route traffic only after
   readiness succeeds.
4. If the Job fails, keep its output and the original history. Resolve the cause before applying
   it again; do not bypass validation or manually mark a migration successful.

Never run Flyway `clean` against a retained database.

### Upgrade note: administrative read model

V50 adds the nullable column `workforce.staff_profiles.created_at`, with a default for rows written
from then on, and fills it for existing Staff from the `CONSUMED` provisioning evidence; a profile
nobody can date stays `NULL`. V51 and V52 build the two indexes of ADR-0024 with `CREATE INDEX
CONCURRENTLY`, each in a file of its own with `executeInTransaction=false`. The previous
application version ignores the column and the indexes.

Flyway's default lock is a transaction that stays open for the whole run, and a concurrent build waits for every
older transaction, so the build would wait for the migrator itself until `lock_timeout` ended it
(SQLSTATE `55P03`). Every path that migrates therefore sets
`spring.flyway.postgresql.transactional-lock=false` (the Flyway property
`flyway.postgresql.transactional.lock`): the migrator takes a session-level advisory lock instead, and
two migrators started together still wait for each other.

### Upgrade note: Platform grant administration

V53 adds the permission `PLATFORM_GRANTS_MANAGE`, admits it in the two closed lists of the grant evidence and adds
`bootstrap.first_operator_ceremony_events.granted_permissions`, with the checks `NOT VALID`; V54 validates them.
The previous application version keeps running. The ceremony of this version grants the whole Platform set.
Installations whose ceremony completed with the earlier single permission are not supported; none exists
(ADR-0031).

### Upgrade note: functional Staff roles

V55 adds data only (ADR-0026): the five functional roles and, in every Tenant that has the governor position, the
department and position `OPERATIONS_V1`. A Tenant that already has a role of its own with one of the five codes
refuses the whole migration. A first-Staff ceremony issued by the previous application version after V55 does not
create `OPERATIONS_V1`; issue it with this version.

### Upgrade note: Staff label

V56 adds a nullable `staff_label` to Staff invitations and profiles with its checks `NOT VALID`, and V57 validates
them (ADR-0027). The application account also needs `UPDATE (staff_label)` on the profile, which `afterMigrate`
grants. The previous application version keeps running; it writes no label, and the label left by a membership it
terminates is erased by the hourly sweep of this version. The hourly purge is on unless
`orderhub.workforce.staff-label-purge.enabled=false`.

### Upgrade note: Order date and price

V58 adds `created_at`, `currency_code` and `total_minor_units` to `orders.orders` and
`unit_price_minor_units` to `orders.order_items`, with checks added `NOT VALID`; V59 validates them.
The date has a stable default, so no row is rewritten, and Orders written before V58 carry the time
of the migration. The previous application version keeps inserting without the new columns. V60 and V61
build the two list indexes with `CREATE INDEX CONCURRENTLY`, each in a file of its own with
`executeInTransaction=false`.

### Upgrade note: SHA-384 digests

V48 and V49 widen the eight digest and fingerprint checks to accept 32 or 48 bytes (64 or 96
hexadecimal characters), without changing a row: V48 adds the checks `NOT VALID`, V49 validates
them. From this version the application writes and looks up only SHA-384. What stops being
recognized, and why:

- a link or provisioning credential issued before the upgrade and not yet used is refused like an
  unknown credential, because its stored digest was computed with the previous algorithm: issue it
  again, and cancel the old one if it must not stay open;
- an Idempotency-Key used for an Order before the upgrade no longer matches its stored row, so
  repeating the request creates a new Order;
- an inventory movement operation recorded with fingerprint version 1 conflicts if its operation id
  is repeated;
- repeating the first-operator command after a ceremony that completed before the upgrade is no longer
  recognized as the same operation: it reports that the ceremony is already completed, which is
  what any other request gets.

This is acceptable because no version has been published yet. The previous application version keeps
writing the old size during a rollout, and the checks accept it.

## Online migrations

During a rollout the previous version (N-1) keeps running against the new schema, so a migration
must be safe for the database in use and for the version before it. Every migration above V46
follows these rules, and `scripts/check-migrations.sh` enforces what a tool can see.

1. **Expand, then contract.** Add first, in one release; stop using the old shape in code; remove
   it in a later release, after no supported previous version reads it. Never drop or rename a
   column, table or constraint that the previous version still uses.
2. **New columns are nullable or have a constant default.** No volatile default
   (`now()`, `gen_random_uuid()`), because it rewrites the table. Fill existing rows afterwards.
3. **`lock_timeout` first.** Start the migration with `SET LOCAL lock_timeout = '5s';`, so a
   migration waits only a moment for a lock instead of blocking every query behind it. The
   Job fails and is applied again; it does not hang.
4. **Constraints are added `NOT VALID` and validated in a later migration.** `ADD CONSTRAINT ...
   NOT VALID` takes a short lock; `VALIDATE CONSTRAINT` scans the table while writes continue.
   Put the two in different versions so each is its own transaction.
5. **Indexes are built `CONCURRENTLY`**, in a migration of their own with a companion file
   `V<n>__<name>.sql.conf` containing `executeInTransaction=false`, because `CREATE INDEX
   CONCURRENTLY` cannot run in a transaction. Use `IF NOT EXISTS`, so the migration can be
   repeated after an interruption.
6. **Backfills run in batches**, each its own short transaction, outside the schema migration
   when they are large.
7. **No `TRUNCATE`, no `ALTER TABLE ... SET LOGGED/UNLOGGED`, no type change that rewrites a
   large table.**
8. **A new table needs a row in the privilege matrix** of `afterMigrate.sql` and of
   `DatabaseAccountsTest`; the test fails without it.
9. **An exception is a line in the migration**, never in the configuration:
   `-- squawk-ignore <rule> -- <reason of at least ten characters>`. The check refuses an
   ignore without its reason and never accepts `squawk-ignore-file`.

### The check

`scripts/check-migrations.sh` looks only at versions above V46 (V1 to V46 and B44 are fixed by
byte-exact digests in `FrozenMigrationBytesTest`). It runs [squawk](https://squawkhq.com) with
`.squawk.toml`, in a transaction as Flyway runs it, or outside one for a migration that has a
`.conf` with `executeInTransaction=false`; it also fails on `CONCURRENTLY` without that
file. CI installs squawk 2.75.0 from its release and checks the SHA-256 before using it;
nothing else is downloaded. `scripts/test-check-migrations.sh` proves that an index without
`CONCURRENTLY`, a dropped column, a renamed column and a constraint without `NOT VALID` are
refused and that a correct migration passes. Locally:

```bash
SQUAWK=/path/to/squawk bash scripts/test-check-migrations.sh
SQUAWK=/path/to/squawk bash scripts/check-migrations.sh
```

## Reading a failed migration

The `migrate` command prints one line and exits with 0, or with 1 on failure:

```text
MIGRATE: MIGRATED
MIGRATE: FAILED stage=migrate version=48 sqlstate=55P03
```

The line never carries a message, a URL, a user name or SQL; the rest is read from the
database and from the Job. `version` and `sqlstate` appear only when known.

| Stage | What failed | Usual next step |
| --- | --- | --- |
| `configuration` | The JVM or the database URL is outside the transport profile. Nothing was opened. | Use the entry point of the image, and set `sslmode=verify-full` and `channelBinding=require` in the `url` of the Secret (see [Configuration](configuration.md)). |
| `connect` | The data source or the connection, before Flyway read anything. | Check the Secret `orderhub-database-migrator`, the network and the server. |
| `validate` | The applied history does not match the files: a changed checksum, a failed earlier migration or a missing file. `version` names the migration. | Never edit an applied migration. Find what changed; do not use `repair` to hide it. |
| `migrate` | A migration raised an error. `version` names it; `sqlstate` is the database error. | Read the SQLSTATE below, fix the migration in a new version, apply the Job again. |

| SQLSTATE | Meaning | What to do |
| --- | --- | --- |
| `08001`, `08006` | The server could not be reached or the connection broke. | Check address, network policy and server state. |
| `28P01` | Wrong password. | Replace the secret; never print it. |
| `28000` | The account may not connect here (`pg_hba`, TLS rules). | Check the server's access rules. |
| `3D000` | The database does not exist. | Check the database name in the URL. |
| `42501` | Permission denied: the owner account lacks a right, or the migration was run as `orderhub_app`. | Run the Job with the owner secret. |
| `42P07`, `42710` | Something already exists. | A previous run was interrupted outside Flyway or the object was made by hand; compare the schema with the migration. |
| `55P03` | A lock was not obtained within `lock_timeout`. | Another session holds a lock. Find it, wait for it, apply the Job again. |
| `57014` | The statement was cancelled by a timeout. | Make the step smaller. |
| `23514`, `23505`, `23503` | A constraint refused existing data, typically at `VALIDATE`. | Fix the rows with a separate, batched step, then validate again. |
| `40P01` | Deadlock. | Apply the Job again once the other work ends. |

On PostgreSQL a failed migration is rolled back, so it leaves no row in `flyway_schema_history`
(except for a migration run outside a transaction).

### The five-minute deadline and `CONCURRENTLY`

The Job stops after five minutes (`activeDeadlineSeconds: 300`), because a migration that
holds locks without limit is worse than one that fails. A large table can need longer: build
the index in a migration of its own and raise the deadline of the Job for that rollout, in the
Job file, as a reviewed change.

If the deadline arrives in the middle of a `CREATE INDEX CONCURRENTLY`, the build is
abandoned and PostgreSQL leaves an **invalid index** with the intended name. Flyway has no row
for that migration, so the Job runs it again; with `IF NOT EXISTS` the second run skips the
name and the invalid index stays unused. Before applying the Job again:

```sql
SELECT indexrelid::regclass FROM pg_index WHERE NOT indisvalid;
DROP INDEX CONCURRENTLY <schema>.<invalid index>;
```

as the owner account, then apply the Job again so the index is recreated.

## Previous version and rollback

The rule N-1: the previous release must **start and report ready** against the schema the new
migrations produced. Ready means that `/livez` and `/readyz` both report `UP` within 90 seconds
of the container starting and the container is still running. CI proves it on every pull
request (`scripts/previous-version.sh verify`, in Platform CI): it builds the newest release tag
(`vMAJOR.MINOR.PATCH`) or, while there is none, the base commit of the pull request; migrates a
disposable database with the current image; and starts the previous image with the credential
that version uses. The base of the first promotion to `main` has no `Dockerfile`, so that pull
request is compared with the version of `pre-release` before the promoted one. A git error, or no
version to compare with, fails the step. So does a release tag that is not in the history of the
head: `main` then has to return to `pre-release`
([ADR-0003](../adr/ADR-0003-branching-versioning-and-release-governance.md)).

Rolling back to the previous application version is therefore possible after any migration
that follows these rules: apply the previous image; do not touch the schema. The new
columns and tables stay and the previous version ignores them.

The **point of no return** is the first migration that breaks N-1: it contracts something the
previous version still uses. From it the previous version cannot be restarted, and a rollback
is a restore of the reviewed backup together with the matching artifact. Such a migration is
announced in the `CHANGELOG` and in the upgrade guide before the release that carries it.
Migrations never contain downgrade SQL. Never use `repair`, `baselineOnMigrate`,
out-of-order execution or manual history edits to conceal drift.

Decision authority: [ADR-0019](../adr/ADR-0019-api-contract-and-production-readiness.md).
