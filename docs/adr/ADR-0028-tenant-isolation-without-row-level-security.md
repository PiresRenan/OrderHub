# ADR-0028 — Tenant isolation without row-level security in 1.0.0

Status: ACCEPTED. The status becomes TESTED only with the qualification evidence of the implementation.

Task: OH-044, [Issue #78](https://github.com/PiresRenan/OrderHub/issues/78).

## Context

Every table that holds Tenant data carries a `tenant_id` column. PostgreSQL can enforce the Tenant at the row
level (`ROW LEVEL SECURITY`, with a policy per table and a session setting that names the Tenant), so that a
statement that forgets the Tenant still returns only rows of the Tenant of the session.
[ADR-0005](ADR-0005-postgresql-persistence-and-transaction-boundaries.md) decided against it for the first
release and noted that a composite foreign key is not a replacement. This record keeps that decision, says what
protects the data instead, and fixes when it is reviewed.

## Decision

Row-level security stays off in 1.0.0. Tenant isolation rests on three things that are all checked by tests:

1. **Composite keys.** A child row points to its parent with `(tenant_id, id)`, so a row of one Tenant cannot
   reference a row of another. The schema tests assert the constraints by name.
2. **A test of the SQL text.** `SqlGuardsTest` reads every SQL text in `src/main/java` with the JDK compiler API and
   the list of tables that have a `tenant_id` column, read from the schema after the migrations. A statement that
   cites such a table must limit it to a Tenant in its predicate, or list `tenant_id` in an `INSERT`. A table added
   by a later migration is covered without changing the test. The few statements that cannot name a Tenant are in a
   list inside the test, each with its class, its table and its reason, and an entry that is no longer needed fails the test.
   The same test allows only `PostgreSqlTenantMembershipRepository` and
   `PostgreSqlTenantMembershipTransitionRepository` to write `users.tenant_memberships`.
3. **The authorization matrix over HTTP.** `NegativeAuthorizationMatrixE2ETest` calls routes with principals that
   do not belong to the Tenant and expects a refusal, so a repository that is correct in isolation but reached with
   the wrong Tenant is still caught.

## Why it waits

- OrderHub runs with one database account for requests and one application. There is no second reader of the data
  whose mistakes a policy would have to contain.
- Platform routines must pass over Tenants on purpose: the retention of expired facts, the first-operator
  bootstrap, the discovery of the Tenants of a user and the redemption of a credential by its digest. With
  row-level security they would run as an account that bypasses the policies, or set a session Tenant they do not
  have. Either choice needs its own design and its own tests.
- Adding it later does not change a table: it adds policies and a session setting. The three protections above
  stay useful after it is added.

## Review

The decision is reviewed by 2027-06-30. It is reviewed earlier when:

- another program starts to read the same database, or
- a Tenant requires isolation at the database level by contract.

## Consequences

- A new statement without a Tenant predicate fails the build instead of reaching review.
- The list of statements without a Tenant is part of the code and is read in review like any other change.
- Isolation is not enforced by the database: an account that bypasses the application is not covered. The test reads text, so it
  does not see a statement or a table name assembled at run time, a second table in a comma-separated `FROM` list, a text that
  starts with a comment or a constant of a library, and it takes `tenant_id =` in a `SET` clause for a predicate. The review of
  the statements of 1.0.0 found none that escapes in one of these ways.
