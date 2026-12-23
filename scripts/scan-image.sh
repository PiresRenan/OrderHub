#!/usr/bin/env bash
# Scans an image (or a CycloneDX SBOM) for vulnerabilities with the pinned Trivy.
#
# Usage: scripts/scan-image.sh <image> | --sbom <file>
#
# Fails on any fixable HIGH or CRITICAL vulnerability that security/scan-exceptions.txt does not except. The
# exceptions are checked first (scripts/check-scan-exceptions.sh). Vulnerabilities without a fix do not fail the scan:
# they are listed in the log and in the job summary. If the scanner does not run, the script fails: a missing scan is
# never a clean scan.
#
# Environment: TRIVY, the scanner program (default: scripts/install-trivy.sh installs it); SCAN_EXCEPTIONS, the
# exception file (default: security/scan-exceptions.txt). Offline runs also set TRIVY_CACHE_DIR, TRIVY_SKIP_DB_UPDATE
# and TRIVY_OFFLINE_SCAN, which Trivy reads itself.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

if [[ "${1:-}" == "--sbom" && -n "${2:-}" && $# -eq 2 ]]; then
  subcommand=sbom
  target="$2"
elif [[ $# -eq 1 && "$1" != -* ]]; then
  subcommand=image
  target="$1"
else
  echo "usage: $0 <image> | --sbom <file>" >&2
  exit 2
fi

exceptions="${SCAN_EXCEPTIONS:-security/scan-exceptions.txt}"
if [[ ! -f "${exceptions}" ]]; then
  # Without --ignorefile Trivy would read a .trivyignore from the current folder, outside the 30-day rule.
  echo "The exception file was not found (${exceptions}): the scan did not run." >&2
  exit 1
fi
bash scripts/check-scan-exceptions.sh "${exceptions}"

trivy="${TRIVY:-}"
if [[ -z "${trivy}" ]]; then
  trivy="$(scripts/install-trivy.sh)"
fi
if [[ ! -x "${trivy}" ]]; then
  echo "Trivy was not found or is not executable (${trivy}): the scan did not run." >&2
  exit 1
fi

args=("${subcommand}" --scanners vuln --severity "HIGH,CRITICAL" --no-progress)
args+=(--ignorefile "${exceptions}")

echo "Scanning ${target}: fixable HIGH and CRITICAL vulnerabilities fail the scan."
"${trivy}" "${args[@]}" --ignore-unfixed --exit-code 1 "${target}"

# Vulnerabilities that have no fix yet: reported, never failing.
template='{{ range . }}{{ range .Vulnerabilities }}{{ if not .FixedVersion }}{{ .VulnerabilityID }} {{ .Severity }} {{ .PkgName }} {{ .InstalledVersion }}{{ "\n" }}{{ end }}{{ end }}{{ end }}'
unfixed="$("${trivy}" "${args[@]}" --format template --template "${template}" --quiet "${target}")"
if [[ -n "${unfixed}" ]]; then
  report="HIGH and CRITICAL vulnerabilities in ${target} that have no fix yet (reported, not failing):"$'\n'"${unfixed}"
else
  report="No HIGH or CRITICAL vulnerability without a fix in ${target}."
fi
echo "${report}"
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
  {
    echo "### Image scan: ${target}"
    echo
    echo '```'
    echo "${report}"
    echo '```'
  } >> "${GITHUB_STEP_SUMMARY}"
fi
