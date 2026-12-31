# Runtime configuration reference

This reference describes the committed OrderHub configuration and its explicit
Java binding contracts. Values are operational safeguards, not load-derived
capacity claims. The source of shared defaults is
[`application.properties`](../../src/main/resources/application.properties);
[`application-dev.properties`](../../src/main/resources/application-dev.properties)
changes documentation exposure only.

In the tables, **policy** means a nonsecret application safeguard, **environment**
means deployment-specific configuration that can reveal infrastructure or trust
topology, and **secret** means a value that must never be committed or logged.
A default in the shared file satisfies a required Java binding; removing that
file/property is different from leaving an ordinary deployment override unset.

Use an environment-owned Spring configuration file or the existing environment
contracts below. Preserve duration units (`ms`, `s`, `m`, `h`, `d`) explicitly.
Review the effective configuration of the artifact being deployed; rendering a
Compose file does not prove that the application consumed a value.

## Database, authentication and environment inputs

| Property | Type / classification | Required / default | Validity and failure behavior |
| --- | --- | --- | --- |
| `spring.datasource.url` | JDBC URL / environment | Required; no product default | Must reach the intended PostgreSQL database; missing/invalid configuration or failed migration prevents startup. |
| `spring.datasource.username` | String / environment | Required runtime contract; no default | The application account `orderhub_app` in a retained deployment and in Compose; the schema owner `orderhub_owner` only for the `migrate` command (Job `orderhub-migrate`, Secret `orderhub-database-migrator`). Authentication must succeed. |
| `spring.datasource.password` | String / secret | Required runtime contract; no default | Supply through environment secret management; one distinct secret per account. Authentication failure is not a fallback to another database or account. |
| `spring.flyway.enabled` | Boolean / policy | `true`; `false` under the `retained` profile and in Compose | When `false` the application does not migrate: at start it reads the Flyway history and refuses to start while a migration is pending or failed, naming the missing versions. A schema newer than the application is accepted (the previous version during a rollout). The `migrate` command always migrates. See [Migrations](migrations.md). |
| `spring.flyway.locations` | Location list / policy | `classpath:db/migration,classpath:db/baseline` | Keep both runtime locations. The versioned-only location is deliberate in historical migration tests, not the deployment configuration. |
| `spring.flyway.postgresql.transactional-lock` | Boolean / `false` | Keep `false`. Flyway's default lock is an open transaction that a `CREATE INDEX CONCURRENTLY` waits for, so the build would wait for the migrator itself. A session-level advisory lock still makes two migrators wait for each other ([migrations](migrations.md)). |
| `orderhub.security.jwt.issuer` | Exact string / environment | Required; no default | Null/blank rejects startup. Identity matching preserves the supplied value exactly. |
| `orderhub.security.jwt.audience` | Exact string / environment | Required; no default | Null/blank rejects startup; tokens for another audience are rejected. |
| `orderhub.security.jwt.jwk-set-uri` | URI string / environment | Required; no default | Null/blank rejects startup. Configure a trusted, reachable JWK endpoint. A nonblank value alone does not prove reachability. `https` anywhere; plain `http` only to loopback (`localhost`, `127.0.0.0/8`, `[::1]`), any other `http` address rejects startup. In the image the endpoint must offer TLS 1.3 with `SecP384r1MLKEM1024` or `MLKEM1024`; for an issuer that does not, see [Transport profile](README.md#transport-profile). |
| `orderhub.security.jwt.token-profile` | `GENERIC` / `COGNITO` | Required; no default | Omission rejects startup. Cognito requires access purpose, HTTPS resource audience and an allowed `client_id`. Environment: `ORDERHUB_SECURITY_JWT_TOKEN_PROFILE`. Invalid enum values reject binding. Every profile requires expiry. |
| `orderhub.security.jwt.algorithms` | List from the closed set `ML-DSA-87`, `RS256` | Required; no default | Environment: `ORDERHUB_SECURITY_JWT_ALGORITHMS`, comma-separated. Empty, unknown or repeated entries reject startup. The algorithm of a token is never taken from the token: a header naming another algorithm is refused. |
| `orderhub.security.jwt.additional-issuers[n].algorithms` | Same | Required per issuer | Each issuer declares its own list; none is inherited. |
| `server.max-http-request-header-size` | `16KB` | Set in the packaged properties: an ML-DSA-87 signature is 4627 bytes, so the token alone is about 7 KB. |
| `orderhub.security.jwt.allowed-client-ids` | Exact App Client ID list | Empty | Required non-empty for `COGNITO`; rejected for `GENERIC`. Environment: `ORDERHUB_SECURITY_JWT_ALLOWEDCLIENTIDS`, comma-separated. Admits an App Client only; never an audience fallback or business authority. |
| `orderhub.security.jwt.additional-issuers[n].allowed-client-ids` | Indexed exact list | Empty | Same rules per issuer; each issuer uses only its own list. Environment example: `ORDERHUB_SECURITY_JWT_ADDITIONALISSUERS_0_ALLOWEDCLIENTIDS`. |
| `orderhub.security.jwt.additional-issuers[n].token-profile` | `GENERIC` / `COGNITO` | Required per issuer | Omission rejects startup. Mixed provider migration keeps independent policies. Indexed environment example: `ORDERHUB_SECURITY_JWT_ADDITIONALISSUERS_0_TOKENPROFILE`. |
| `orderhub.security.cors.allowed-origins` | Exact origin list | Empty | Environment: `ORDERHUB_SECURITY_CORS_ALLOWED_ORIGINS`, comma-separated. HTTPS or literal HTTP loopback only; no path, wildcard, userinfo, query, fragment or duplicates. Omit scheme-default ports (`:443`/`:80`); browsers omit them and explicit defaults reject startup. |
| `orderhub.security.jwt.additional-issuers[n].issuer` | Indexed string / environment | Optional list; empty by default | Each configured provider requires both fields. Duplicate issuers, including the primary issuer, reject composition. |
| `orderhub.security.jwt.additional-issuers[n].jwk-set-uri` | Indexed URI string / environment | Required for each additional issuer | No discovery or caller-selected endpoint; each decoder shares the primary audience policy. Same `https`/loopback rule as the primary endpoint. |
| `orderhub.security.jwt.key-fetch.connect-timeout` | Duration | `1s` | Time to connect to a key endpoint. Must be positive; with the response timeout it may not exceed 5 seconds, otherwise startup is rejected. The whole fetch, connection included, is held to the sum of both (3.5 s by default). |
| `orderhub.security.jwt.key-fetch.response-timeout` | Duration | `2500ms` | Time added to the connect timeout to bound the whole fetch, headers and body included. Same validation. A key response is cut at 64 KiB, only status `200` is accepted and redirects are never followed. |
| `spring.profiles.active` | Profile list / environment | No product production profile is required | `retained` (set by the Kubernetes base) enables the mandatory HTTPS listener ([ADR-0023](../adr/ADR-0023-retained-https-transport-boundary.md)). `dev` enables documentation properties. Anonymous documentation also requires absence of `prod`, `production`, `staging` and `pre-release`. |
| `server.port` | Port / environment | `8080` plaintext without a profile (local/Compose); `8443` HTTPS under `retained` | Keep Service/container mappings aligned if changed. |
| `server.ssl.bundle` / `spring.ssl.bundle.pem.orderhub-server.*` | SSL bundle / `retained` profile | `orderhub-server`, PEM from `file:/etc/orderhub/tls/tls.crt` and `tls.key` | Deployment-owned `orderhub-tls` Secret. Missing or unreadable material rejects startup; there is no HTTP fallback. Hot reload is not enabled: rotate with Secret update plus rolling restart. |
| `spring.ssl.bundle.pem.orderhub-server.options.enabled-protocols`, `...options.ciphers` | SSL bundle options / `retained` profile | `TLSv1.3`; `TLS_AES_256_GCM_SHA384` | The listener offers TLS 1.3 and one cipher suite. Do not widen them: the retained profile reads what Tomcat enabled and refuses to start otherwise. |
| `-Djdk.tls.namedGroups`, `-Djdk.tls.client.protocols`, `-Djdk.tls.client.cipherSuites`, `-Djdk.tls.server.cipherSuites`, `-Djdk.tls.client.SignatureSchemes`, `-Djdk.tls.server.SignatureSchemes` | JVM properties / `ENTRYPOINT` of the image | `MLKEM1024,SecP384r1MLKEM1024`; `TLSv1.3`; `TLS_AES_256_GCM_SHA384` twice; `ecdsa_secp384r1_sha384` twice | The transport profile of every connection the JVM opens or accepts: the listener, the key retrieval and the database. They are in the `ENTRYPOINT`, so the `migrate` and first-operator commands run with them too. The retained profile reads the effective values and refuses to start when one is missing or wider. The JDK offers the hybrid group `SecP384r1MLKEM1024` today; the pure `MLKEM1024` group is used when the JDK enables it. |
| `spring.datasource.url` (retained) | JDBC URL / environment | Required | Under `retained` the URL must set `sslmode=verify-full` and `channelBinding=require`, and `sslrootcert` must name the authority of the database certificate (the Kubernetes base mounts it from the `orderhub-database-ca` Secret at `/etc/orderhub/database-ca/ca.crt`). `sslfactory`, `sslfactoryarg` and `sslhostnameverifier` are refused, because they replace that verification. The `migrate` and first-operator commands are refused in the same way. The server certificate must be ECDSA on P-384 for the host name in the URL. Otherwise the application does not start; the message names the setting and its expected value, never the URL. |
| `server.address` | Bind address / environment | Shared file leaves framework binding unchanged | Compose publishes HTTP on host loopback. The explicit development launcher forces `127.0.0.1`. |

Sources: [JWT properties](../../src/main/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/JwtResourceServerProperties.java),
[provider overlap](../../src/main/java/io/github/piresrenan/orderhub/security/adapter/in/authentication/jwt/AdditionalJwtTrustProperties.java),
[Security composition](../../src/main/java/io/github/piresrenan/orderhub/security/SecurityConfiguration.java)
and [migration procedure](migrations.md).

The committed launcher contracts are:

| Surface | Inputs / behavior |
| --- | --- |
| Packaged application | `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` (the application account); the `migrate` argument takes the same three variables with the schema owner account; `ORDERHUB_SECURITY_JWT_ISSUER`, `ORDERHUB_SECURITY_JWT_AUDIENCE`, `ORDERHUB_SECURITY_JWT_JWK_SET_URI`, `ORDERHUB_SECURITY_JWT_TOKEN_PROFILE`, `ORDERHUB_SECURITY_JWT_ALGORITHMS`; `ORDERHUB_SECURITY_JWT_ALLOWEDCLIENTIDS` for Cognito. |
| Compose | Requires `ORDERHUB_DB_NAME`, `ORDERHUB_DB_USER`, `ORDERHUB_DB_PASSWORD` (the PostgreSQL administrator), `ORDERHUB_DB_OWNER_PASSWORD`, `ORDERHUB_DB_APP_PASSWORD` and the five JWT variables including `ORDERHUB_SECURITY_JWT_TOKEN_PROFILE` and `ORDERHUB_SECURITY_JWT_ALGORITHMS`; constructs datasource settings for the internal `postgres` service. `ORDERHUB_HTTP_PORT` defaults to `8080`. |
| Compose image metadata | Optional `ORDERHUB_APP_VERSION=1.0.0` and `ORDERHUB_VCS_REF=development` supply build labels; they do not select an application feature or release. |
| Kubernetes | Required `orderhub-tls` Secret (`kubernetes.io/tls`, keys `tls.crt`, `tls.key`) mounted read-only at `/etc/orderhub/tls`; required `orderhub-database-ca` Secret (key `ca.crt`, the authority of the database certificate) mounted at `/etc/orderhub/database-ca` in the application and in the migration Job; required `orderhub-database` Secret keys `url`, `username`, `password` (the application account) and, for the migration Job, `orderhub-database-migrator` with the same keys (the schema owner); required `orderhub-security` ConfigMap containing the JWT environment variables; `orderhub-runtime-config` supplies parser/Orders limits. |
| Disposable development launcher | Owns a new PostgreSQL Testcontainer and ephemeral loopback issuer; forces their connection/trust values. It does not consume `.env` or connect to an operator database. |

The [synthetic `.env.example`](../../.env.example) documents the Compose contract.
Synthetic health-smoke JWT settings are not a usable external identity provider.
Use the [development launcher](../development/local-runtime.md) for authenticated
business examples. Do not put credentials inside a JDBC URL or run unrestricted
configuration dumps when collecting incident evidence. Compose forwards the
required token-profile plus optional allowed-client-ID and CORS variables; Kubernetes loads them from the existing
`orderhub-security` ConfigMap. See [Cognito and frontend integration](../integration/README.md).

## HTTP and JSON safeguards

All entries in this section are **policy**, supplied in the shared configuration.

| Property | Type / default | Accepted values and effect |
| --- | --- | --- |
| `spring.jackson.deserialization.fail-on-unknown-properties` | Boolean / `true` | Unknown JSON fields are rejected. Keep `true` for the admitted contract. |
| `spring.jackson.deserialization.accept-float-as-int` | Boolean / `false` | Prevents floating-point coercion into integral Java fields; exact numeric adapter conversion has its own checks. |
| `spring.jackson.read.strict-duplicate-detection` | Boolean / `true` | Repeated JSON object property names are rejected. |
| `spring.mvc.problemdetails.enabled` | Boolean / `true` | Enables supported Spring MVC Problem Details; owner/security adapters retain their specific error contracts. |
| `spring.jackson.factory.constraints.read.max-document-length` | Long / `1048576` | Technical stream-length limit, 1 MiB for the byte-backed HTTP parser. Use a positive value. Alias: `ORDERHUB_JSON_MAX_DOCUMENT_LENGTH`. |
| `spring.jackson.factory.constraints.read.max-nesting-depth` | Integer / `64` | Maximum JSON object/array depth. Negative values reject builder configuration; zero permits no nested structures. Use a positive operational limit. Alias: `ORDERHUB_JSON_MAX_NESTING_DEPTH`. |
| `spring.jackson.factory.constraints.read.max-token-count` | Long / `100000` | Technical parser-token cap. Use a positive value. Alias: `ORDERHUB_JSON_MAX_TOKEN_COUNT`. |
| `orderhub.http.max-request-body-bytes` | Integer / `1048576` | Largest request body in bytes, between 1 and 2147483646. The bytes are counted while the body is read, so a body without `Content-Length` is cut too; a larger one returns 413 (`request-too-large`). The filter runs after authentication, and `spring.mvc.formcontent.filter.enabled` is `false`, so a request without a valid token never makes the server read its body. |
| `spring.servlet.multipart.enabled` | Boolean / `false` | The API takes JSON only: a multipart request is not parsed, and an operation with a body refuses it with 415. Keep `false`. |
| `orderhub.orders.http.max-items` | Integer / `1000` | Required by the controller; at least 1. More items return 413. Environment contract: `ORDERHUB_ORDERS_HTTP_MAX_ITEMS`. |

The three `ORDERHUB_JSON_*` variables are explicit placeholders in the shared
Jackson properties, so the Kubernetes values reach the actual parser. Canonical
Spring property overrides can still replace the whole property; do not configure
both forms with conflicting values.

Jackson 3.1.5 accepts a nonpositive document-length or token-count setting as
unlimited. OrderHub does not add a separate validator to reject that framework
behavior. Keep these limits positive; a successful startup is not proof that a
chosen override retains a cap. Parser limits are not a universal request-body
firewall, a commercial maximum, or an SLA. JSON streams and individual endpoints
also have different validation/error semantics.

## Transaction and proof lifetimes

These values are **policy**. Required fields already have the listed shared-file
defaults unless the table explicitly identifies a Java fallback.

| Property | Type / default | Bounds and failure behavior |
| --- | --- | --- |
| `orderhub.orders.transaction.timeout` | Duration / `5s` | Required; positive whole seconds, at most `2147483647s`. Invalid values reject binding/composition. Bounds the Order application transaction. |
| `orderhub.catalog.category-hierarchy.transaction.timeout` | Duration / `5s` | Same positive whole-second/int bounds; controls Category hierarchy mutation transactions. |
| `orderhub.orders.idempotency.acquisition-timeout` | Duration / `500ms` | Required; must convert to at least 1 millisecond without long overflow. Submillisecond fractions are truncated by `Duration.toMillis`. PostgreSQL also has its own supported `lock_timeout` range; very large Java-valid values need not be usable by the database. |
| `orderhub.catalog.administration.transaction-timeout-seconds` | Integer seconds / Java fallback `5` | At least 1; smaller values reject composition. |
| `orderhub.inventory.administration.transaction-timeout-seconds` | Integer seconds / Java fallback `5` | At least 1; smaller values reject composition. |
| `orderhub.workforce.staff-provisioning.intent-ttl` | Duration / `15m` | Required, positive; null/zero/negative rejects composition. No additional upper policy bound is implemented. |

The idempotency timeout applies only while claiming a durable create-Order key;
the adapter restores the previous PostgreSQL lock timeout before Catalog and
Inventory work. It is separate from the 5-second transaction limit and from
connection-pool waiting. Keep the acquisition window shorter than the total
transaction budget; the application does not enforce that cross-property
relationship.

Customer-account and external-identity link proofs expire after **15 minutes**,
set using PostgreSQL time in their repositories. They do not have configuration
keys. Several identity/membership/Staff/Customer composition boundaries use a
fixed **15-second** transaction timeout; the general Workforce audit/mutation
executor has no explicit timeout override. Do not infer one global timeout for
all routes. See the [security guide](../security/README.md) for proof semantics.

Binding authority: [Order timeout](../../src/main/java/io/github/piresrenan/orderhub/orders/config/OrderTransactionProperties.java),
[Category timeout](../../src/main/java/io/github/piresrenan/orderhub/catalog/config/CatalogCategoryHierarchyTransactionProperties.java),
[idempotency adapter](../../src/main/java/io/github/piresrenan/orderhub/orders/adapter/out/persistence/postgresql/PostgreSqlCreateOrderIdempotencyRepository.java)
and [Staff TTL](../../src/main/java/io/github/piresrenan/orderhub/workforce/config/StaffProvisioningProperties.java).

## Health and graceful shutdown

These are **policy** values. The operationally admitted values are narrower than
the full set Spring Boot supports.

| Property | Type / committed value | Operational consequence |
| --- | --- | --- |
| `management.endpoints.web.exposure.include` | Endpoint list / `health` | No HTTP metrics, environment, beans, loggers, shutdown or publication-recovery endpoint is exposed. |
| `management.endpoint.health.show-details` | Enum / `never` | Hides component topology and dependency details. |
| `management.endpoint.health.probes.enabled` | Boolean / `true` | Enables application availability probe groups. |
| `management.endpoint.health.group.readiness.include` | Contributor list / `readinessState,readinessDatabase` | Database failure makes the instance unready. |
| `management.endpoint.health.probes.add-additional-paths` | Boolean / `true` | `/livez` and `/readyz` share the application HTTP connector. |
| `spring.lifecycle.timeout-per-shutdown-phase` | Duration / `25s` | Budget per shutdown phase; Compose and Kubernetes allow 30 seconds before forced termination. |

The public allowlist is exactly `/livez`, `/readyz`, `/actuator/health`, plus the
separate documentation paths only in the admitted development profile. It is
not `/actuator/**`. Changing Actuator exposure alone does not widen that
security allowlist. Deployment probe intervals and resources are documented in
the [operations guide](README.md).

## Publication lifecycle and analytical housekeeping

All values are **policy**; the retention window is an environment-owned policy
decision, not a credential or a supplied legal duration.

| Property | Type / default | Bounds and failure behavior |
| --- | --- | --- |
| `spring.modulith.events.jdbc.schema-initialization.enabled` | Boolean / `false` | Keep false: Flyway owns the publication relation. |
| `spring.modulith.events.jdbc.schema` | Schema name / `public` | Matches V23/B44; do not redirect to another schema or mutable search path. |
| `spring.modulith.events.completion-mode` | Enum / `delete` | Successful publications are deleted; incomplete/failed ones remain recoverable. |
| `spring.modulith.events.republish-outstanding-events-on-restart` | Boolean / `true` | Startup republishes outstanding work at least once; no periodic recovery job or remote replay endpoint exists. |
| `orderhub.users.proof-purge.enabled`, `orderhub.customers.proof-purge.enabled`, `orderhub.workforce.proof-purge.enabled` | Boolean / `true` | Hourly removal of one-time proofs that expired 30 days ago (PROPOSED). The one-shot commands switch it off. |
| `orderhub.users.proof-purge.fixed-delay` and the `customers` and `workforce` equivalents | Duration / `1h` | Delay between passes of at most 10,000 rows. |
| `orderhub.analytics.housekeeping.enabled` | Boolean / `false` | Disabled unless explicitly chosen. Enabling requires a valid retention window. |
| `orderhub.analytics.housekeeping.retention-window` | Duration / absent | Positive when enabled; ignored while disabled. Very large positive values can exceed `Instant` arithmetic at execution and fail before deleting/projecting. |
| `orderhub.analytics.housekeeping.batch-size` | Integer / `100` | Inclusive 1–1000; invalid binding rejects startup. Checked even when disabled. |
| `orderhub.analytics.housekeeping.fixed-delay` | Duration / `1h` | Required positive delay; null/zero/negative rejects startup. Checked even when disabled. One invocation performs one bounded batch. |

The same retention policy excludes already-expired replay before analytical
subject mapping or fact persistence. Disablement stops scheduled cleanup and
expiry suppression; it does not restore deleted facts. Configure the same
retention policy on every replica. See [housekeeping operations](README.md#analytical-housekeeping)
and [binding validation](../../src/main/java/io/github/piresrenan/orderhub/analytics/config/AnalyticsHousekeepingProperties.java).

## Generated API documentation

These nonsecret **policy** controls govern documentation, not business access.
Keep the committed values unless deliberately reviewing the resulting exposure.

| Property | Type / shared default | Meaning |
| --- | --- | --- |
| `springdoc.api-docs.enabled` | Boolean / `false` | Generates/exposes `/v3/api-docs` only when enabled; `dev` sets true. |
| `springdoc.swagger-ui.enabled` | Boolean / `false` | Exposes Swagger UI assets only when enabled; `dev` sets true. |
| `springdoc.api-docs.version` | Enum / `OPENAPI_3_1` | Generates OpenAPI 3.1. |
| `springdoc.show-actuator` | Boolean / `false` | Keeps operational endpoints outside the generated business contract. |
| `springdoc.override-with-generic-response` | Boolean / `false` | Avoids automatically attributing every generic handler response to every operation. |
| `springdoc.writer-with-order-by-keys` | Boolean / `true` | Orders object keys for stable export/review. |
| `springdoc.swagger-ui.persist-authorization` | Boolean / `false` | Does not persist supplied bearer authorization across browser reloads. |
| `springdoc.swagger-ui.validator-url` | String / empty | No external Swagger validator configured. |
| `springdoc.swagger-ui.disable-swagger-default-url` | Boolean / `true` | Disables the example/default Swagger definition. |
| `springdoc.swagger-ui.tags-sorter` | Sort mode / `alpha` | Alphabetic tags. |
| `springdoc.swagger-ui.operations-sorter` | Sort mode / `alpha` | Alphabetic operations. |
| `springdoc.swagger-ui.doc-expansion` | Display mode / `none` | Collapsed operation groups. |

| Runtime | Default documentation | Authentication if documentation is enabled |
| --- | --- | --- |
| No profile, `prod`, `production`, `staging`, `pre-release` | Disabled | Ordinary internal-user bearer authentication. |
| `dev` alone | Enabled | Anonymous documentation only; business routes retain normal authentication. |
| `dev` combined with any excluded environment profile | `dev` properties may still enable docs | No anonymous documentation filter; normal bearer boundary remains. |

Profiles are not a sandbox. Do not deploy a production environment with `dev` to
obtain a documentation UI. When docs are deliberately enabled outside dev, an
unauthenticated browser cannot fetch the protected HTML/schema as though it had
already completed Swagger's in-page authorization flow. Prefer the approved
contract artifact or an authenticated client.

## Database connections and time limits

| Setting | Value | Meaning |
| --- | --- | --- |
| `ORDERHUB_DB_POOL_SIZE` (`orderhub.database.pool-size`) | `10`, from 2 to 50 | Connections of the application pool, per replica. |
| `spring.datasource.hikari.connection-timeout` | `2500` ms | A request waits at most this long for a connection, then receives a retryable `503`. Change it with `SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT`; the session limits below are not changed by `options`, in `spring.datasource.url` or in `spring.datasource.hikari.data-source-properties`: either one refuses the start. |
| `orderhub.database.lock-timeout` | `3s` | Session `lock_timeout`: longest wait for a lock. |
| `orderhub.database.statement-timeout` | `10s` | Session `statement_timeout`. |
| `orderhub.database.idle-in-transaction-timeout` | `15s` | Session `idle_in_transaction_session_timeout`. |
| `spring.transaction.default-timeout` | `15s` | Transaction without a timeout of its own. The order transaction keeps its own `5s`. |

The three session limits go in the PostgreSQL `options` of the application connections only; the `migrate` command
opens its own connection without them. They must grow in this order, lock wait, statement, idle session, and the
application refuses to start otherwise, naming the key. Order creation lowers `lock_timeout` for its first statement
and puts the session value back afterwards.

Readiness uses a pool of its own: one connection and a one second wait. A pool exhausted by traffic therefore
returns `503` to the requests while the replica stays in service.

Connection budget against the 100 connections of the reference database, with the application allowed 80: during a
rollout there are the replicas plus `maxSurge`, each with a pool and one readiness connection, plus the migration:
(2 + 1) x (10 + 1) + 2 = 35. A test reads the manifest and the default pool size and fails above 80.

## JVM memory

The image starts the JVM with `-XX:MaxRAMPercentage=50` and `-XX:+ExitOnOutOfMemoryError`. The JVM reads the memory
limit of the container, so with the `768Mi` limit of the base manifest the maximum heap is 384 MiB. The other half is
for metaspace, code cache, thread stacks, direct buffers and the TLS and database libraries, and for the `64Mi` memory
`emptyDir` of `/tmp`, which counts against the same limit. With a limit of `512Mi` a full heap did not fit, neither at
60% nor at 45%, and the kernel killed the container. If the heap
is ever exhausted the process exits at once instead of staying alive in a degraded state, and the orchestrator
restarts it; the other replicas keep serving. Change the percentage together with `limits.memory`, and record the
measurement that justifies it in [release-qualification.md](release-qualification.md). The same options apply to the
`migrate` and first-operator commands, which use the same entry point.

## Telemetry and structured logs

| Property | Environment | Default | Validity and failure behavior |
| --- | --- | --- | --- |
| `orderhub.telemetry.otlp-endpoint` | `ORDERHUB_OTLP_ENDPOINT` | Empty: nothing is sent | Root address of the collector, for example `https://otel-collector:4318`. `https`, or `http` only to `localhost`, `127.0.0.1` or `[::1]`; no user information, path, query or fragment. Anything else rejects startup and names the key. The server certificate is verified with the trust of the JVM. |
| `orderhub.telemetry.trace-sampling-ratio` | `ORDERHUB_TRACE_SAMPLING_RATIO` | `0.1` | From 0 to 1, else startup is rejected. |
| `logging.structured.format.console` | | `ecs`; empty under the `dev` profile | Exception messages are excluded and stack traces carry classes and lines only. |

The rest is **policy**, fixed in `application.properties`. There are no OTLP logs.

| Property | Value | Purpose |
| --- | --- | --- |
| `spring.application.name` | `orderhub` | Service name of the signals and the logs. |
| `management.otlp.metrics.export.step` | `1m` | One send of metrics a minute. |
| `management.otlp.metrics.export.connect-timeout` | `500ms` | Bound of one metrics send, with the read timeout. |
| `management.otlp.metrics.export.read-timeout` | `2s` | Same. |
| `management.opentelemetry.tracing.export.otlp.connect-timeout` | `500ms` | Bound of the connection for one trace send. |
| `management.opentelemetry.tracing.export.otlp.timeout` | `2500ms` | Bound of one trace send. |
| `management.opentelemetry.tracing.export.timeout` | `2500ms` | Bound of one export of the trace queue. |
| `management.opentelemetry.tracing.export.max-queue-size` | `2048` | Spans waiting to be sent; more are dropped. |
| `management.logging.export.otlp.enabled` | `false` | Logs stay on the console. |
| `management.opentelemetry.map-environment-variables` | `false` | `OTEL_*` variables are not mapped to Spring settings. |
| `management.tracing.baggage.enabled` | `false` | The baggage of a caller is ignored. |
| `management.observations.enable.spring.security` | `false` | No spans or labels naming security framework classes. |
| `logging.structured.json.exclude` | `error.message` | Exception messages stay out of the structured console. |
| `management.health.db.enabled` | `false` | Readiness asks the database through a connection of its own, not through the default indicator. |

## Logging and inherited infrastructure defaults

The six committed logger overrides are **policy**:

| Property | Value | Purpose |
| --- | --- | --- |
| `logging.level.org.springframework.boot.jdbc.health.DataSourceHealthIndicator` | `ERROR` | Suppresses expected health JDBC exception chains. |
| `logging.level.com.zaxxer.hikari.pool.PoolBase` | `ERROR` | Suppresses connection-validation implementation details. |
| `logging.level.com.zaxxer.hikari.pool.HikariPool` | `WARN` | Avoids ordinary concrete connection startup details. |
| `logging.level.org.flywaydb.core.FlywayExecutor` | `WARN` | Avoids the startup JDBC URL discovery log. |
| `logging.level.com.zaxxer.hikari.pool.ProxyConnection` | `ERROR` | Suppresses broken-connection cleanup exception chains. |
| `logging.level.org.springframework.web` | `INFO` | Its `DEBUG` lines print request and response bodies; this holds when only `org.springframework` is set to `DEBUG`. |

OrderHub sets the Hikari pool and the database session limits (next section) and does not override Tomcat
thread/connection sizing. The following are **resolved dependency defaults**, verified from HikariCP 7.1.0
`HikariConfig` and Spring Boot 4.2.1 Tomcat configuration metadata; the last line, the
public key cache, is ours. They are not tested production capacity.

| Inherited setting | Default without environment/JVM override | Interpretation |
| --- | --- | --- |
| `spring.datasource.hikari.maximum-pool-size` | `10` | Set to `ORDERHUB_DB_POOL_SIZE` (default `10`, from 2 to 50). Per application pool, not across all replicas. |
| `spring.datasource.hikari.minimum-idle` | Maximum pool size | Defaults to the fixed-size pool behavior. |
| `spring.datasource.hikari.connection-timeout` | `30000` milliseconds | Set to `2500`. Wait for a pool connection; not the Order transaction timeout. |
| `spring.datasource.hikari.validation-timeout` | `5000` milliseconds | Pool connection validation. |
| `spring.datasource.hikari.idle-timeout` | `600000` milliseconds | Does not retire below minimum idle; no shrinking at the default fixed size. |
| `spring.datasource.hikari.max-lifetime` | `1800000` milliseconds | Connection lifetime policy. |
| `spring.datasource.hikari.keepalive-time` | `120000` milliseconds | Pool keepalive policy. |
| `server.tomcat.threads.max` / `.min-spare` | `200` / `10` | Platform-thread worker settings; not applicable if virtual threads are enabled. |
| `server.tomcat.max-connections` / `.accept-count` | `8192` / `100` | Connector connections and accept backlog. |
| `server.tomcat.accesslog.enabled` | `false` | No access log enabled by the application. |
| Public key cache | 5 minutes, refreshed ahead; 1 hour of tolerance with the issuer down; one fetch per 30 seconds after a success, per 5 seconds after a failure | Fixed in code ([ADR-0029](../adr/ADR-0029-token-algorithms-key-retrieval-and-transport-profile.md)). With no keys and the issuer down, requests get `503` with `Retry-After`; an unknown `kid` with keys held is `401`. |

The repository does not set `server.tomcat.connection-timeout`; no application
value is claimed for it. There is no permissive CORS default or body logging. The bounded
[qualification experiment](release-qualification.md) measures pool contention
and recovery without establishing production capacity. Use the
[operations procedure](README.md) to assess these boundaries
before changing inherited defaults. Framework setters may reject or normalize
invalid tuning values; they are not a replacement for checking the effective
runtime configuration.
