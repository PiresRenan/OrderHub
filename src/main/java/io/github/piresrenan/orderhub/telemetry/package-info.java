/**
 * Owns what the application sends about itself: the OTLP export of metrics and traces, the closed list of metric
 * labels and the trace context accepted from a caller.
 *
 * <p>It also owns what the application logs: the closed list of events, which other modules record, the ECS console
 * without exception messages and the uniform answer to a failure nothing else answered.</p>
 *
 * <p>The module depends on no other module.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {})
package io.github.piresrenan.orderhub.telemetry;
