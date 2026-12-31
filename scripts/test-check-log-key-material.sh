#!/usr/bin/env bash
# Self-test of scripts/check-log-key-material.sh (#41).
#
# Why:      the check passes when it finds nothing, so a search that did not run, or whose answer got lost, looks like a
#           clean log.
# Scenario: synthetic logs and key files in a temporary directory, checked with the script that Platform CI runs.
# Covers:   a key near the start of a large log with much output after it, a key on the last line and the second key of
#           the file are found; a log without them passes. A log that is missing, empty or cannot be read, a key file
#           that is missing, empty or has a blank line, and a call without both files are refused.
# Expected: each scenario yields its exit status and message, and no message shows a key or the line that has it.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
failed=0

# Each text stands for one line of a private key, as in the file that the workflow writes.
first=synthetic-text-one
second=synthetic-text-two
printf '%s\n' "$first" "$second" > "${work}/keys"

# events <count>: lines without a key; 20000 of them are far more than a pipe holds.
events() { seq --format 'event %.0f of a synthetic log, as long as a short line of a real one' "$1"; }
{ events 9; echo "loaded ${first} at start"; events 20000; } > "${work}/key-first"
{ events 20000; echo "loaded ${first} at start"; } > "${work}/key-last"
{ events 9; echo "loaded ${second} at start"; events 20000; } > "${work}/second-key"
events 20000 > "${work}/clean"
: > "${work}/empty"
printf '%s\n\n%s\n' "$first" "$second" > "${work}/blank-line"

# expect <description> <exit status> <message or nothing> [argument...]: no output may show a key or the line that has it.
expect() {
  local description="$1" expected="$2" message="$3" status=0
  shift 3
  scripts/check-log-key-material.sh "$@" > "${work}/output" 2>&1 || status=$?
  if [ "$status" -eq "$expected" ] && { [ -z "$message" ] || grep -q -- "$message" "${work}/output"; } \
    && ! grep -q -e "$first" -e "$second" -e 'at start' "${work}/output"; then
    echo "ok   exit ${status}  ${description}"
  else
    failed=$((failed + 1))
    echo "FAIL ${description}: status ${status}, expected ${expected}" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

found="Private-key material appeared"
expect "a key near the start of a large log" 1 "$found" "${work}/key-first" "${work}/keys"
expect "a key on the last line of a large log" 1 "$found" "${work}/key-last" "${work}/keys"
expect "the second key of the file" 1 "$found" "${work}/second-key" "${work}/keys"
expect "a large log without a key" 0 "" "${work}/clean" "${work}/keys"
expect "a log that does not exist" 1 "The log is missing or empty" "${work}/absent" "${work}/keys"
expect "an empty log" 1 "The log is missing or empty" "${work}/empty" "${work}/keys"
expect "a log that grep cannot read" 1 "grep failed" "$work" "${work}/keys"
expect "a key file that does not exist" 1 "The key file is missing or empty" "${work}/clean" "${work}/absent"
expect "an empty key file" 1 "The key file is missing or empty" "${work}/clean" "${work}/empty"
expect "a key file with a blank line" 1 "The key file has a blank line" "${work}/clean" "${work}/blank-line"
expect "a call without the key file" 2 "usage" "${work}/clean"

if [ "$failed" -ne 0 ]; then
  echo "${failed} case(s) failed" >&2
  exit 1
fi
echo "every case behaved as expected"
