#!/usr/bin/env bash
# Writes the JDK of the image's build stage to a tar.gz file, so CI compiles and tests with the very same JDK the
# image is built with.
#
# Usage: scripts/extract-image-jdk.sh <output.tar.gz>
#
# The base image is read from the FROM line of the stage named "build" in the Dockerfile (the DOCKERFILE variable
# overrides the path, for tests). It must carry an @sha256: digest. A container is created without being started,
# /opt/java/openjdk is copied out of it and the container is removed. The JDK is the only top-level folder of the
# archive: actions/setup-java takes the first entry of the archive as the JDK home.
set -euo pipefail

output="${1:-}"
if [ -z "$output" ]; then
  echo "usage: $0 <output.tar.gz>" >&2
  exit 2
fi

dockerfile="${DOCKERFILE:-$(dirname "${BASH_SOURCE[0]}")/../Dockerfile}"
if [ ! -f "$dockerfile" ]; then
  echo "Dockerfile not found: $dockerfile" >&2
  exit 2
fi

image=""
while read -r keyword reference as_keyword stage _; do
  if [ "${keyword^^}" = "FROM" ] && [ "${as_keyword^^}" = "AS" ] && [ "${stage,,}" = "build" ]; then
    image="$reference"
    break
  fi
done < <(tr -d '\r' < "$dockerfile")

if [ -z "$image" ]; then
  echo "No stage named build was found in $dockerfile." >&2
  exit 1
fi
if [[ "$image" != *@sha256:* ]]; then
  echo "The base image of the build stage must be pinned by digest (@sha256:...): $image" >&2
  exit 1
fi

work="$(mktemp -d)"
container=""
cleanup() {
  if [ -n "$container" ]; then
    docker rm --force "$container" > /dev/null 2>&1 || true
  fi
  rm -rf "$work"
}
trap cleanup EXIT

container="$(docker create "$image")"
docker cp "${container}:/opt/java/openjdk" "$work/openjdk"
tar --create --gzip --file "$output" --directory "$work" openjdk
echo "JDK of $image written to $output"
