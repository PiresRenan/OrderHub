#!/usr/bin/env bash
# Prints the newest release tag, the published version that the release gates compare with (#41). Used by
# scripts/check-contract-breaking-changes.sh and scripts/previous-version.sh, and exercised by their tests.
#
# Why:      a gate that does not see the published version has nothing to compare with and passes. So a release that is
#           there and cannot be compared with is an error, never "no release".
# Usage:    scripts/latest-release-tag.sh, in the repository it reads (or with GIT_DIR)
# Covers:   a release is a tag vMAJOR.MINOR.PATCH and nothing else: v1.0.0-rc.1 is not one. The newest release of the
#           whole repository must be in the history of HEAD: after a release, main goes back into pre-release through a
#           merge commit (ADR-0003, "Returning main to pre-release").
# Expected: exit 0 with the tag, or with no output while the repository has no release. A release outside the history of
#           HEAD, a shallow clone or a git failure exits 1 with a message.
set -euo pipefail

fail() {
  echo "$1" >&2
  exit 1
}

shallow="$(git rev-parse --is-shallow-repository)" || fail "git failed to read the repository."
if [ "$shallow" = "true" ]; then
  fail "This is a shallow clone: the history and the release tags are not all present. Fetch the full history and the tags."
fi
git rev-parse --verify --quiet "HEAD^{commit}" > /dev/null || fail "git failed to find the commit of HEAD."

# Read before the loop so that a git failure stops the script instead of reading as "no release".
tags="$(git for-each-ref --sort=-version:refname --format='%(refname:strip=2)' refs/tags)" \
  || fail "git failed to list the tags."
latest=""
while IFS= read -r tag; do
  if [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
    latest="$tag"
    break
  fi
done <<< "$tags"
if [ -z "$latest" ]; then
  exit 0
fi

# Exit status 1 is "not in the history"; any other one means that git could not look.
status=0
git merge-base --is-ancestor "refs/tags/${latest}^{commit}" HEAD || status=$?
case "$status" in
  0) echo "$latest" ;;
  1) fail "Release ${latest} is not in the history of HEAD, so this commit cannot be compared with the published version. Bring main back into pre-release with a merge commit, never a squash (ADR-0003), and then update this branch." ;;
  *) fail "git failed to look for ${latest} in the history of HEAD." ;;
esac
