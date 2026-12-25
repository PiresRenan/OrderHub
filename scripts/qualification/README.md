# Release experiment

Run separately from other builds/tests or workloads. Java 25, Docker Linux
containers and a successfully verified test classpath are required. The probe
creates its own disposable application, issuer and PostgreSQL database; it does
not read `.env`, attach an operator database, or mutate unrelated containers.

After `./mvnw -B clean verify`, build the classpath:

```powershell
.\mvnw.cmd -B dependency:build-classpath "-Dmdep.outputFile=target/qualification-classpath.txt"
$dependencies = (Get-Content target/qualification-classpath.txt -Raw).Trim()
$classpath = "target/classes;target/test-classes;$dependencies"
java --class-path $classpath scripts/qualification/OperationalProbe.java 15 2 5 > qualification.log 2>&1
```

On POSIX use `./mvnw` and `:` classpath separators. Arguments are stage seconds,
repeat count and warmup seconds. Output records prefixed `OH022` carry metrics;
ordinary framework logs are separate. Inspect exit status and all stages, not
only the fastest run. No credentials should be printed or committed.

The mixed workload uses one contended SKU: catalog/inventory/administrative
reads, receipt/adjustment with replays, Order create/replay and expected 422
fingerprint conflict. Each repeat runs concurrency 1, 4, 16, 64, then 1 for
recovery. It reports per-operation percentiles/max/status counts, throughput,
JVM CPU/heap/GC, sampled pool occupancy/waits, database statistics and sampled
owned-container CPU/memory. Expected 422 is distinguished from errors.

After load, the probe deliberately holds all pool connections to observe bounded
failure, releases them, and checks recovery. It then temporarily revokes LOGIN
from the application account and terminates its connections, with the
administrator connection of the disposable database, which restores LOGIN in a
finally block. This
checks dependency unavailability, probes, failed authenticated reads, recovery
and unchanged stock without Docker's ephemeral-port remapping. It does not
simulate a PostgreSQL server crash. All owned resources close when the experiment
finishes; shutdown/recovery failures invalidate the result.

This is a closed-loop, single-replica experiment with client and application in
the same JVM, a small growing dataset and no imposed container resource limits.
It cannot establish open-loop capacity, internet/JWK latency, multiple-replica
throughput, production ingress behavior or an SLA. Pool saturation, queueing and
recovery must be interpreted in that environment. The normal verification suite
separately exercises cross-process correctness and publication restart recovery.

## The same experiment inside the container limits

`limited-run.sh` runs the probe in a container of the Dockerfile's build image,
with the CPU and memory limits of `infra/kubernetes/base/deployment.yaml` and
the `-XX` options of the image's entry point. It reads the three from those
files, so the experiment follows them. It needs the same classpath and access to
the local Docker engine, because the probe starts its own database:

```bash
scripts/qualification/limited-run.sh 10 1 5 > qualification-limited.log 2>&1
```

The last line, `LIMITS`, gives the exit status, the peak memory of the process
(sampled each second), the peak with the file cache, which the kernel reclaims
when it needs to, the out-of-memory counters and how often the CPU limit held
the process. A fourth argument, `full-heap`, makes the JVM take its whole maximum
heap at the start: the worst case for the memory limit. The load client, the
token issuer and the application share the limits, so throughput and latency are
a lower bound of what a replica does. Start-up is not representative: the classes
come from a mounted folder.
