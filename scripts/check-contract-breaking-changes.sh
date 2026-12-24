#!/usr/bin/env bash
# Compares the candidate OpenAPI document with the copy committed at the latest release tag and fails on any
# breaking change.
#
# Usage: scripts/check-contract-breaking-changes.sh <candidate-openapi.json>
#
# The latest release is the highest tag vMAJOR.MINOR.PATCH reachable from HEAD. Without such a tag there is
# nothing to compare with and the script says so and succeeds. With a tag, a missing
# docs/api/openapi.snapshot.json at that tag or a missing oasdiff is an error: the check never passes silently.
#
# A candidate with a higher major version than that tag shows its breaking changes and still succeeds.
#
# The oasdiff program comes from the OASDIFF variable (default: oasdiff on PATH).
set -euo pipefail

candidate="${1:-}"
if [ -z "$candidate" ] || [ ! -f "$candidate" ]; then
  echo "usage: $0 <candidate-openapi.json>" >&2
  exit 2
fi

if ! shallow="$(git rev-parse --is-shallow-repository)"; then
  echo "git could not read the repository: the contract cannot be compared with the last release." >&2
  exit 1
fi
if [ "$shallow" = "true" ]; then
  echo "This is a shallow clone: the release tags are not all present, so the contract cannot be compared. Fetch the full history and the tags." >&2
  exit 1
fi

# Read before the loop so that a git failure stops the script instead of reading as "no tag".
tags="$(git tag --merged HEAD --sort=-version:refname)"
latest=""
while IFS= read -r tag; do
  if [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    latest="$tag"
    break
  fi
done <<< "$tags"

if [ -z "$latest" ]; then
  echo "No release tag vMAJOR.MINOR.PATCH is reachable from HEAD yet: there is no earlier version to compare the contract with."
  exit 0
fi

oasdiff="${OASDIFF:-oasdiff}"
if ! command -v "$oasdiff" > /dev/null 2>&1; then
  echo "oasdiff was not found ($oasdiff): the contract cannot be compared with $latest." >&2
  exit 1
fi

native() {
  if command -v cygpath > /dev/null 2>&1; then
    cygpath -m "$1"
  else
    printf '%s' "$1"
  fi
}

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
"$oasdiff" breaking "$(native "$previous")" "$(native "$candidate")" --fail-on ERR --allow-external-refs=false || status=$?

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
