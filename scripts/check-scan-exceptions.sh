#!/usr/bin/env bash
# Checks the image scan exceptions before scripts/scan-image.sh runs the scanner; exercised by
# scripts/test-scan-image.sh.
#
# Rule: an exception has an expiry date at most 30 days after the day it is checked. Trivy honors any date it is
# given, so this check refuses a line without a real calendar date and a date more than 30 days out.
#
# Usage: scripts/check-scan-exceptions.sh [<file> [<run date>]]
#   <file>      the exception file, security/scan-exceptions.txt by default; a missing file holds no exception.
#   <run date>  YYYY-MM-DD, the current UTC date by default.
# Every line that is not blank or a comment must be one ID, one space and exp:YYYY-MM-DD. A date already past is
# accepted: from that date on the scanner reports the advisory again.
# Exits 0 when every line passes, 1 when any line is refused, and 2 on a bad run date.
set -euo pipefail

readonly MAX_DAYS=30
readonly COMMENT='^[[:space:]]*(#|$)'
readonly ENTRY='^[^[:space:]]+ exp:([0-9]{4}-[0-9]{2}-[0-9]{2})$'
file="${1:-security/scan-exceptions.txt}"
run_date="${2:-$(date -u +%F)}"

# calendar_date <text>: succeeds only for a real calendar date written as YYYY-MM-DD.
calendar_date() {
  [[ "$1" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]] && [[ "$(date -u -d "$1" +%F 2> /dev/null)" == "$1" ]]
}

if ! calendar_date "${run_date}"; then
  echo "the run date must be a real date written as YYYY-MM-DD, got '${run_date}'" >&2
  exit 2
fi
if [[ ! -e "${file}" ]]; then
  echo "${file}: absent, so no scan exception"
  exit 0
fi

latest="$(date -u -d "${run_date} +${MAX_DAYS} days" +%F)"
entries=0
refused=0
number=0
while IFS= read -r line || [[ -n "${line}" ]]; do
  number=$((number + 1))
  [[ "${line}" =~ ${COMMENT} ]] && continue
  entries=$((entries + 1))
  if [[ ! "${line}" =~ ${ENTRY} ]]; then
    echo "::error file=${file},line=${number}::every exception must be one ID followed by exp:YYYY-MM-DD"
    refused=$((refused + 1))
    continue
  fi
  expiry="${BASH_REMATCH[1]}"
  if ! calendar_date "${expiry}"; then
    echo "::error file=${file},line=${number}::exp:${expiry} is not a real calendar date"
    refused=$((refused + 1))
  elif ((10#${expiry//-/} > 10#${latest//-/})); then
    echo "::error file=${file},line=${number}::exp:${expiry} is more than ${MAX_DAYS} days after ${run_date} (latest ${latest})"
    refused=$((refused + 1))
  fi
done < "${file}"

if ((refused > 0)); then
  echo "${file}: ${refused} of ${entries} exceptions refused" >&2
  exit 1
fi
echo "${file}: OK (exceptions: ${entries}; latest allowed expiry ${latest})"
