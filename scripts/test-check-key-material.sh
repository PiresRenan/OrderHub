#!/usr/bin/env bash
# Self-test of scripts/check-key-material.sh (#41).
#
# Why:      the check passes when it finds nothing, so a search that did not run, or whose answer got lost, looks like
#           clean files.
# Scenario: synthetic logs, folders and key files in a temporary directory, checked with the script that Platform CI
#           runs on the logs of the pods and inside the image.
# Covers:   a key near the start of a large log with much output after it, on the last line, or in a file deep in one of
#           two folders, and the second key of the file, are found; a log and folders without them pass. A path that is
#           missing or has no content, a grep that fails, a key file that is missing, empty or has a blank line, and a
#           call without a path are refused.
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

# The two folders of the image. The planted file is binary, as a class or an archive is.
mkdir -p "${work}/application/lib/deep" "${work}/etc" "${work}/no-files/empty"
echo "a file" | tee "${work}/application/file" > "${work}/etc/file"
cp -R "${work}/application" "${work}/planted"
printf 'binary\0loaded %s at start\0' "$second" > "${work}/planted/lib/deep/file"

# A grep that cannot read one file, for any account that runs this test.
mkdir "${work}/broken"
printf '%s\n' '#!/bin/sh' 'case "$*" in *--recursive*) echo "grep: a file: Permission denied" >&2; exit 2 ;; *) exit 1 ;; esac' > "${work}/broken/grep"
chmod +x "${work}/broken/grep"

# expect <description> <exit status> <message or nothing> [argument...]: no output may show a key or the line that has it.
expect() {
  local description="$1" expected="$2" message="$3" status=0
  shift 3
  PATH="${path_of_script:-$PATH}" scripts/check-key-material.sh "$@" > "${work}/output" 2>&1 || status=$?
  if [ "$status" -eq "$expected" ] && { [ -z "$message" ] || grep -q -- "$message" "${work}/output"; } \
    && ! grep -q -e "$first" -e "$second" -e 'at start' "${work}/output"; then
    echo "ok   exit ${status}  ${description}"
  else
    failed=$((failed + 1))
    echo "FAIL ${description}: status ${status}, expected ${expected}" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

keys="${work}/keys"
found="Private-key material appeared"
nothing="nothing was searched"
expect "a key near the start of a large log" 1 "$found" "$keys" "${work}/key-first"
expect "a key on the last line of a large log" 1 "$found" "$keys" "${work}/key-last"
expect "the second key of the file" 1 "$found" "$keys" "${work}/second-key"
expect "a large log without a key" 0 "" "$keys" "${work}/clean"
expect "the second key, deep in the first of two folders" 1 "$found" "$keys" "${work}/planted" "${work}/etc"
expect "the same key in the second folder" 1 "$found" "$keys" "${work}/etc" "${work}/planted"
expect "two folders without a key" 0 "" "$keys" "${work}/application" "${work}/etc"
expect "a path that does not exist" 1 "$nothing" "$keys" "${work}/etc" "${work}/absent"
expect "an empty log" 1 "$nothing" "$keys" "${work}/empty"
expect "a folder without a file" 1 "$nothing" "$keys" "${work}/no-files"
path_of_script="${work}/broken:${PATH}" expect "a file that grep cannot read" 1 "grep failed" "$keys" "${work}/etc"
expect "a key file that does not exist" 1 "The key file is missing or empty" "${work}/absent" "${work}/clean"
expect "an empty key file" 1 "The key file is missing or empty" "${work}/empty" "${work}/clean"
expect "a key file with a blank line" 1 "The key file has a blank line" "${work}/blank-line" "${work}/clean"
expect "a call without a path" 2 "usage" "$keys"

if [ "$failed" -ne 0 ]; then
  echo "${failed} case(s) failed" >&2
  exit 1
fi
echo "every case behaved as expected"
