# ADR-0025 — Production database access and migration execution

Status: ACCEPTED. The status becomes TESTED only with the qualification evidence of the implementation.

Task: OH-034, [Issue #68](https://github.com/PiresRenan/OrderHub/issues/68).

## Context

Until now OrderHub connected to PostgreSQL with a single account that owned the schema and also served every
request. The same account ran the Flyway migrations at application start. A flaw that reaches the SQL layer could
therefore run `ALTER TABLE`, `TRUNCATE` or `UPDATE` on an audit table, and the application held DDL rights for the
whole life of the process.

The production database is a managed PostgreSQL service. The provider-specific step (how the two accounts are
created, how the managed service exposes the schema owner) is written when the provider is chosen. This decision
fixes the model, which is the same on every provider.

## Decision

### 1. Two accounts

- `orderhub_owner` owns the schema and is used only to migrate.
- `orderhub_app` serves requests. It owns nothing and holds only the privileges the code needs.

Both are created once by `infra/postgres/roles.sql` (`LOGIN`, `NOSUPERUSER`, `NOCREATEDB`, `NOCREATEROLE`,
`NOBYPASSRLS`). The file carries no passwords: they arrive as `psql` variables. Flyway never creates accounts.

### 2. A migration Job instead of `spring.flyway.user`

Migrations run in a separate step: a Kubernetes Job with the same image and a `migrate` command, with its own
secret. The alternative, giving the running application a second Flyway credential through `spring.flyway.user`,
keeps the owner credential in the application's memory, environment and configuration for its whole life, which is
exactly what the split is meant to remove. With the Job the application never receives the owner credential, and a
migration that fails stops the rollout before any new instance starts. In the `retained` profile the application
does not migrate. At start it reads the Flyway history and refuses to start while a migration is pending or failed.
Versions newer than its own are accepted: that is the previous version running during a rollout. Development keeps
migrating at start.

### 3. Permissions applied by every migration

`afterMigrate.sql` runs after every migration, in one `DO` block so the permissions change at once and a previous
version that is running does not lose them midway. When `orderhub_app` does not exist it raises a warning and does
nothing else. Otherwise it revokes everything and grants exactly the matrix the code needs, table by table, plus
what the triggers read and write, because triggers run with the privileges of the account that writes.

- Audit tables grant only `INSERT` and `SELECT`.
- `SELECT ... FOR UPDATE/SHARE` requires `UPDATE` on one column; for a table the application only locks, it is
  granted on the primary key column only.
- `LOCK TABLE ... SHARE` or stronger requires a whole-table privilege: `MAINTAIN` on the two role tables.
- `EXECUTE` leaves `PUBLIC` and returns only for the functions the application calls.
- `flyway_schema_history` grants `SELECT` only.

A test compares the catalog with a matrix written in the test, and a new table without a row in the matrix fails it.

`TRUNCATE` on the four audit tables that still accepted it is refused by a `BEFORE TRUNCATE` trigger, which holds
against the owner as well.

### 4. Rule N-1 and the point of no return

During a rollout the previous version runs against the new schema. Every migration must therefore be compatible with
the version before it (N-1): additive, no column or table dropped or renamed while N-1 still uses it, constraints
added `NOT VALID` and validated later, indexes built `CONCURRENTLY`. The point of no return is the first migration
that breaks N-1: from it the previous version cannot be restarted, and rollback is a restore. Such a migration is
announced in the changelog and the upgrade guide.

## Consequences

- A missing privilege shows up only against the application account, so the end-to-end tests connect as
  `orderhub_app`.
- An existing Compose database has no second account; the upgrade guide says how to add it.
- Provider-specific steps are deferred to the provider choice.
