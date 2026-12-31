#!/bin/sh
# Checks that files hold no private-key material (#41): a saved log, or the folders of the image. Exercised by
# scripts/test-check-key-material.sh.
#
# Why:      finding nothing is the good answer, so a search that did not run must not look like it. Nothing is read from
#           a pipe: there grep --quiet leaves at the first match, the writer dies, and pipefail reports the writer
#           instead of the match.
# Usage:    scripts/check-key-material.sh <key file> <file or folder>...
#           The key file has, on each line, a text that must not be there, such as one line of a private key. The
#           script also runs inside the image, so it is plain sh.
# Expected: exit 0 when everything was searched and has none of the texts. A text that is there, a file or folder that
#           is missing or has no content, a key file that is missing, empty or has a blank line (every line matches it)
#           and a grep that fails all exit 1. No message shows a key or the line that has it.
set -eu

if [ "$#" -lt 2 ]; then
  echo "usage: $0 <key file> <file or folder>..." >&2
  exit 2
fi
keys="$1"
shift

fail() {
  echo "$1" >&2
  exit 1
}

# found <grep argument...>: grep answers 0 for a match and 1 for none; any other answer is no answer.
found() {
  status=0
  grep --quiet "$@" || status=$?
  if [ "$status" -gt 1 ]; then
    fail "grep failed with status ${status}: not everything was searched."
  fi
  return "$status"
}

[ -s "$keys" ] || fail "The key file is missing or empty, so there is nothing to search for: ${keys}"
if found '^[[:space:]]*$' "$keys"; then
  fail "The key file has a blank line, which matches every line: ${keys}"
fi
for path in "$@"; do
  [ -n "$(find -H "$path" -type f -size +0 -print -quit)" ] || fail "Missing or without content, so nothing was searched: ${path}"
done
if found --recursive --fixed-strings --file "$keys" "$@"; then
  fail "Private-key material appeared. The line is not shown here. Searched: $*"
fi
echo "No private-key material in: $*"
