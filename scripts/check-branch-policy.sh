#!/usr/bin/env bash
# Validates the branch flow and the pull request title of a pull request.
#
# Inputs (environment): BASE_BRANCH, HEAD_BRANCH, PR_TITLE and PR_AUTHOR (the login that opened the pull request).
# Exercised by scripts/test-branch-policy.sh.
#
# - main accepts pull requests only from pre-release.
# - pre-release accepts task branches <type>/OH-<number>-<description>, and also dependabot/<ecosystem>/... branches,
#   but only when the pull request author is dependabot[bot].
# - The title follows the Conventional Commit format.
set -euo pipefail

base="${BASE_BRANCH:?BASE_BRANCH is required}"
head="${HEAD_BRANCH:?HEAD_BRANCH is required}"
title="${PR_TITLE:-}"
author="${PR_AUTHOR:-}"

readonly TASK_PATTERN='^(feat|fix|sec|perf|refactor|test|docs|chore|build|ci|hotfix|integration|release)/OH-[0-9]+-[a-z0-9][a-z0-9-]*$'
readonly DEPENDABOT_PATTERN='^dependabot/(maven|docker|github_actions)/.+$'
readonly DEPENDABOT_AUTHOR='dependabot[bot]'
readonly TITLE_PATTERN='^(feat|fix|sec|perf|refactor|test|docs|chore|build|ci|revert)(\([a-z0-9._/-]+\))?!?:[[:space:]].+'

if [[ "${base}" == "main" ]]; then
  if [[ "${head}" != "pre-release" ]]; then
    echo "::error::main accepts pull requests only from pre-release."
    exit 1
  fi
fi

if [[ "${base}" == "pre-release" ]]; then
  if [[ "${head}" =~ ${DEPENDABOT_PATTERN} ]]; then
    if [[ "${author}" != "${DEPENDABOT_AUTHOR}" ]]; then
      echo "::error::Branch ${head} is reserved for ${DEPENDABOT_AUTHOR}."
      exit 1
    fi
  elif [[ ! "${head}" =~ ${TASK_PATTERN} ]]; then
    echo "::error::Invalid task branch: ${head}"
    echo "Expected: <type>/OH-<number>-<description>"
    exit 1
  fi
fi

if [[ ! "${title}" =~ ${TITLE_PATTERN} ]]; then
  echo "::error::Pull request title does not follow Conventional Commit format."
  echo "Example: feat(orders): add order idempotency"
  exit 1
fi
