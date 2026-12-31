#!/usr/bin/env bash
# Checks that a saved log holds no private-key material (#41). Exercised by scripts/test-check-log-key-material.sh.
#
# Why:      finding nothing is the good answer, so a search that did not run must not look like it. The log is a file:
#           on a pipe, grep --quiet leaves at the first match, the writer dies, and pipefail reports the writer
#           instead of the match.
# Usage:    scripts/check-log-key-material.sh <log file> <key file>
#           The key file has, on each line, a text that must not be in the log, such as one line of a private key.
# Expected: exit 0 when the whole log was searched and has none of the texts. A text that is there, a log or a key file
#           that is missing or empty, a blank line in the key file (every log line matches it) and a grep that fails all
#           exit 1. No message shows a key or a line of the log.
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <log file> <key file>" >&2
  exit 2
fi
log="$1"
keys="$2"

fail() {
  echo "$1" >&2
  exit 1
}

# found <grep argument...>: grep answers 0 for a match and 1 for none; any other answer is no answer.
found() {
  local status=0
  grep --quiet "$@" || status=$?
  if [ "$status" -gt 1 ]; then
    fail "grep failed with status ${status}: the log was not searched."
  fi
  return "$status"
}

[ -s "$log" ] || fail "The log is missing or empty, so nothing was searched: ${log}"
[ -s "$keys" ] || fail "The key file is missing or empty, so there is nothing to search for: ${keys}"
if found '^[[:space:]]*$' "$keys"; then
  fail "The key file has a blank line, which matches every line of a log: ${keys}"
fi
if found --fixed-strings --file "$keys" "$log"; then
  fail "Private-key material appeared in the log. The line is not shown here: ${log}"
fi
echo "No private-key material in the $(wc -l < "$log") lines of ${log}."
