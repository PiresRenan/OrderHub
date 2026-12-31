#!/usr/bin/env bash
# Checks that the logs of the OrderHub pods of a namespace hold no private-key material (#41). Exercised by
# scripts/test-check-pod-logs.sh.
#
# Why:      a pod takes its log with it, so Platform CI runs this before each step that replaces or removes the pods.
# Usage:    scripts/check-pod-logs.sh <namespace> <key file>
# Reads:    every pod of the application and of its migration Job: the container that runs now and, when it has
#           restarted, the one before it, which is what the cluster keeps.
# Expected: exit 0 when every pod was read and scripts/check-key-material.sh finds nothing. A pod can be starting or
#           going away, so a round that cannot read every pod is repeated for a minute; after that, a kubectl that
#           fails, a pod without a log, or no pod at all exits 1.
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <namespace> <key file>" >&2
  exit 2
fi
namespace="$1"
keys="$2"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# read_pods: one file for each pod. Fails when one of them could not be read.
read_pods() {
  local pods pod restarts
  rm -rf "${work}/logs"
  mkdir "${work}/logs"
  pods="$(kubectl get pods --namespace "$namespace" --selector app.kubernetes.io/name=orderhub \
    --output jsonpath='{range .items[*]}{.metadata.name}{" "}{.status.containerStatuses[0].restartCount}{"\n"}{end}')" || return 1
  [ -n "$pods" ] || { echo "no OrderHub pod in ${namespace}" >&2; return 1; }
  while read -r pod restarts; do
    kubectl logs "$pod" --namespace "$namespace" --tail=-1 > "${work}/logs/${pod}" || return 1
    if [ "${restarts:-0}" -gt 0 ]; then
      kubectl logs "$pod" --namespace "$namespace" --tail=-1 --previous >> "${work}/logs/${pod}" || return 1
    fi
    [ -s "${work}/logs/${pod}" ] || { echo "the log of ${pod} is empty" >&2; return 1; }
  done <<< "$pods"
}

for round in $(seq 30); do
  if read_pods 2> "${work}/error"; then
    echo "Read the logs of $(find "${work}/logs" -type f | wc -l) pod(s) of ${namespace}."
    "$(dirname "${BASH_SOURCE[0]}")/check-key-material.sh" "$keys" "${work}/logs"
    exit
  fi
  [ "$round" -eq 30 ] || sleep 2
done
cat "${work}/error" >&2
echo "The logs of the pods of ${namespace} could not be read." >&2
exit 1
