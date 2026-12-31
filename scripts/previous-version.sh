#!/usr/bin/env bash
# The previous release must start against the migrated schema (#68, docs/operations/migrations.md, "Rollback").
#
# Usage:    scripts/previous-version.sh ref      print the commit of the version to compare with
#           scripts/previous-version.sh verify   build it and start it on a database the current migrations ran on
# ref:      the newest release tag, which must be in the history of HEAD (scripts/latest-release-tag.sh). While there is
#           none, the base commit of the pull request, given as PREVIOUS_BASE_SHA, if it has a Dockerfile. The base of
#           the first promotion to main has none: then the version of pre-release before the promoted one. A git error,
#           a missing base, a base that is not a commit or no version to build stops with a message: nothing to
#           compare with is never a pass.
# verify:   needs a Docker engine, the Compose file of the repository, the image of the current version in
#           ORDERHUB_IMAGE and the ORDERHUB_DB_* and ORDERHUB_SECURITY_JWT_* variables the Compose file already
#           requires. The current image migrates the database as the schema owner. The previous version then starts
#           with the credential it uses: an owner that migrates at start when its tree has no infra/postgres/roles.sql,
#           the application account with migration switched off when it has. The rule it must meet is the one in
#           the guide: /livez and /readyz report UP within 90 seconds and the container is still running.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

fail() {
  echo "FAIL $1" >&2
  exit 1
}

# An image can be built from the commit. A git failure stops the script instead of reading as "no Dockerfile".
has_dockerfile() {
  local dockerfile
  dockerfile="$(git ls-tree --name-only "$1" -- Dockerfile)" || fail "git failed to read the files of $1"
  [ -n "$dockerfile" ]
}

# version_before_promotion <base>: when HEAD is the merge of pre-release onto <base>, the closest earlier version of
# pre-release with other files. Its parent is not enough: bringing main back adds commits that change no file.
version_before_promotion() {
  local base="$1" parents first second versions promoted_tree version tree
  parents="$(git rev-list --parents --max-count=1 HEAD)" || fail "git failed to read the parents of HEAD"
  read -r _ first second _ <<< "$parents"
  if [ "$first" != "$base" ] || [ -z "$second" ]; then
    fail "the base commit ${base} has no Dockerfile and HEAD is not a promotion merged onto it: there is no previous version to build"
  fi
  versions="$(git rev-list --first-parent --no-commit-header --format='%H %T' "$second")" \
    || fail "git failed to read the history of ${second}"
  read -r _ promoted_tree <<< "$versions"
  while read -r version tree; do
    if [ "$tree" != "$promoted_tree" ]; then
      has_dockerfile "$version" \
        || fail "the version before the promoted one has no Dockerfile: there is no previous version to build (${version})"
      echo "$version"
      return
    fi
  done <<< "$versions"
  fail "nothing came before the promoted version: there is no previous version to build"
}

previous_ref() {
  local tag base
  tag="$(bash scripts/latest-release-tag.sh)" || fail "the release to compare with could not be selected"
  if [ -n "$tag" ]; then
    git rev-parse --verify --quiet "refs/tags/${tag}^{commit}" || fail "git failed to resolve the tag ${tag}"
    return
  fi
  base="${PREVIOUS_BASE_SHA:-}"
  if [ -z "$base" ] || [ -z "${base//0/}" ]; then
    fail "no v* tag and no base commit (PREVIOUS_BASE_SHA) to compare with: only a vMAJOR.MINOR.PATCH tag is a release"
  fi
  base="$(git rev-parse --verify --quiet "${base}^{commit}")" \
    || fail "PREVIOUS_BASE_SHA is not a commit of this repository: ${PREVIOUS_BASE_SHA}"
  if has_dockerfile "$base"; then
    echo "$base"
  else
    version_before_promotion "$base"
  fi
}

# Shared with the EXIT trap, which runs outside verify_previous: they must not be local to it.
work=""
project="orderhub-previous"
container="orderhub-previous-version"

cleanup() {
  docker rm --force "$container" > /dev/null 2>&1 || true
  docker compose --project-name "$project" down --volumes --remove-orphans > /dev/null 2>&1 || true
  if [ -n "$work" ]; then
    rm -rf "$work"
  fi
}

verify_previous() {
  : "${ORDERHUB_IMAGE:?ORDERHUB_IMAGE is required}"
  : "${ORDERHUB_DB_NAME:?ORDERHUB_DB_NAME is required}"
  : "${ORDERHUB_DB_OWNER_PASSWORD:?ORDERHUB_DB_OWNER_PASSWORD is required}"
  : "${ORDERHUB_DB_APP_PASSWORD:?ORDERHUB_DB_APP_PASSWORD is required}"

  local ref accounts credential_user credential_password flyway
  ref="$(previous_ref)"
  work="$(mktemp -d)"
  trap cleanup EXIT

  echo "previous version: ${ref}"
  git archive --format=tar "$ref" | tar --extract --directory "$work"
  docker buildx build --load --platform linux/amd64 --tag orderhub-previous:ci \
    --build-arg APP_VERSION=previous --build-arg VCS_REF="$ref" "$work"

  # The database is migrated by the image of the current version, as the schema owner.
  docker compose --project-name "$project" up --detach --no-build --wait postgres
  docker compose --project-name "$project" run --rm --no-deps migrate

  accounts="$(git ls-tree --name-only "$ref" -- infra/postgres/roles.sql)"
  if [ -n "$accounts" ]; then
    credential_user=orderhub_app
    credential_password="$ORDERHUB_DB_APP_PASSWORD"
    flyway=false
  else
    credential_user=orderhub_owner
    credential_password="$ORDERHUB_DB_OWNER_PASSWORD"
    flyway=true
  fi

  docker run --detach --name "$container" --network "${project}_default" \
    --publish 127.0.0.1:18080:8080 \
    --user 10001:10001 --read-only --tmpfs /tmp:rw,noexec,nosuid,mode=1777,uid=10001,gid=10001 \
    --cap-drop ALL --security-opt no-new-privileges:true \
    --env "SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/${ORDERHUB_DB_NAME}" \
    --env "SPRING_DATASOURCE_USERNAME=${credential_user}" \
    --env "SPRING_DATASOURCE_PASSWORD=${credential_password}" \
    --env "SPRING_FLYWAY_ENABLED=${flyway}" \
    --env "ORDERHUB_SECURITY_JWT_ISSUER=${ORDERHUB_SECURITY_JWT_ISSUER:?ORDERHUB_SECURITY_JWT_ISSUER is required}" \
    --env "ORDERHUB_SECURITY_JWT_AUDIENCE=${ORDERHUB_SECURITY_JWT_AUDIENCE:?ORDERHUB_SECURITY_JWT_AUDIENCE is required}" \
    --env "ORDERHUB_SECURITY_JWT_JWK_SET_URI=${ORDERHUB_SECURITY_JWT_JWK_SET_URI:?ORDERHUB_SECURITY_JWT_JWK_SET_URI is required}" \
    --env "ORDERHUB_SECURITY_JWT_TOKEN_PROFILE=${ORDERHUB_SECURITY_JWT_TOKEN_PROFILE:?ORDERHUB_SECURITY_JWT_TOKEN_PROFILE is required}" \
    --env "ORDERHUB_SECURITY_JWT_ALGORITHMS=${ORDERHUB_SECURITY_JWT_ALGORITHMS:?ORDERHUB_SECURITY_JWT_ALGORITHMS is required}" \
    orderhub-previous:ci > /dev/null

  local ready=false attempt
  for attempt in $(seq 1 90); do
    if curl --fail --silent --show-error http://127.0.0.1:18080/readyz | grep --quiet '"status":"UP"' \
      && curl --fail --silent --show-error http://127.0.0.1:18080/livez | grep --quiet '"status":"UP"'; then
      ready=true
      break
    fi
    sleep 1
  done
  if [ "$ready" != "true" ]; then
    docker logs "$container" >&2 || true
    fail "the previous version did not become ready on the migrated schema"
  fi
  [ "$(docker inspect --format '{{.State.Running}}' "$container")" = "true" ] \
    || fail "the previous version stopped after reporting ready"
  echo "ok   the previous version is ready on the migrated schema"
}

case "${1:-}" in
  ref) previous_ref ;;
  verify) verify_previous ;;
  *) fail "usage: scripts/previous-version.sh ref|verify" ;;
esac
