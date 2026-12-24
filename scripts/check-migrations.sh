#!/usr/bin/env bash
# Migration rules for every versioned migration above V46 (#68).
#
# Why:      a migration runs as its own Job against a database that the previous application version is still using,
#           so it must not lock, rewrite or break that version (docs/operations/migrations.md, "Online migrations").
# Checks:   1. squawk (pinned in CI by version and SHA-256) with the configuration in .squawk.toml, in a transaction
#              as Flyway runs it, or outside one for a migration that has a .conf with executeInTransaction=false;
#           2. a squawk-ignore line must give its reason on the same line: "-- squawk-ignore <rule> -- <reason>";
#              squawk-ignore-file is never accepted;
#           3. CONCURRENTLY is accepted only with that .conf, because Flyway would run it inside a transaction.
# Usage:    scripts/check-migrations.sh [migration directory]
# Settings: SQUAWK (program, default "squawk"), SQUAWK_CONFIG (default .squawk.toml). The rules apply to versions
#           above 46 only; V1 to V46 and B44 are frozen by bytes (FrozenMigrationBytesTest).
# Expected: exit 0 when every checked migration passes; otherwise 1 with one line per problem. A missing program, a
#           missing directory or no migration to check also fails, so a mistake in the setup never passes quietly.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
directory="${1:-src/main/resources/db/migration}"
squawk="${SQUAWK:-squawk}"
config="${SQUAWK_CONFIG:-.squawk.toml}"
frozen_through=46
failed=0

problem() {
  failed=$((failed + 1))
  echo "FAIL $1: $2" >&2
}

command -v "$squawk" > /dev/null || { echo "FAIL squawk is not installed: $squawk" >&2; exit 1; }
[ -d "$directory" ] || { echo "FAIL not a directory: $directory" >&2; exit 1; }
[ -f "$config" ] || { echo "FAIL missing configuration: $config" >&2; exit 1; }

checked=0
for file in "$directory"/V*__*.sql; do
  [ -e "$file" ] || continue
  name="$(basename "$file")"
  version="${name#V}"
  version="${version%%__*}"
  case "$version" in
    '' | *[!0-9]*) problem "$name" "the version is not a whole number"; continue ;;
  esac
  if [ "$((10#$version))" -le "$frozen_through" ]; then
    continue
  fi
  checked=$((checked + 1))

  # 2. Every ignore carries its reason.
  while IFS= read -r line; do
    if ! grep -Eq 'squawk-ignore[[:space:]]+[a-z0-9, -]+[[:space:]]--[[:space:]]+[^[:space:]].{9,}' <<< "$line"; then
      problem "$name" "squawk-ignore needs the form '-- squawk-ignore <rule> -- <reason of at least 10 characters>': ${line}"
    fi
  done < <(grep -n 'squawk-ignore' "$file" || true)

  # 3. CONCURRENTLY needs a migration that Flyway runs outside a transaction.
  transaction=--assume-in-transaction
  if grep -qi 'concurrently' "$file"; then
    transaction=--no-assume-in-transaction
    if [ ! -f "${file}.conf" ] \
      || ! grep -Eq '^[[:space:]]*executeInTransaction[[:space:]]*=[[:space:]]*false[[:space:]]*$' "${file}.conf"; then
      problem "$name" "CONCURRENTLY needs ${name}.conf with executeInTransaction=false"
    fi
  fi

  # 1. The linter.
  if ! "$squawk" --config "$config" "$transaction" --reporter gcc "$file" >&2; then
    problem "$name" "squawk reported problems or failed"
  fi
done

if [ "$checked" -eq 0 ]; then
  echo "FAIL no migration above V${frozen_through} found in ${directory}" >&2
  exit 1
fi
if [ "$failed" -ne 0 ]; then
  echo "${failed} problem(s) in ${checked} checked migration(s)" >&2
  exit 1
fi
echo "ok   ${checked} migration(s) above V${frozen_through} passed"
