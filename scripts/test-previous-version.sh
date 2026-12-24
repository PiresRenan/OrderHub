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

# verify with a fake docker, curl and nothing else: the calls are recorded and the cleanup must always run.
fake="${work}/fake"
mkdir -p "$fake"
cat > "${fake}/docker" <<'FAKE'
#!/usr/bin/env bash
echo "$*" >> "${FAKE_DOCKER_LOG}"
if [ "$1" = "inspect" ]; then echo true; fi
if [ "$1" = "${FAKE_DOCKER_FAIL:-none}" ]; then exit 1; fi
exit 0
FAKE
cat > "${fake}/curl" <<'FAKE'
#!/usr/bin/env bash
echo '{"status":"UP"}'
FAKE
chmod +x "${fake}/docker" "${fake}/curl"

verify_previous() {
  : > "${work}/docker.log"
  status=0
  env GIT_DIR="${repository}/.git" PATH="${fake}:${PATH}" FAKE_DOCKER_LOG="${work}/docker.log" "$@" \
    ORDERHUB_IMAGE=orderhub:test ORDERHUB_DB_NAME=orderhub ORDERHUB_DB_OWNER_PASSWORD=synthetic-owner \
    ORDERHUB_DB_APP_PASSWORD=synthetic-app ORDERHUB_SECURITY_JWT_ISSUER=https://issuer.example.invalid \
    ORDERHUB_SECURITY_JWT_AUDIENCE=orderhub ORDERHUB_SECURITY_JWT_JWK_SET_URI=https://issuer.example.invalid/jwks \
    ORDERHUB_SECURITY_JWT_TOKEN_PROFILE=GENERIC PREVIOUS_BASE_SHA="$base_sha" \
    scripts/previous-version.sh verify > "${work}/output" 2>&1 || status=$?
}

expect_cleanup() {
  local description="$1" expected_status="$2"
  if [ "$status" -eq "$expected_status" ] && grep -q '^rm --force orderhub-previous-version' "${work}/docker.log" \
    && grep -q '^compose --project-name orderhub-previous down' "${work}/docker.log" \
    && ! grep -q 'unbound variable' "${work}/output"; then
    echo "ok   cleaned up and exited ${expected_status} ${description}"
  else
    failed=$((failed + 1))
    echo "FAIL ${description}: status ${status}, expected ${expected_status}" >&2
    sed 's/^/     /' "${work}/output" "${work}/docker.log" >&2
  fi
}

verify_previous FAKE_DOCKER_FAIL=none
expect_cleanup "when the previous version starts" 0
verify_previous FAKE_DOCKER_FAIL=buildx
expect_cleanup "when the build fails" 1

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
