#!/usr/bin/env bash
# Self-test of the version selection of scripts/previous-version.sh (#68, #41).
#
# Why:      the previous-version check is only worth what it compares against, so the choice of that version must
#           fail loudly: a git error, a missing base or a release that HEAD does not contain must never turn into
#           "nothing to compare, pass".
# Scenario: small git repositories in a temporary directory, selected through GIT_DIR. One has the shape of this
#           repository before its first release: main has no Dockerfile, and a merge that pre-release does not contain.
# Covers:   the newest release tag wins, and a pre-release tag is not a release; without a release the pull request
#           base commit is used, or, when no image can be built from it, the version before the one that is promoted.
#           Without a version to build, without a base, with an all-zero base, with a base that is not a commit, with a
#           release that main did not bring back, in a shallow clone, and with a git that cannot read the repository or
#           the tag, the selection is refused.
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

# version <text>: commits a version with a Dockerfile, which the check can build, and prints its commit.
version() {
  echo "FROM scratch" > "${repository}/Dockerfile"
  echo "$1" > "${repository}/version"
  git -C "$repository" add Dockerfile version && commit "$1"
}

base_sha="$(version one)"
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
    ORDERHUB_SECURITY_JWT_TOKEN_PROFILE=GENERIC ORDERHUB_SECURITY_JWT_ALGORITHMS=RS256 PREVIOUS_BASE_SHA="$base_sha" \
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

git -C "$repository" tag v1.0.0-rc.1 "$base_sha"
expect_ref "the base commit over a pre-release tag" "$second_sha" PREVIOUS_BASE_SHA="$second_sha"
git -C "$repository" tag v1.0.0 "$second_sha"
expect_ref "the release over its own pre-release tag" "$second_sha" PREVIOUS_BASE_SHA="$third_sha"

git -C "$repository" tag v1.2.0 "$base_sha"
git -C "$repository" tag v1.10.0 "$second_sha"
git -C "$repository" tag not-a-release "$third_sha"
expect_ref "the newest v tag, in version order, over the base commit" "$second_sha" PREVIOUS_BASE_SHA="$base_sha"

expect_refused "a git that cannot read the repository" "git failed" GIT_DIR="${work}/missing"

git clone --quiet --depth 1 "file://${repository}" "${work}/shallow"
expect_refused "a shallow clone, which hides the release" "shallow clone" \
  GIT_DIR="${work}/shallow/.git" PREVIOUS_BASE_SHA="$third_sha"
git -C "$repository" tag v2.0.0 "$(git -C "$repository" rev-parse "${third_sha}^{tree}")"
expect_refused "a release tag that is not on a commit" "git failed" PREVIOUS_BASE_SHA="$base_sha"

# The first promotion. main has the first files, without a Dockerfile, and a merge that pre-release does not contain.
# pre-release goes on from the same files.
repository="${work}/promotion"
git init --quiet --initial-branch=main "$repository"
switch() { git -C "$repository" switch --quiet "$@"; }

# merge <commit> [option...]: merges it with a merge commit, as GitHub does, and prints the merge commit.
merge() { git -C "$repository" merge --quiet --no-ff --message merge "$@" && git -C "$repository" rev-parse HEAD; }

# synchronize <task branch>: brings main back into pre-release as ADR-0003 says.
synchronize() {
  switch --create "$1" pre-release
  merge main > /dev/null
  switch pre-release
  merge "$1" > /dev/null
}

commit "first files" > /dev/null
switch --create pre-release
commit "first rules" > /dev/null
switch main
main_sha="$(merge pre-release)"
switch pre-release
first_sha="$(version first)"
previous_sha="$(version previous)"
version promoted > /dev/null

expect_refused "a base without a Dockerfile outside a promotion" "HEAD is not a promotion" PREVIOUS_BASE_SHA="$main_sha"
synchronize chore/OH-22-sync-main
expect_refused "a base without a Dockerfile that HEAD was not merged onto" "HEAD is not a promotion" \
  PREVIOUS_BASE_SHA="$main_sha"

switch main
release_sha="$(merge pre-release)"
expect_ref "the version before the promoted one, past the synchronization" "$previous_sha" PREVIOUS_BASE_SHA="$main_sha"

switch --detach "$main_sha"
merge "$first_sha" > /dev/null
expect_refused "a promotion after a version without a Dockerfile" "before the promoted one has no Dockerfile" \
  PREVIOUS_BASE_SHA="$main_sha"
switch --orphan alone
version alone > /dev/null
switch --detach "$main_sha"
merge alone --allow-unrelated-histories > /dev/null
expect_refused "a promotion with no version before it" "nothing came before the promoted version" \
  PREVIOUS_BASE_SHA="$main_sha"

# After the release the tag is on a commit that only main contains.
git -C "$repository" tag v1.0.0 "$release_sha"
switch pre-release
next_base="$(git -C "$repository" rev-parse HEAD)"
version next > /dev/null
not_in_history='v1\.0\.0 is not in the history of HEAD.*merge commit.*ADR-0003'
expect_refused "a release before main goes back into pre-release" "$not_in_history" PREVIOUS_BASE_SHA="$next_base"
switch --create squashed
git -C "$repository" merge --quiet --squash main > /dev/null 2>&1
commit "main, squashed" > /dev/null
expect_refused "a release that a squash of main left behind" "$not_in_history" PREVIOUS_BASE_SHA="$next_base"
switch pre-release
synchronize chore/OH-23-sync-main
expect_ref "the release, once a merge commit brought main back" "$release_sha" PREVIOUS_BASE_SHA="$next_base"

if [ "$failed" -ne 0 ]; then
  echo "${failed} case(s) failed" >&2
  exit 1
fi
echo "every case behaved as expected"
