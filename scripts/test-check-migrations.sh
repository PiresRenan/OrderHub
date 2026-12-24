#!/usr/bin/env bash
# Self-test of scripts/check-migrations.sh.
#
# Why:      the migration rules are only worth what the checker refuses, so each refusal is proved on its own.
# Scenario: small migration directories written to a temporary directory, each with one migration above V46.
# Covers:   an index without CONCURRENTLY, a dropped column, a renamed column, a constraint without NOT VALID, an
#           ignore without its reason, squawk-ignore-file, CONCURRENTLY without or with a wrong .conf, an empty
#           directory and a missing program are refused; a correct migration, an ignore with its reason and a
#           CONCURRENTLY index with the right .conf pass; migrations up to V46 are not looked at.
# Expected: every refusal exits non-zero and names the migration; every correct case exits zero.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
failed=0

# Writes migration <name> with the given body into a fresh directory and prints the directory.
case_directory() {
  local directory
  directory="$(mktemp -d "${work}/case.XXXXXX")"
  printf '%s\n' "$2" > "${directory}/$1"
  echo "$directory"
}

# expect_refused <description> <expected fragment> <directory>
expect_refused() {
  local status=0
  scripts/check-migrations.sh "$3" > "${work}/output" 2>&1 || status=$?
  if [ "$status" -ne 0 ] && grep -q -- "$2" "${work}/output"; then
    echo "ok   refused  $1"
  else
    failed=$((failed + 1))
    echo "FAIL $1: status ${status}" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

# expect_accepted <description> <directory>
expect_accepted() {
  local status=0
  scripts/check-migrations.sh "$2" > "${work}/output" 2>&1 || status=$?
  if [ "$status" -eq 0 ]; then
    echo "ok   accepted $1"
  else
    failed=$((failed + 1))
    echo "FAIL $1: status ${status}" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

header="SET LOCAL lock_timeout = '5s';"

expect_refused "an index without CONCURRENTLY" "V100__index.sql" \
  "$(case_directory V100__index.sql "${header}
CREATE INDEX IF NOT EXISTS probe_index ON public.probe (name);")"
expect_refused "a dropped column" "V101__drop.sql" \
  "$(case_directory V101__drop.sql "${header}
ALTER TABLE public.probe DROP COLUMN name;")"
expect_refused "a column with a new name" "V102__rename.sql" \
  "$(case_directory V102__rename.sql "${header}
ALTER TABLE public.probe RENAME COLUMN name TO label;")"
expect_refused "a constraint without NOT VALID" "V103__constraint.sql" \
  "$(case_directory V103__constraint.sql "${header}
ALTER TABLE public.probe ADD CONSTRAINT probe_name_check CHECK (name <> '');")"
expect_refused "an ignore without its reason" "V104__ignore.sql" \
  "$(case_directory V104__ignore.sql "${header}
-- squawk-ignore ban-drop-column
ALTER TABLE public.probe DROP COLUMN name;")"
expect_refused "an ignore with a reason that is too short" "V105__short.sql" \
  "$(case_directory V105__short.sql "${header}
-- squawk-ignore ban-drop-column -- ok
ALTER TABLE public.probe DROP COLUMN name;")"
expect_refused "an ignore for the whole file" "V106__file.sql" \
  "$(case_directory V106__file.sql "-- squawk-ignore-file ban-drop-column -- the column is unused since release 1
${header}
ALTER TABLE public.probe DROP COLUMN name;")"

concurrent="${header}
CREATE INDEX CONCURRENTLY IF NOT EXISTS probe_index ON public.probe (name);"
expect_refused "CONCURRENTLY without a .conf" "needs V107__concurrent.sql.conf" \
  "$(case_directory V107__concurrent.sql "${concurrent}")"
directory="$(case_directory V108__concurrent.sql "${concurrent}")"
printf 'executeInTransaction=true\n' > "${directory}/V108__concurrent.sql.conf"
expect_refused "CONCURRENTLY with a .conf that keeps the transaction" "needs V108__concurrent.sql.conf" "$directory"

expect_refused "no migration above V46" "no migration above V46" \
  "$(case_directory V46__old.sql "ALTER TABLE public.probe DROP COLUMN name;")"
expect_refused "a directory that does not exist" "not a directory" "${work}/missing"
status=0
SQUAWK="${work}/no-such-squawk" scripts/check-migrations.sh "$(case_directory V109__fine.sql "${header}
ALTER TABLE public.probe ADD COLUMN IF NOT EXISTS label text;")" > "${work}/output" 2>&1 || status=$?
if [ "$status" -ne 0 ] && grep -q 'squawk is not installed' "${work}/output"; then
  echo "ok   refused  a missing squawk program"
else
  failed=$((failed + 1))
  echo "FAIL a missing squawk program: status ${status}" >&2
fi

expect_accepted "a new nullable column" \
  "$(case_directory V110__column.sql "${header}
ALTER TABLE public.probe ADD COLUMN IF NOT EXISTS label text;")"
expect_accepted "a constraint added NOT VALID" \
  "$(case_directory V111__constraint.sql "${header}
ALTER TABLE public.probe ADD CONSTRAINT probe_name_check CHECK (name <> '') NOT VALID;")"
expect_accepted "an ignore with its reason" \
  "$(case_directory V112__ignore.sql "${header}
-- squawk-ignore ban-drop-column -- the column has been unused since the previous release
ALTER TABLE public.probe DROP COLUMN name;")"
directory="$(case_directory V113__concurrent.sql "${concurrent}")"
printf 'executeInTransaction=false\n' > "${directory}/V113__concurrent.sql.conf"
expect_accepted "CONCURRENTLY with its .conf" "$directory"
directory="$(case_directory V46__old.sql "ALTER TABLE public.probe DROP COLUMN name;")"
printf '%s\nALTER TABLE public.probe ADD COLUMN IF NOT EXISTS label text;\n' "${header}" > "${directory}/V114__fine.sql"
expect_accepted "a frozen migration is not looked at" "$directory"

if [ "$failed" -ne 0 ]; then
  echo "${failed} case(s) failed" >&2
  exit 1
fi
echo "every case behaved as expected"
