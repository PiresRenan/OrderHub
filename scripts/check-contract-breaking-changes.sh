#!/usr/bin/env bash
# Compares the candidate OpenAPI document with the copy committed at the latest release tag and fails on any
# breaking change.
#
# Usage: scripts/check-contract-breaking-changes.sh <candidate-openapi.json>
#
# The latest release is the newest tag vMAJOR.MINOR.PATCH of the repository (scripts/latest-release-tag.sh). Without
# such a tag there is nothing to compare with and the script says so and succeeds. A tag that is not in the history of
# HEAD, a tag without docs/api/openapi.snapshot.json or a missing oasdiff is an error: the check never passes silently.
#
# A candidate with a higher major version than that tag shows its breaking changes and still succeeds.
#
# scripts/contract-severity-levels.txt turns into errors changes that docs/api/compatibility.md forbids in 1.x and that
# oasdiff alone accepts or only warns about, such as removing an operation that is already deprecated. The file takes
# no comments: check-contract-breaking-changes.test.mjs has a case for each rule in it.
#
# A candidate with an allOf, an anyOf or a $ref that has another keyword beside it is refused before anything else, also
# when there is no release yet and for a new major version: oasdiff does not see every break there
# (scripts/refuse-contract-composition.mjs).
#
# The oasdiff program comes from the OASDIFF variable (default: oasdiff on PATH).
set -euo pipefail

candidate="${1:-}"
if [ -z "$candidate" ] || [ ! -f "$candidate" ]; then
  echo "usage: $0 <candidate-openapi.json>" >&2
  exit 2
fi

native() {
  if command -v cygpath > /dev/null 2>&1; then
    cygpath -m "$1"
  else
    printf '%s' "$1"
  fi
}

node "$(native "$(dirname "${BASH_SOURCE[0]}")/refuse-contract-composition.mjs")" "$(native "$candidate")" || exit 1

if ! latest="$(bash "$(dirname "${BASH_SOURCE[0]}")/latest-release-tag.sh")"; then
  echo "The contract cannot be compared with the last release." >&2
  exit 1
fi
if [ -z "$latest" ]; then
  echo "No release tag vMAJOR.MINOR.PATCH exists yet: there is no earlier version to compare the contract with."
  exit 0
fi

oasdiff="${OASDIFF:-oasdiff}"
if ! command -v "$oasdiff" > /dev/null 2>&1; then
  echo "oasdiff was not found ($oasdiff): the contract cannot be compared with $latest." >&2
  exit 1
fi

previous="$(mktemp)"
trap 'rm -f "$previous"' EXIT

if ! git show "$latest:docs/api/openapi.snapshot.json" > "$previous" 2> /dev/null; then
  echo "Tag $latest has no docs/api/openapi.snapshot.json: the contract cannot be compared with it." >&2
  exit 1
fi

# A candidate whose major version is higher than the last release's may break the contract: the breaks are shown and
# do not fail the check (docs/api/compatibility.md).
latest_major="${latest#v}"
latest_major="${latest_major%%.*}"
if ! candidate_version="$(node -e 'const v = JSON.parse(require("fs").readFileSync(process.argv[1], "utf8")).info.version; if (typeof v !== "string") process.exit(1); console.log(v)' "$(native "$candidate")")"; then
  echo "The candidate has no info.version: the contract cannot be compared with $latest." >&2
  exit 1
fi
candidate_major="${candidate_version%%.*}"
if ! [[ "$candidate_major" =~ ^[0-9]+$ ]]; then
  echo "The candidate info.version is not a version number: $candidate_version" >&2
  exit 1
fi

echo "Comparing the contract with the copy committed at $latest."
status=0
"$oasdiff" breaking "$(native "$previous")" "$(native "$candidate")" --fail-on ERR --allow-external-refs=false \
  --severity-levels "$(native "$(dirname "${BASH_SOURCE[0]}")/contract-severity-levels.txt")" || status=$?

# Exit status 1 is "breaking changes found"; any other one means that oasdiff could not compare.
if [ "$status" -gt 1 ]; then
  echo "oasdiff could not compare the contract with $latest (exit status $status)." >&2
  exit 1
fi
if [ "$status" -ne 0 ]; then
  if [ "$candidate_major" -gt "$latest_major" ]; then
    echo "Breaking changes against $latest are allowed: the candidate is version $candidate_version, a new major version." >&2
    exit 0
  fi
  echo "Breaking changes against $latest. A 1.x release only adds to the contract; see docs/api/compatibility.md." >&2
  exit 1
fi

echo "No breaking changes against $latest."
