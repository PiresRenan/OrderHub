#!/usr/bin/env bash
# Contract test for scripts/check-branch-policy.sh.
#
# Why:      the branch flow and the pull request title are the first gate of every change; the Dependabot branch
#           exception must never admit a branch created by anyone else.
# Covers:   valid and invalid task branches, Dependabot branches from the right and from another author, main from
#           pre-release and from another branch, main going back into pre-release from a task branch and never from main
#           itself, and valid and invalid titles.
# Expected: each scenario yields exactly the expected exit status; any mismatch fails this test.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
checker=scripts/check-branch-policy.sh
passed=0
failed=0

# scenario <PASS|FAIL> <description> <base> <head> <title> <author>
scenario() {
  local expected="$1" description="$2" status=0 actual
  BASE_BRANCH="$3" HEAD_BRANCH="$4" PR_TITLE="$5" PR_AUTHOR="$6" bash "${checker}" > /dev/null 2>&1 || status=$?
  if [[ "${status}" -eq 0 ]]; then actual=PASS; else actual=FAIL; fi
  if [[ "${actual}" == "${expected}" ]]; then
    passed=$((passed + 1))
    echo "ok   ${expected}  ${description}"
  else
    failed=$((failed + 1))
    echo "FAIL expected ${expected}, got ${actual} (${status}): ${description}" >&2
  fi
}

title='feat(orders): add order idempotency'
scenario PASS "a valid task branch" pre-release feat/OH-12-add-thing "${title}" someone
scenario FAIL "a branch without the task number" pre-release feat/add-thing "${title}" someone
scenario FAIL "an unknown branch type" pre-release wip/OH-12-add-thing "${title}" someone
scenario FAIL "uppercase in the description" pre-release feat/OH-12-Add-Thing "${title}" someone
scenario PASS "a Maven update from Dependabot" pre-release dependabot/maven/spring-boot-4.2.1 'build(deps): bump the maven group' 'dependabot[bot]'
scenario PASS "a Docker update from Dependabot" pre-release dependabot/docker/eclipse-temurin-25 'build(deps): bump the docker group' 'dependabot[bot]'
scenario PASS "an Actions update from Dependabot" pre-release dependabot/github_actions/actions-1 'build(deps): bump the github-actions group' 'dependabot[bot]'
scenario FAIL "a Dependabot branch from another author" pre-release dependabot/maven/spring-boot-4.2.1 'build(deps): bump the maven group' someone
scenario FAIL "a Dependabot branch from an author named like the bot" pre-release dependabot/maven/x 'build(deps): bump' 'dependabot'
scenario FAIL "a Dependabot branch with an unknown ecosystem" pre-release dependabot/npm/x 'build(deps): bump' 'dependabot[bot]'
scenario FAIL "a Dependabot branch with no author" pre-release dependabot/maven/x 'build(deps): bump' ''
scenario FAIL "a Dependabot branch into main" main dependabot/maven/x 'build(deps): bump' 'dependabot[bot]'
scenario PASS "main from pre-release" main pre-release "${title}" someone
scenario FAIL "main from another branch" main feat/OH-12-add-thing "${title}" someone
scenario FAIL "main itself into pre-release" pre-release main 'chore(release): bring main back' someone
scenario PASS "a task branch that brings main back" pre-release chore/OH-22-sync-main 'chore(release): bring main back' someone
scenario PASS "a valid title with a breaking mark" pre-release fix/OH-3-x 'fix(api)!: drop a field' someone
scenario FAIL "a title without a type" pre-release feat/OH-12-add-thing 'add order idempotency' someone
scenario FAIL "a title without a space after the colon" pre-release feat/OH-12-add-thing 'feat:add' someone

echo "branch policy contract: ${passed} passed, ${failed} failed"
[[ "${failed}" -eq 0 ]]
