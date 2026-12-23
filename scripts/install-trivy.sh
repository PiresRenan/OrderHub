#!/usr/bin/env bash
# Installs the pinned Trivy for Linux x86_64 into .tools/trivy/ and prints the path of the program.
# The archive is checked against the SHA-256 written here (the official v0.74.0 release asset) before it is extracted.
set -euo pipefail

readonly VERSION=0.74.0
readonly URL="https://github.com/aquasecurity/trivy/releases/download/v${VERSION}/trivy_${VERSION}_Linux-64bit.tar.gz"
readonly SHA256=2ae6fe3ee734b7fdf11335663e18c75ea12dccc76062f09f164a3b0f8be4371a

if [[ "$(uname -s)-$(uname -m)" != "Linux-x86_64" ]]; then
  echo "unsupported platform: $(uname -s)-$(uname -m); the pinned Trivy is for Linux x86_64" >&2
  exit 1
fi

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dest="${root}/.tools/trivy"

if [[ ! -x "${dest}/trivy" ]]; then
  mkdir -p "${dest}"
  archive="${dest}/trivy.tar.gz"
  curl --fail --silent --show-error --location --proto '=https' --tlsv1.2 --retry 5 --output "${archive}" "${URL}" >&2
  echo "${SHA256}  ${archive}" | sha256sum --check --quiet --strict >&2
  tar --extract --gzip --file "${archive}" --directory "${dest}" trivy
  rm -f "${archive}"
fi

echo "${dest}/trivy"
