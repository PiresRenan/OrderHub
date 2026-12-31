#!/usr/bin/env bash
# Self-test of scripts/check-pod-logs.sh (#41).
#
# Why:      the logs are gone after the pods, so a pod that was not read must not look like a pod without a key.
# Scenario: a fake kubectl that answers from files: one folder for each pod, with its restarts and its logs.
# Covers:   a key in one of two pods, and in the container before a restart, is found; pods without a key pass, also
#           when one of them could not be read at first. A kubectl that fails, or that answers with success that it
#           cannot retrieve the log, now or before the restart, a pod without a log and a namespace without a pod are
#           refused.
# Expected: each scenario yields its exit status and message, and no message shows the key.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."
work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
failed=0
text=synthetic-text-one
echo "$text" > "${work}/keys"

mkdir "${work}/bin"
cat > "${work}/bin/kubectl" <<'FAKE'
#!/usr/bin/env bash
set -euo pipefail
[ "$3 $4" = "--namespace orders-test" ] || { echo "wrong namespace: $4" >&2; exit 1; }
echo call >> "${PODS}.calls"
[ "$(wc -l < "${PODS}.calls")" -gt "${FAILING_CALLS:-0}" ] || { echo "kubectl cannot answer" >&2; exit 1; }
if [ "$1" = get ]; then
  for pod in "$PODS"/*/; do [ ! -d "$pod" ] || echo "$(basename "$pod") $(cat "${pod}restarts")"; done
else
  case "$*" in *--previous*) cat "${PODS}/$2/previous" ;; *) cat "${PODS}/$2/now" ;; esac
fi
FAKE
printf '#!/bin/sh\n' > "${work}/bin/sleep"
chmod +x "${work}/bin/kubectl" "${work}/bin/sleep"

# pod <scenario> <name> <restarts> <log> [log before the restart]
pod() {
  mkdir -p "${work}/$1/$2"
  echo "$3" > "${work}/$1/$2/restarts"
  printf '%s' "$4" > "${work}/$1/$2/now"
  if [ "$#" -gt 4 ]; then printf '%s' "$5" > "${work}/$1/$2/previous"; fi
}

# expect <scenario> <exit status> <message> <calls of kubectl that fail>
expect() {
  local status=0
  mkdir -p "${work}/$1"
  PATH="${work}/bin:${PATH}" PODS="${work}/$1" FAILING_CALLS="$4" \
    scripts/check-pod-logs.sh orders-test "${work}/keys" > "${work}/output" 2>&1 || status=$?
  if [ "$status" -eq "$2" ] && grep -q -- "$3" "${work}/output" && ! grep -q -- "$text" "${work}/output"; then
    echo "ok   exit ${status}  $1"
  else
    failed=$((failed + 1))
    echo "FAIL $1: status ${status}, expected $2" >&2
    sed 's/^/     /' "${work}/output" >&2
  fi
}

pod "a key in the second pod" one 0 started
pod "a key in the second pod" two 0 "loaded ${text}"
expect "a key in the second pod" 1 "Private-key material appeared" 0
pod "a key before the restart" one 2 started "loaded ${text}"
expect "a key before the restart" 1 "Private-key material appeared" 0
pod "two pods without a key" one 0 started
pod "two pods without a key" two 1 "" "refused to start"
expect "two pods without a key" 0 "Read the logs of 2 pod" 0
pod "a pod that is readable only later" one 0 started
expect "a pod that is readable only later" 0 "Read the logs of 1 pod" 3
pod "a kubectl that fails" one 0 started
expect "a kubectl that fails" 1 "could not be read" 1000
pod "a pod without a log" one 0 started
pod "a pod without a log" two 0 ""
expect "a pod without a log" 1 "the log of two is empty" 0
missing="unable to retrieve container logs for containerd://0123"
pod "a log that kubectl cannot retrieve" one 0 "$missing"
expect "a log that kubectl cannot retrieve" 1 "kubectl did not return the log of one" 0
pod "a log before the restart that kubectl cannot retrieve" one 1 started "$missing"
expect "a log before the restart that kubectl cannot retrieve" 1 "kubectl did not return the log of one" 0
expect "no pod" 1 "no OrderHub pod" 0

if [ "$failed" -ne 0 ]; then
  echo "${failed} case(s) failed" >&2
  exit 1
fi
echo "every case behaved as expected"
