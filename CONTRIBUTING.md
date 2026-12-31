# Contributing to OrderHub

> OrderHub is proprietary. Except for the security research that the [LICENSE](LICENSE) permits, running or changing it
> needs prior written permission.

## Branch model

Permanent branches:

- `main` — validated release branch.
- `pre-release` — integration and release-candidate branch.

No task branch may target `main`.

The only valid source branch for a pull request targeting `main` is
`pre-release`.

## Task branch naming

Use:

`<type>/OH-<number>-<description>`

Allowed types:

- `feat`
- `fix`
- `sec`
- `perf`
- `refactor`
- `test`
- `docs`
- `chore`
- `build`
- `ci`
- `hotfix`
- `integration`
- `release`

Examples:

`feat/OH-021-postgres-order-persistence`

`sec/OH-034-tenant-isolation`

`test/OH-041-order-deadlock-reproduction`

## Starting work

Always start from the latest integration state:

```bash
git switch pre-release
git pull --ff-only origin pre-release
git switch -c feat/OH-000-example
```

## Keeping task branches current

For a private short-lived task branch:

```bash
git fetch origin
git rebase origin/pre-release
```

If the branch was already published:

```bash
git push --force-with-lease
```

Never use unrestricted `--force`.

For a shared `integration/*` branch:

```bash
git fetch origin
git merge origin/pre-release
```

Do not rewrite shared integration history.

## Commit convention

Use:

`<type>(<scope>): <description>`

Examples:

- `feat(orders): persist orders in PostgreSQL`
- `fix(api): reject missing tenant header`
- `sec(auth): validate tenant claim`
- `perf(database): add customer order index`

Breaking change:

`feat(api)!: redesign order creation contract`

with a footer:

`BREAKING CHANGE: ...`

## Pull requests

Every PR must explain:

- Task
- Date
- Context / problem
- Root cause, when applicable
- Solution
- Implementation details
- Architecture impact
- API / contract impact
- Database / migration impact
- Security impact
- LGPD / privacy impact
- Observability impact
- Performance impact
- Tests added or changed
- Exact verification commands
- Known risks
- Rollback strategy

Task branches use squash merge into `pre-release`. The only exception is the
branch that returns `main` to `pre-release`, which uses a merge commit.

`pre-release` uses a merge commit when promoted to `main`.

### Returning main to pre-release

The maintainer does this before the first promotion and after every release
([ADR-0003](docs/adr/ADR-0003-branching-versioning-and-release-governance.md)).
Without it, `main` does not accept the promotion, and after a release the checks
refuse every pull request to `pre-release`.

```bash
git fetch origin
git switch --no-track -c chore/OH-000-sync-main origin/pre-release
git merge origin/main
git diff --exit-code origin/pre-release
```

The last command must print nothing, because this merge brings history and no
file. If it prints something, `main` has a change that did not come from
`pre-release`: stop and find out why.

Do not rebase this branch, and merge its pull request with **Create a merge
commit**. A rebase or a squash leaves the history of `main` out.

## Engineering documentation

Every manually authored production method must contain useful Javadoc
describing responsibility, relevant operation and expected behavior.

Comments must document intent, risk or contract rather than translating
self-explanatory syntax.

Tests must document:

- Why
- Covers
- Prevents

## Privacy and LGPD

Only data required by the current business purpose should enter contracts or
persistence.

Do not log by default:

- authentication credentials;
- authorization tokens;
- full request/response bodies;
- personal identifiers without operational need;
- sensitive personal data;
- rejected private input.

Do not expose internal exceptions, SQL, stack traces or rejected private data
through API responses.

Automated tests must use synthetic identities and synthetic personal data.

Any newly introduced personal-data field requires a review of purpose,
necessity, retention and access.

## Verification

Before opening a pull request:

```bash
./mvnw clean verify
git diff --check
```

On Windows:

```powershell
.\mvnw.cmd clean verify
git diff --check
```

No PR may be considered ready while tests, architecture verification or
repository hygiene checks are failing.

## Versioning

OrderHub uses Semantic Versioning.

Before the public production contract becomes stable, development remains
below `1.0.0`.

Stable versions are tagged only from `main` as:

`vMAJOR.MINOR.PATCH`