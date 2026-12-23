#!/usr/bin/env bash
# Contract test for scripts/extract-image-jdk.sh and the Ubuntu archive date of the Dockerfile.
#
# Why:      the CI JDK must come from the image's build stage, so a base without a digest, a Dockerfile without a
#           build stage, or a stage without the Ubuntu archive date must never be accepted silently.
# Scenario: small Dockerfiles written to a temporary directory; no Docker daemon is needed because every case is
#           refused before the image is used.
# Covers:   base without @sha256; no stage named build; build stage using apt without --snapshot; the repository
#           Dockerfile passes the static checks.
# Expected: each refusal exits non-zero with its message, and the repository Dockerfile has a digest and a snapshot
#           on every apt-get update.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
failed=0

# expect_refused <description> <expected message fragment> <Dockerfile path>
expect_refused() {
  local description="$1" fragment="$2" file="$3" status=0
  DOCKERFILE="$file" scripts/extract-image-jdk.sh "${work}/jdk.tar.gz" > "${work}/output" 2>&1 || status=$?
  if [ "$status" -ne 0 ] && grep -q -- "$fragment" "${work}/output"; then
    echo "ok   refused  ${description}"
  else
    failed=$((failed + 1))
    echo "FAIL ${description}: status ${status}" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

printf 'FROM eclipse-temurin:25-jdk AS build\nRUN true\n' > "${work}/no-digest"
printf 'FROM eclipse-temurin:25-jdk@sha256:%064d AS runtime\n' 0 > "${work}/no-build-stage"
expect_refused "base without digest" "pinned by digest" "${work}/no-digest"
expect_refused "no build stage" "No stage named build" "${work}/no-build-stage"

# The repository Dockerfile: every apt-get update names the archive date.
if grep -nE 'apt-get[^|&]* update' Dockerfile | grep -v -- '--snapshot "\${UBUNTU_SNAPSHOT}"' > "${work}/output"; then
  failed=$((failed + 1))
  echo "FAIL apt-get update without --snapshot in Dockerfile" >&2
  sed 's/^/     /' "${work}/output" >&2
else
  echo "ok   Dockerfile: every apt-get update uses the archive date"
fi
if grep -c 'apt-get --snapshot "${UBUNTU_SNAPSHOT}" update' Dockerfile | grep -qx 2; then
  echo "ok   Dockerfile: both stages update from the archive date"
else
  failed=$((failed + 1))
  echo "FAIL Dockerfile: expected the archive date in both stages" >&2
fi

# A Dockerfile whose build stage lacks the archive date is refused by the same static check.
sed 's/ --snapshot "\${UBUNTU_SNAPSHOT}" update/ update/' Dockerfile > "${work}/Dockerfile.nosnapshot"
if grep -nE 'apt-get[^|&]* update' "${work}/Dockerfile.nosnapshot" | grep -v -- '--snapshot "\${UBUNTU_SNAPSHOT}"' > /dev/null; then
  echo "ok   refused  Dockerfile without the archive date"
else
  failed=$((failed + 1))
  echo "FAIL a Dockerfile without the archive date was accepted" >&2
fi

if [ "$failed" -ne 0 ]; then
  echo "${failed} scenario(s) failed" >&2
  exit 1
fi
echo "all scenarios passed"
