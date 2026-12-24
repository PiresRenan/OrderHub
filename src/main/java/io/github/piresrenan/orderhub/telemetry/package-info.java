/**
 * Owns what the application sends about itself: the OTLP export of metrics and traces, the closed list of metric
 * labels and the trace context accepted from a caller.
 *
 * <p>The module depends on no other module.</p>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {})
package io.github.piresrenan.orderhub.telemetry;
