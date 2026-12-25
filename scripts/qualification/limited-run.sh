#!/usr/bin/env bash
# Runs OperationalProbe inside a container with the CPU and memory limits of infra/kubernetes/base/deployment.yaml and
# the heap options of the image. The load client and the token issuer share those limits with the application, so the
# result is a lower bound of what a replica does. The database is a separate container without limits.
# Needs a verified test classpath (see README.md) and access to the local Docker engine, which the probe uses to start
# its own database. Usage: scripts/qualification/limited-run.sh [stageSeconds=10] [repeats=1] [warmupSeconds=5] [full-heap]
# With full-heap the JVM takes its whole maximum heap at the start, the worst case for the memory limit.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
native() { (cd "$1" && { pwd -W 2> /dev/null || pwd; }); }

limit() { awk -v key="$1:" '/^ *limits:/ { inside = 1; next } inside && $1 == key { print $2; exit }' infra/kubernetes/base/deployment.yaml; }
cpu="$(limit cpu)" memory="$(limit memory)"
[[ "${cpu}" =~ ^[0-9]+m$ && "${memory}" =~ ^[0-9]+Mi$ ]] || { echo "unexpected limits: cpu=${cpu} memory=${memory}" >&2; exit 1; }
cpus="$(awk -v m="${cpu%m}" 'BEGIN { printf "%.3f", m / 1000 }')"
image="$(awk '/^FROM .* AS build$/ { print $2; exit }' Dockerfile)"
mapfile -t heap < <(grep '^ENTRYPOINT' Dockerfile | grep -o '"-XX:[^"]*"' | tr -d '"')
[[ -n "${image}" && "${#heap[@]}" -gt 0 ]] || { echo "no build image or heap options in the Dockerfile" >&2; exit 1; }

list=target/qualification-classpath.txt
[[ -s "${list}" && -d target/test-classes ]] || { echo "build the classpath first: see scripts/qualification/README.md" >&2; exit 1; }
separator=':'; grep -q ';' "${list}" && separator=';'
jars="$(tr -d '\r' < "${list}" | tr "${separator}" '\n' | tr '\\' '/' | sed 's#^.*/\.m2/repository/#/m2/#' | paste -s -d ':')"

case "${4:-}" in
  '') ;;
  full-heap) heap+=("$(printf '%s\n' "${heap[@]}" | sed -n 's/^-XX:MaxRAM/-XX:InitialRAM/p')" -XX:+AlwaysPreTouch) ;;
  *) echo "unknown option: $4" >&2; exit 64 ;;
esac

echo "limits cpus=${cpus} memory=${memory} options=${heap[*]}"
MSYS_NO_PATHCONV=1 docker run --rm --pull missing --name orderhub-limited-run \
  --cpus "${cpus}" --memory "${memory%i}" --memory-swap "${memory%i}" \
  --volume /var/run/docker.sock:/var/run/docker.sock --add-host host.docker.internal:host-gateway \
  --env TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal \
  --volume "$(native .):/work:ro" --volume "$(native "${HOME}/.m2/repository"):/m2:ro" --workdir /work \
  --entrypoint sh "${image}" -c 'java "$@" & pid=$!; peak=0
    while kill -0 "${pid}" 2> /dev/null; do
      now=$(awk "/^(anon|kernel|sock|shmem) / { sum += \$2 } END { print sum }" /sys/fs/cgroup/memory.stat)
      [ "${now}" -gt "${peak}" ] && peak="${now}"
      sleep 1
    done
    wait "${pid}"; rc=$?
    echo "LIMITS exit=${rc} peakProcessBytes=${peak} peakWithFileCacheBytes=$(cat /sys/fs/cgroup/memory.peak) $(tr "\n" " " < /sys/fs/cgroup/memory.events)$(grep -E "^nr_(periods|throttled)" /sys/fs/cgroup/cpu.stat | tr "\n" " ")"
    exit "${rc}"' sh "${heap[@]}" --class-path "target/classes:target/test-classes:${jars}" \
  scripts/qualification/OperationalProbe.java "${1:-10}" "${2:-1}" "${3:-5}"
