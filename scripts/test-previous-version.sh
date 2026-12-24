#!/usr/bin/env bash
# Self-test of the version selection of scripts/previous-version.sh (#68).
#
# Why:      the previous-version check is only worth what it compares against, so the choice of that version must
#           fail loudly: a git error or a missing base must never turn into "nothing to compare, pass".
# Scenario: small git repositories in a temporary directory, selected through GIT_DIR.
# Covers:   the newest v* tag wins; without tags the pull request base commit is used; without tags and without a
#           base, with an all-zero base, with a base that is not a commit, and with a git that cannot read the
#           repository, the selection is refused.
# Expected: the accepted cases print one commit SHA, the refused ones exit non-zero with a message.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
failed=0

export GIT_AUTHOR_NAME=test GIT_AUTHOR_EMAIL=test@example.invalid GIT_COMMITTER_NAME=test GIT_COMMITTER_EMAIL=test@example.invalid
repository="${work}/repository"
git init --quiet "$repository"
commit() { git -C "$repository" commit --quiet --allow-empty --message "$1"; git -C "$repository" rev-parse HEAD; }
base_sha="$(commit one)"
second_sha="$(commit two)"
third_sha="$(commit three)"

# select <environment assignments...> prints the output and sets status
select_ref() {
  status=0
  env GIT_DIR="${repository}/.git" "$@" scripts/previous-version.sh ref > "${work}/output" 2>&1 || status=$?
}

expect_ref() {
  local description="$1" expected="$2"
  shift 2
  select_ref "$@"
  if [ "$status" -eq 0 ] && [ "$(cat "${work}/output")" = "$expected" ]; then
    echo "ok   selected ${description}"
  else
    failed=$((failed + 1))
    echo "FAIL ${description}: status ${status}" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

expect_refused() {
  local description="$1" fragment="$2"
  shift 2
  select_ref "$@"
  if [ "$status" -ne 0 ] && grep -q -- "$fragment" "${work}/output"; then
    echo "ok   refused  ${description}"
  else
    failed=$((failed + 1))
    echo "FAIL ${description}: status ${status}" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

expect_refused "no tag and no base commit" "no v\* tag and no base commit" PREVIOUS_BASE_SHA=
expect_ref "the base commit when there is no tag" "$base_sha" PREVIOUS_BASE_SHA="$base_sha"
expect_refused "an all-zero base commit" "no v\* tag and no base commit" PREVIOUS_BASE_SHA=0000000000000000000000000000000000000000
expect_refused "a base that is not a commit" "not a commit" PREVIOUS_BASE_SHA=1111111111111111111111111111111111111111

git -C "$repository" tag v1.2.0 "$base_sha"
git -C "$repository" tag v1.10.0 "$second_sha"
git -C "$repository" tag not-a-release "$third_sha"
expect_ref "the newest v tag, in version order, over the base commit" "$second_sha" PREVIOUS_BASE_SHA="$base_sha"

expect_refused "a git that cannot read the repository" "git failed" GIT_DIR="${work}/missing"

if [ "$failed" -ne 0 ]; then
  echo "${failed} case(s) failed" >&2
  exit 1
fi
echo "every case behaved as expected"
