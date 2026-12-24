#!/usr/bin/env bash
# Contract test for scripts/check-scan-exceptions.sh and scripts/scan-image.sh.
#
# Why:      the image gate must fail on a fixable HIGH or CRITICAL vulnerability, an exception must expire, and a
#           scanner that did not run must never read as a clean scan.
# Scenario: a small CycloneDX SBOM (scripts/fixtures/vulnerable-sbom.cdx.json) whose log4j-core 2.14.1 has three
#           fixable HIGH or CRITICAL advisories, scanned with different exception files.
# Covers:   no exception; a valid exception for every advisory; an expired exception; an exception 31 days out,
#           refused before any scan; a missing scanner; and the date rules of the exception file.
# Expected: each scenario yields exactly the expected exit status; any mismatch fails this test.
# Needs:    the pinned Trivy (TRIVY, or scripts/install-trivy.sh) and its vulnerability database. Offline runs set
#           TRIVY_CACHE_DIR, TRIVY_SKIP_DB_UPDATE and TRIVY_OFFLINE_SCAN.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
sbom=scripts/fixtures/vulnerable-sbom.cdx.json
work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
passed=0
failed=0

if [[ -z "${TRIVY:-}" ]]; then
  TRIVY="$(scripts/install-trivy.sh)"
fi
export TRIVY

# expect <PASS|FAIL> <description> <command...>
expect() {
  local expected="$1" description="$2" status=0 actual
  shift 2
  "$@" > "${work}/output" 2>&1 || status=$?
  if [[ "${status}" -eq 0 ]]; then actual=PASS; else actual=FAIL; fi
  if [[ "${actual}" == "${expected}" ]]; then
    passed=$((passed + 1))
    echo "ok   ${expected}  ${description}"
  else
    failed=$((failed + 1))
    echo "FAIL expected ${expected}, got ${actual} (${status}): ${description}" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

# The fixable HIGH and CRITICAL advisories of the fixture as the scanner reports them today. The list is read, not
# fixed, so a newly published advisory for the fixture does not break this test; it must contain the log4j
# remote-code-execution advisory.
advisories="$("${TRIVY}" sbom --scanners vuln --severity HIGH,CRITICAL --ignore-unfixed --no-progress --quiet \
  --format template --template '{{ range . }}{{ range .Vulnerabilities }}{{ .VulnerabilityID }}{{ "\n" }}{{ end }}{{ end }}' \
  "${sbom}" | sort -u)"
if grep -qx 'CVE-2021-44228' <<< "${advisories}"; then
  passed=$((passed + 1))
  echo "ok   the fixture lists CVE-2021-44228"
else
  failed=$((failed + 1))
  echo "FAIL the fixture does not list CVE-2021-44228: ${advisories}" >&2
fi

# exceptions <expiry date>: writes an exception file covering every advisory of the fixture.
exceptions() {
  while read -r id; do printf '%s exp:%s\n' "${id}" "$1"; done <<< "${advisories}" > "${work}/exceptions"
  echo "${work}/exceptions"
}

scan() {
  SCAN_EXCEPTIONS="$1" bash scripts/scan-image.sh --sbom "${sbom}"
}

today="$(date -u +%F)"
soon="$(date -u -d '+10 days' +%F)"
far="$(date -u -d '+31 days' +%F)"
edge="$(date -u -d '+30 days' +%F)"

: > "${work}/empty"
expect FAIL "a fixable CRITICAL vulnerability without an exception" scan "${work}/empty"
expect PASS "a valid exception for every advisory" scan "$(exceptions "${soon}")"
expect FAIL "the same exceptions, expired" scan "$(exceptions 2020-01-01)"

cat > "${work}/trivy-stub" <<STUB
#!/usr/bin/env bash
touch "${work}/stub-ran"
STUB
chmod +x "${work}/trivy-stub"
expect FAIL "an exception 31 days out" env TRIVY="${work}/trivy-stub" bash -c \
  "SCAN_EXCEPTIONS='$(exceptions "${far}")' bash scripts/scan-image.sh --sbom '${sbom}'"
if [[ -e "${work}/stub-ran" ]]; then
  failed=$((failed + 1))
  echo "FAIL the scanner ran although the exception was refused" >&2
else
  passed=$((passed + 1))
  echo "ok   the exception was refused before the scan"
fi
expect FAIL "no exception file" env TRIVY="${work}/trivy-stub" bash -c \
  "SCAN_EXCEPTIONS='${work}/absent' bash scripts/scan-image.sh --sbom '${sbom}'"
expect FAIL "no scanner" env TRIVY="${work}/absent" bash -c \
  "SCAN_EXCEPTIONS='${work}/empty' bash scripts/scan-image.sh --sbom '${sbom}'"
expect FAIL "no argument" bash scripts/scan-image.sh

check() { bash scripts/check-scan-exceptions.sh "$@"; }
printf '# comment\n\nCVE-2021-44228 exp:%s\n' "${edge}" > "${work}/ok-edge"
printf 'CVE-2021-44228\n' > "${work}/no-date"
printf 'CVE-2021-44228 exp:2026-02-30\n' > "${work}/bad-date"
printf 'CVE-2021-44228 exp:%s\n' "${far}" > "${work}/too-far"
printf 'CVE-2021-44228 exp:2020-01-01\n' > "${work}/past"
expect PASS "no exception file" check "${work}/absent"
expect PASS "comments only" check security/scan-exceptions.txt
expect PASS "an exception 30 days out" check "${work}/ok-edge"
expect FAIL "an exception 31 days out" check "${work}/too-far"
expect FAIL "an exception without a date" check "${work}/no-date"
expect FAIL "an impossible date" check "${work}/bad-date"
expect PASS "a date already past" check "${work}/past"
expect FAIL "an impossible run date" check "${work}/ok-edge" 2026-02-30
expect PASS "the same file on a fixed run date" check "${work}/ok-edge" "${today}"

echo "image scan contract: ${passed} passed, ${failed} failed"
[[ "${failed}" -eq 0 ]]
