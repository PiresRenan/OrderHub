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
# The oasdiff program comes from the OASDIFF variable (default: oasdiff on PATH).
set -euo pipefail

candidate="${1:-}"
if [ -z "$candidate" ] || [ ! -f "$candidate" ]; then
  echo "usage: $0 <candidate-openapi.json>" >&2
  exit 2
fi

latest=""
while IFS= read -r tag; do
  if [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    latest="$tag"
    break
  fi
done < <(git tag --merged HEAD --sort=-version:refname)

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

echo "Comparing the contract with the copy committed at $latest."
status=0
"$oasdiff" breaking "$(native "$previous")" "$(native "$candidate")" --fail-on ERR --allow-external-refs=false || status=$?

if [ "$status" -ne 0 ]; then
  echo "Breaking changes against $latest (oasdiff exit status $status). A 1.x release only adds to the contract; see docs/api/compatibility.md." >&2
  exit 1
fi

echo "No breaking changes against $latest."
