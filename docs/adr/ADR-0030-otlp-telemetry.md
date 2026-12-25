# ADR-0030 — Telemetry over OTLP

Status: ACCEPTED.

Task: OH-038, issue [#73](https://github.com/PiresRenan/OrderHub/issues/73).

## Context

The application recorded meters that left the process nowhere, had no tracing and wrote plain text logs. An operator
could not see a failure without access to the process.

## Decision

1. **Send, do not scrape.** Metrics and traces are sent over OTLP/HTTP to a collector named by one root address.
   No metrics route or management port is opened, so there is nothing to protect or hide. Without an address nothing
   is sent. Logs go to the console only, as ECS JSON.
2. **OTLP, not Prometheus.** One protocol carries both signals, and the other components of the product use it.
3. **The JDK HTTP client.** The OkHttp sender is excluded, so the transport profile and trust of the JVM
   ([ADR-0029](ADR-0029-token-algorithms-key-retrieval-and-transport-profile.md)) apply to the export too.
4. **The sampling is ours.** `traceparent` continues the trace of the caller, but its sampled flag does not decide,
   and `baggage` and `tracestate` are ignored: a header proves no identity and must not drive cost.
5. **Closed vocabularies.** Metric labels and log events come from closed lists. Spans and structured logs carry no
   exception message, because a database message may hold the values of a row. A structured stack trace adds only the
   SQLSTATE of a database failure and the path that a `FileSystemException` carries, which quote no data. A
   refusal to start is reported with the text of the exceptions that the service itself creates, never of a library,
   because without it the operator cannot tell which setting to correct.

## Consequences

- A deployment needs a collector and its network rule; the manifests do not include one.
- The uniform `500` keeps the security headers, and a client that disconnects is not logged as a failure.
- A metric label outside the list is discarded until the list is changed.
- Diagnosing a failure starts from the exception classes and lines, not from messages.
