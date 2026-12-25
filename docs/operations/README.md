# Operating OrderHub

OrderHub is a stateless application over a shared PostgreSQL database. Its
committed container and Kubernetes definitions provide a reproducible operating
baseline; they do not provide production database hosting, backup automation,
ingress, certificate issuance, autoscaling or a measured availability/capacity
guarantee. The retained Kubernetes Service is HTTPS-only on `8443`; OrderHub
terminates TLS with deployment-owned material ([ADR-0023](../adr/ADR-0023-retained-https-transport-boundary.md)).

Start with the [configuration reference](configuration.md),
[database installation and upgrade procedure](migrations.md) and
[security boundary](../security/README.md). For interactive synthetic business
flows, use the [disposable development launcher](../development/local-runtime.md).

A fresh retained environment gets its first Platform operator only through the offline,
one-shot [first-operator bootstrap command](first-operator-bootstrap.md) (ADR-0022). No HTTP
route, startup seed or manual SQL establishes it.

## Execution environments

| Environment | Database / identity | Intended evidence |
| --- | --- | --- |
| Disposable developer launcher | Owned PostgreSQL Testcontainer; ephemeral loopback RSA issuer and owner-service fixtures | Real authenticated Catalog/Inventory and Customer/Order flows. |
| Compose | Private `postgres` service; mandatory external JWT settings | Packaged image, startup, probes, immutable filesystem and graceful shutdown. |
| Kubernetes local/scale | Environment-provided database Secret, `orderhub-tls` Secret and JWT ConfigMap; CI supplies a disposable database fixture and synthetic CA | Admission, two replicas, HTTPS Service endpoints, CA/SAN validation, leaf rotation, rollout and worker placement. |
| Staging/production | Deployment-owned PostgreSQL, credentials and JWT provider, on the overlays [described below](#kubernetes-production-shape) | Must qualify the actual deployment. Repository fixtures do not supply these services. |

Compose publishes application HTTP on `127.0.0.1`, with no PostgreSQL host port.
The PostgreSQL service has no explicitly named retained volume. Do not rely on
container recreation preserving a reusable database: the image's anonymous
volume is not a documented persistence/restore strategy. Ordinary shutdown
does not justify deleting volumes or pruning unrelated Docker resources.

The Kubernetes PostgreSQL fixture is under `infra/kubernetes/ci`, excluded from
the application base/overlays, and uses `emptyDir`. It is disposable validation
infrastructure. The reusable base consumes `orderhub-database` and
`orderhub-security`; a missing required Secret/ConfigMap prevents a working
deployment rather than selecting a fallback.

## Kubernetes production shape

`infra/kubernetes/overlays/staging` and `.../production` are the deployable shape; the `local` and `scale` rehearsal
profiles share the same base. The base guarantees, in all four:

- a `ServiceAccount` `orderhub` whose token is mounted neither in the application nor in the migration Job;
- a 5-second `preStop` pause and a 35-second termination grace period;
- a network closed by default in the namespace, in both directions, for every pod. The allows are:

| Pods | Direction | Peer | Port |
| --- | --- | --- | --- |
| Application | in | `app.kubernetes.io/name: orderhub-bff` | 8443 |
| Application and migration Job | out | cluster DNS (`kube-system`, `k8s-app: kube-dns`) | 53 UDP and TCP |
| Application and migration Job | out | `orderhub.io/role: database` | 5432 |
| Application | out | `app.kubernetes.io/name: orderhub-identity` | 8443 |
| Application | out | `app.kubernetes.io/name: otel-collector` | 4318 |

The peers are pods of the same namespace, except DNS. The overlays add the `restricted` Pod Security Standard on the
namespace, a soft spread across zones, three replicas in production and two in staging.

The deployment owns, and adds in its own manifests:

- the Secrets `orderhub-database`, `orderhub-database-migrator`, `orderhub-database-ca` and `orderhub-tls`, and the
  ConfigMap `orderhub-security`, all referenced by name and never committed;
- the egress rules of the BFF and of the other workloads of the namespace, which default deny also closes;
- an egress rule for a database, token issuer or collector that is not a pod with those labels, such as a managed
  PostgreSQL or an external identity provider. Without it the application does not start or cannot read the keys;
- a network plugin that enforces `NetworkPolicy`. Without one the policies are accepted and do nothing;
- anything else that must reach the pods, such as a monitoring agent or the API server proxy;
- the edge (ingress), its certificates, DNS, the database instance, the image registry and release approval. None of
  these is in this repository.

### Image digest

Each environment names its image once, in `overlays/<environment>/image/kustomization.yaml`, for the application and
its migration Job. Set `newName` to the repository in your registry and `digest` to the digest of the published
image. The committed value is `sha256:` followed by 64 zeros, because no image is published yet. Before a release:

```bash
kubectl apply --dry-run=server --validate=strict -o json -k infra/kubernetes/overlays/production > app.json
kubectl apply --dry-run=server --validate=strict -o json -k infra/kubernetes/overlays/production/migration > job.json
node scripts/check-production-manifests.mjs --release app.json job.json
```

The namespace must exist for the server to validate the rest
(`kubectl apply -f infra/kubernetes/overlays/production/namespace.yaml`). `--release` rejects the placeholder.

## Database accounts and the migration step

The database has two accounts ([ADR-0025](../adr/ADR-0025-production-database-access-and-migration-execution.md)):
`orderhub_owner` owns the schema and only migrates; `orderhub_app` serves requests with the privileges
`afterMigrate.sql` applies after every migration. `infra/postgres/roles.sql` creates both once, with the
passwords given to `psql` as variables. Compose runs it on the first start of an empty data directory; a Compose
database created earlier needs it run once by hand (`docker compose exec` with `psql`, same variables), then
`docker compose up` again. Give the passwords through the environment (`ORDERHUB_OWNER_PASSWORD`, `ORDERHUB_APP_PASSWORD`), not on the
`psql` command line, where they show in the process list and the shell history. With `log_statement` set to `ddl`
or `all` the server logs the `ALTER ROLE ... PASSWORD` statements with the password: switch the logging off for the
session or change both passwords afterwards. A managed production PostgreSQL needs its provider-specific step, written when the
provider is chosen.

The retained application and Compose never migrate. A Job with the same image runs the `migrate` command with the
Secret `orderhub-database-migrator` (`url`, `username`, `password`: the owner account). The application reads the
Flyway history at start and refuses to start while a migration is pending or failed; the message lists the missing
versions. A schema newer than the application is accepted, because that is the previous version during a rollout.
Order for Kubernetes, in the application namespace: migrate, then apply the application. For staging and production
apply `namespace.yaml` of the overlay first, use `<overlay>/migration` in step 2 and add `--namespace` to the other
commands.

1. `kubectl delete job orderhub-migrate --ignore-not-found` (a Job spec cannot be changed).
2. `kubectl apply -k infra/kubernetes/migration`.
3. `kubectl wait --for=condition=complete --timeout 300s job/orderhub-migrate`.
4. Apply the application (`kubectl apply -k <overlay>`).

The Job stops after five minutes, makes one attempt and removes itself after an hour. Its only output is
`MIGRATE: MIGRATED` or, on failure, `MIGRATE: FAILED stage=<connect|validate|migrate> [version=<n>] [sqlstate=<code>]`,
for example `MIGRATE: FAILED stage=migrate version=48 sqlstate=55P03`. The line never carries a message, a URL, a user name
or SQL; [Migrations](migrations.md) explains each stage and code.

## Startup, readiness and shutdown

Startup must establish the configured database and validate/apply Flyway
migrations. Missing JWT trust rejects composition. Direct JWK configuration
avoids issuer discovery at startup; successful startup and database readiness
therefore do not prove that token verification can retrieve signing keys.

| Probe | Public path | Meaning |
| --- | --- | --- |
| Liveness | `/livez` | Process availability, independent of PostgreSQL. |
| Readiness | `/readyz` | Application readiness plus required PostgreSQL health. |
| Minimal aggregate health | `/actuator/health` | Status only; no component details. |

For a local application, these are read-only checks:

```powershell
curl.exe --fail --silent --show-error http://127.0.0.1:8080/livez
curl.exe --fail --silent --show-error http://127.0.0.1:8080/readyz
curl.exe --fail --silent --show-error http://127.0.0.1:8080/actuator/health
```

In the retained Kubernetes topology the same paths are served only over HTTPS on
`8443`. The network policies admit only the BFF, so a check from inside the cluster runs from a pod allowed by
them. Kubelet probes use `scheme: HTTPS` on that listener (the kubelet does not
verify probe certificates; probes carry no credentials). Operators verify with the
issuing CA and the Service identity, for example
`curl --curves SecP384r1MLKEM1024 --cacert <ca.crt> https://orderhub.<namespace>.svc:8443/readyz`
from inside the cluster. Never add `--insecure`.

### Transport profile

The listener, the key retrieval and the database connection use TLS 1.3, the cipher
suite `TLS_AES_256_GCM_SHA384` and a hybrid ML-KEM-1024 key exchange, with ECDSA P-384
certificates (see [ADR-0029](../adr/ADR-0029-token-algorithms-key-retrieval-and-transport-profile.md)).
The product is aligned with CNSA 2.0 in this respect; nothing here is a certification.

- **Certificates.** The listener, the database and the key endpoint need a certificate with an ECDSA P-384 key,
  signed with ECDSA P-384 and SHA-384 by every authority below the one you trust. The application does not start when
  its own certificate has another key. It refuses a database or a key endpoint with another certificate in the
  handshake (`handshake_failure`).
- **Kubernetes 1.36 or newer.** The kubelet probes and the API server proxy are Go
  clients, and only the Go release of Kubernetes 1.36 offers `SecP384r1MLKEM1024`. An
  older cluster cannot complete the handshake, and the replicas never become ready.
- **`--curves` in every `curl`.** A client library that does not offer the hybrid group
  by default is refused. Use `curl --curves SecP384r1MLKEM1024` (and
  `openssl s_client -groups SecP384r1MLKEM1024` with OpenSSL 3.5 or newer).
- **The database** must serve TLS 1.3 only, with `ssl_groups = 'MLKEM1024:SecP384r1MLKEM1024'`,
  `ssl_tls13_ciphers = 'TLS_AES_256_GCM_SHA384'`, a P-384 certificate and only `hostssl`
  rules in `pg_hba.conf`, with SCRAM passwords (the channel binding needs them). The URL
  names the authority of the certificate with `sslrootcert`. The
  disposable fixture of the CI workflow shows the settings.
- **An external token issuer.** The key endpoint is fetched over HTTPS by the JVM, under the
  same profile, and no setting widens it. An issuer that offers neither group of the profile is
  not read, and its tokens get `503`. Put a gateway of your own in between: it offers the profile
  with a P-384 certificate of your authority, fetches the keys from the issuer and verifies the
  certificate of the issuer. Point `jwk-set-uri` at the gateway and leave `issuer` exactly as the
  provider writes it. Whoever controls the gateway can replace the keys, so protect it like the
  issuer itself.

### Retained TLS rotation and rollback

- **Leaf or key rotation:** update the `orderhub-tls` Secret with same-SAN material
  from a CA the BFF already trusts, then run
  `kubectl rollout restart deployment/orderhub` and wait for `rollout status`.
- **CA rotation:** first deploy BFF trust containing the old and new CAs, then
  rotate the leaf, then retire the old CA.
- **Rollback of bad TLS material:** first restore the previous known-good
  `orderhub-tls` Secret content, then run `kubectl rollout restart`.
  `kubectl rollout undo` restores only the Deployment revision, never the Secret, so
  it is not a TLS-material rollback. Use it only for a Deployment-spec regression, and
  only after the Secret is known-good. Replicas that cannot load their material never
  become Ready, and `maxUnavailable: 0` keeps existing ones serving.
- HTTP, trust-all and hostname-check disablement are never rollback options. See
  [ADR-0023](../adr/ADR-0023-retained-https-transport-boundary.md).

The healthy response is minimal, for example `{"status":"UP"}`. PostgreSQL
loss makes readiness fail while a healthy JVM remains live. Removing an unready
pod from Service traffic prevents new routing to it; it does not cancel an
already executing request. Avoid replacing liveness with a database probe or a
business request.

The [Deployment](../../infra/kubernetes/base/deployment.yaml) uses startup
`/livez` checks every 2 seconds with failure threshold 60 (up to two minutes, because a CPU-limited start takes
about 46 seconds), readiness every 2 seconds
with failure threshold 3, and liveness every 10 seconds with failure threshold
3. Each probe has a 1-second timeout. These are configured intervals, not an
exact end-to-end failover deadline: scheduling and endpoint convergence add
their own timing.

The JVM is PID 1 in the image and receives SIGTERM directly. Spring has a
25-second shutdown-phase budget. Compose allows 30 seconds before forced termination. Kubernetes pauses 5 seconds
before SIGTERM, while the pod leaves the Service endpoints, and allows 35 seconds in total. Existing requests get a
bounded completion window.
Keep routing/drain behavior and outer grace periods aligned with those values.
An orderly stop is preferable to forced termination, but committed database
state and durable publication recovery must also survive an abrupt stop.

## Rollouts and connection budgets

The base requests two replicas, `maxUnavailable: 0`, `maxSurge: 1`, three
seconds of minimum readiness, a 300-second progress deadline and a three-revision
history. Its PDB allows one voluntary disruption and uses `AlwaysAllow` for
unhealthy-pod eviction. Replicas spread across node hostnames; the scale overlay
restricts them to the two labelled workers. None of these controls guarantees
that an abrupt node failure has no transient traffic loss.

Read the observed rollout state before routing or declaring a replacement ready:

```powershell
kubectl --namespace orderhub-local rollout status deployment/orderhub --timeout=120s
kubectl --namespace orderhub-local get deployment,pods,service,endpointslice,pdb
```

Use the namespace for the environment under investigation. Verify both Ready
replicas and Ready Service endpoints. If a rollout fails, retain the failing
revision/configuration evidence and inspect pod admission, startup and readiness
causes. Reverting an application image is safe only if it remains compatible
with migrations already applied; there is no automatic schema downgrade.

The container requests CPU `100m` and memory `768Mi`, with limits `1000m` and
`768Mi`. Its writable `/tmp` is a 64 MiB memory `emptyDir`. The memory
values come from [a measurement](release-qualification.md#container-limits);
the CPU values are provisional safeguards. Account for temporary rollout
replicas and terminating instances when planning PostgreSQL connections. Each
replica uses up to 11: a pool of 10 (`ORDERHUB_DB_POOL_SIZE`) and one that only
readiness uses. Migration and administration connections also consume database
capacity.

Pool acquisition, JDBC transactions, PostgreSQL row locks, JWT key retrieval
and HTTP connector waiting are different boundaries. A 5-second Order
transaction setting is not a 5-second total HTTP deadline. Consult the
[verified inherited defaults](configuration.md#logging-and-inherited-infrastructure-defaults)
before tuning. No PgBouncer, load shedding or custom retry/backpressure layer is
supplied. The [qualification experiment](release-qualification.md) reports a
bounded local workload, saturation and recovery. Increase replicas or pool sizes
only against an explicit database budget and deployment-specific measurements.

## Failure diagnosis and recovery

| Symptom | Verify first | Recovery boundary |
| --- | --- | --- |
| Application cannot start | Required database/JWT configuration, database reachability, Flyway validation | Correct the environment or apply a reviewed forward migration. Preserve migration history; do not `repair` away drift. |
| `/readyz` fails while `/livez` succeeds | PostgreSQL availability and connection/pool pressure | Restore the database path. A healthy JVM restart does not repair a shared database outage. |
| Health succeeds but bearer requests fail | Exact issuer/audience, current binding, JWK endpoint connectivity and key availability | Restore intended trust/provider access. Do not disable authentication or infer provider health from probes. |
| Orders return 409 during same-key contention | Request key reuse and concurrent operation | Preserve the original key/payload and retry according to the operation contract after the competing outcome is known. |
| Orders return 422 for key reuse | Original request fingerprint | Reconcile the existing intent. A changed request is not a retry of the same idempotency identity. |
| Analytical projection fails | Bounded failure metrics, database availability, consumer/source compatibility | Committed operational state remains authoritative; incomplete publication is retained for restart recovery. |
| Housekeeping fails | Effective duration, batch/delay, database availability, clock/cutoff arithmetic | Correct the policy/environment and allow a subsequent bounded invocation. No unbounded cleanup shortcut exists. |

Record timestamps, artifact revision, environment, bounded status/error codes
and deployment state. Avoid copying raw tokens, proof responses, keys, request
bodies or database URLs/passwords into incident notes. A generic authentication
error deliberately does not disclose whether a subject or binding exists.

### Durable internal publications

Workforce mutation, its append-oriented audit evidence and durable publication
intent share the source transaction. Failure to register the publication rolls
that transaction back. Analytics runs after commit in a separate transaction;
its failure cannot reverse the operational mutation.

`spring.modulith.events.republish-outstanding-events-on-restart=true` is the
deployable recovery path. After correcting the failure, a controlled instance
restart republishes outstanding work. Multiple instances may republish the same
notification. Consumers rely on exact-replay idempotency and reject divergent
duplicates. There is no exactly-once transport, commit-order cursor, periodic
replay scheduler or HTTP resubmission endpoint.

Keep the listener identity `analytics-workforce-authority-change-projection`
and serialized notification compatibility intact while publications remain
outstanding. The current payload contains only `tenantId` and `auditEventId`.
Do not manually delete failed/incomplete publication rows to silence symptoms.
Successful publications disappear automatically under completion mode `delete`.
These rows are recovery state, not expired analytical facts or a public webhook
feed. See [ADR-0014](../adr/ADR-0014-privacy-safe-operational-analytics-foundation.md).

### Analytical housekeeping

Housekeeping is disabled in the packaged configuration and switched on in the Kubernetes base with a window of
12 months (`P365D`, PROPOSED, [ADR-0033](../adr/ADR-0033-data-lifecycle-and-erasure.md)). The only admitted dataset is
`analytics.workforce_authority_change_facts`; operational audit, identity,
authorization, Orders, Inventory evidence, analytical subject mappings,
idempotency records and Flyway history are outside its deletion authority.

1. Establish the environment's retention policy and record the chosen positive
   duration. The repository supplies no legal/business duration.
2. Set `orderhub.analytics.housekeeping.retention-window` to that policy,
   `enabled=true`, a batch size in 1–1000 and a positive fixed delay. Check the
   same effective policy on every replica before enabling traffic/processing.
3. Observe executions and deleted-row counters through the deployment's approved
   telemetry integration. Each scheduler invocation processes one batch; backlog
   convergence is gradual, not a promise that all expired rows disappear at once.
4. On failures, correct the cause and retain the bounded retry behavior. To stop
   future scheduled work, deploy `enabled=false`; an already executing database
   statement is not retroactively cancelled.

The cutoff is inclusive and based on operational occurrence time. One SQL
statement selects at most the configured oldest eligible rows with
`FOR UPDATE SKIP LOCKED` and deletes that set atomically. Concurrent replicas can
take disjoint work; rollback leaves rows available for retry. Expired event
replays are ignored before creating subject mappings or facts while retention
is enabled. Disablement also disables that replay-expiry policy, so an old
outstanding event may again be eligible for projection. Reducing the retention
window affects the next invocation; increasing it cannot recreate deleted facts.

Database space management remains PostgreSQL operations. A bounded logical
delete does not promise immediate filesystem shrinkage or replace vacuum/storage
planning. [ADR-0018](../adr/ADR-0018-bounded-operational-data-lifecycle.md) owns the
accepted lifecycle and concurrency semantics.

### One-time proofs

The application removes proofs 30 days (PROPOSED) after they expired, every hour, in batches of 500 and at most 10,000
rows per table and pass. A backlog of a million rows therefore takes about four days; watch
`orderhub.users.proof.purge.rows`, `orderhub.customers.proof.purge.rows` and `orderhub.workforce.proof.purge.rows`, and
the `outcome="failure"` counts of the matching `*.proof.purge` meters. After a proof is removed, a retry with its
`operationId` is a new request.

### Erasing a person

Order for the first use: migrate, update every replica, and only then erase. The previous version does not know the
`ERASED` evidence.

1. End every membership of the person and revoke every administrative grant through the normal operations. The command
   refuses while one is left; the last governor of a Tenant must be replaced first.
2. Run `erase-person` with the schema owner credential, sending on standard input one line with the `userId`, or two
   lines with issuer and subject. [`infra/kubernetes/erasure`](../../infra/kubernetes/erasure/job.yaml) is an example.
3. Keep the receipt: `userId`, date and counts. Then delete the finished Job. Applying the same manifest while it exists
   starts nothing, so each person needs a Job of its own.
4. To erase the same person again, after a restore, use the `userId`: once erased, the pair is free, and the same pair that
   signs in again is a new person with no access.

Results: `ERASED`, `UNKNOWN_PERSON`, `MEMBERSHIP_NOT_ENDED`, `ADMINISTRATIVE_GRANT`, `INVALID_INPUT`,
`PERSISTENCE_FAILURE`. Only `ERASED` changes anything.

**After restoring a backup**, before opening traffic, run the command again with the `userId` of every receipt issued
after the restored instant. Keep the receipts outside the database.

### Tables that only grow

Order idempotency records have no term. Measure them with:

```sql
SELECT c.reltuples::bigint AS approximate_rows, pg_size_pretty(pg_total_relation_size(c.oid)) AS total_size
FROM pg_class c WHERE c.oid = 'orders.order_request_idempotency'::regclass;
```

Estimate from the column widths, not measured: about 250 bytes per row and 100 per index entry, so roughly 0.4 GB per
million Orders.

## Logs and metrics

The application has no request-body logger and no access log. Do not enable SQL
bind values, bearer headers or payload logging as a routine diagnostic step.

### What leaves the process

| Signal | Where | Condition |
| --- | --- | --- |
| Logs | Console, ECS JSON (text under the development profile) | Always; never sent over OTLP. |
| Metrics | `<ORDERHUB_OTLP_ENDPOINT>/v1/metrics`, once a minute | Only with an endpoint. |
| Traces | `<ORDERHUB_OTLP_ENDPOINT>/v1/traces`, the sampled fraction | Only with an endpoint. |

Each send is given up after 2.5 seconds, the trace queue is bounded, and a collector
that is down does not delay or fail a request: what cannot be sent is lost. The
sampled fraction is `ORDERHUB_TRACE_SAMPLING_RATIO`; a caller's `traceparent` gives
the trace id, not the decision.

Besides the meters below, the framework meters (HTTP server, JVM, connection pool,
executors) are sent. Labels of all meters come from a closed list; `uri` is the route
template. Spans and structured logs carry exception classes, never messages; a stack
trace adds only the SQLSTATE of a database failure and the path of a file that cannot
be read.
A refusal to start begins with `APPLICATION FAILED TO START` and gives the reason in
the words of the service, never in those of a library.

### Events to search for during an incident

Each line has the code in `event.code` and, for a request, the trace id in `traceId`,
which finds the trace in the collector when it was sampled.

| `event.code` | Level | Meaning | Look next at |
| --- | --- | --- | --- |
| `access_denied` | WARN | A request was answered `403`. | `orderhub.authorization.decisions` |
| `authentication_unavailable` | WARN | A token could not be verified for the moment (`503`). | Issuer and database reachability |
| `transient_failure` | WARN | A database failure answered with a retryable `503`. | Pool meters, lock waits |
| `unexpected_failure` | ERROR | A request was answered `500`. | Exception classes and lines of the line |
| `projection_failed` | ERROR | A workforce projection failed; its publication stays. | [Durable internal publications](#durable-internal-publications) |
| `cleanup_failed` | ERROR | A housekeeping batch failed. | [Analytical housekeeping](#analytical-housekeeping) |

Micrometer records these application meters:

| Meter | Kind / bounded dimensions | Interpretation |
| --- | --- | --- |
| `orderhub.orders.create.allocation` | Counter; `outcome`: `fully_allocated`, `partially_backordered`, `fully_backordered` | New successful Orders only; exact replay does not count another allocation. |
| `orderhub.orders.create.failure` | Counter; `reason`: `catalog_item_unavailable`, `insufficient_inventory`, `price_rejected`, `lock_timeout`, `deadlock`, `transient_database`, `technical_failure` | Create-use-case failures; expected idempotency protocol conflicts use their own meter. |
| `orderhub.orders.transaction.duration` | Timer; no application tags | Time inside the application-owned transaction wrapper, including failed execution. |
| `orderhub.orders.idempotency` | Counter; `outcome`: `first_execution`, `replay`, `fingerprint_conflict`, `in_progress_conflict`, `technical_failure` | Idempotency-boundary events; acquisition is not proof the later Order transaction committed. |
| `orderhub.authorization.decisions` | Counter; `decision`, `persona`, `permission`, `reason` from closed enums | Current authorization decisions. Reasons: `ELIGIBLE`, `POLICY_DENIED`, `UNSUPPORTED_PERSONA`, `PERSISTENCE_FAILURE`. |
| `orderhub.analytics.workforce.authority.change.projections` | Counter; `result`: `projected`, `ignored`, `failed` | Listener outcome recorded on transaction completion. `ignored` includes unsupported analytical vocabulary and, when enabled, already-expired replay. |
| `orderhub.analytics.housekeeping.executions` | Counter; fixed `dataset=workforce_authority_change_facts`, `outcome=success/failure` | One bounded scheduled invocation. |
| `orderhub.analytics.housekeeping.rows.deleted` | Counter; same fixed dataset | Rows deleted by the bounded housekeeping operation. |

No Tenant, User, Staff, Customer, Order, Variant, subject, correlation,
idempotency-key or fingerprint value is a meter label. Counters are process
telemetry, not durable audit/accounting records. The application does not expose
`/actuator/metrics` or `/actuator/prometheus`. Sending signals does not by itself
establish monitoring or alert delivery; the collector and what reads it belong to
the deployment.

## Backup, restore and retained state

The deployment owner must provide PostgreSQL backups, access control, encryption,
retention, recovery objectives and restore testing. No production backup job or
RPO/RTO is implemented by this repository. An image, B44 schema snapshot, schema
dump or disposable fixture is not a backup of business state.

Back up a transactionally consistent database using the deployment's approved
PostgreSQL tooling, including all application schemas, `public.event_publication`
and Flyway history. Preserve database roles/privileges and external configuration
through the environment's corresponding protected procedures. Do not back up
only Orders while omitting its idempotency or Inventory/identity state.

Before relying on a backup, restore it into an isolated target and verify the
matching application artifact, Flyway validation, relevant business invariants,
readiness, authentication, and pending-publication recovery. Keep that exercise
away from active clients and from the original database. Record the observed
restore outcome without extracting sensitive rows into ordinary reports.

A rollback or restore must reconcile the application/schema pair and any work
accepted after the backup point. Restore is not a reason to change accepted
migration checksums, free durable idempotency keys or discard recovery records.
Follow the [migration guide](migrations.md) for immutable history, B44 fresh
installation and forward-only evolution.

Platform design/evidence remains in
[ADR-0004](../adr/ADR-0004-containerized-development-and-runtime-platform.md) and
[ADR-0005](../adr/ADR-0005-postgresql-persistence-and-transaction-boundaries.md).
Their historical experiments describe the tested environment at that checkpoint;
they are not current production availability promises.
