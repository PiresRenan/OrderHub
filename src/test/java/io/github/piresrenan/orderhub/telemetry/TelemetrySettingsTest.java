package io.github.piresrenan.orderhub.telemetry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.samplers.SamplingDecision;

/**
 * Why: a wrong address must stop the start and name its key, and the caller must not decide what is sampled.
 * Covers: the accepted and refused collector addresses, the settings without an address and the sampling of a
 * request whose caller set the sampled flag.
 * Prevents: telemetry sent in clear text or to a path of someone's choosing, and a caller driving the cost (#73).
 */
class TelemetrySettingsTest {

    private static MockEnvironment processed(String endpoint) {
        var environment = new MockEnvironment();
        environment.setProperty(TelemetryEnvironmentPostProcessor.ENDPOINT, endpoint);
        new TelemetryEnvironmentPostProcessor().postProcessEnvironment(environment, new SpringApplication());
        return environment;
    }

    @Test
    void withoutAnAddressBothExportsAreOff() {
        var environment = processed("");

        assertThat(environment.getProperty("management.otlp.metrics.export.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("management.tracing.export.otlp.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("management.otlp.metrics.export.url")).isNull();
    }

    @Test
    void theSignalPathsAreAddedToTheRootAddress() {
        for (var root : List.of("https://otel-collector:4318", "https://otel-collector:4318/")) {
            var environment = processed(root);

            assertThat(environment.getProperty("management.otlp.metrics.export.url"))
                    .isEqualTo("https://otel-collector:4318/v1/metrics");
            assertThat(environment.getProperty("management.opentelemetry.tracing.export.otlp.endpoint"))
                    .isEqualTo("https://otel-collector:4318/v1/traces");
        }
        assertThat(processed("http://127.0.0.1:4318").getProperty("management.otlp.metrics.export.enabled"))
                .isEqualTo("true");
    }

    @Test
    void anUnsafeAddressIsRefusedNamingTheKeyAndNotTheValue() {
        for (var value : List.of("http://otel-collector:4318", "https://user:synthetic-secret@otel-collector:4318",
                "https://otel-collector:4318/v1/metrics", "https://otel-collector:4318?token=synthetic-secret",
                "https://otel-collector:4318#synthetic-secret", "ftp://otel-collector", "otel-collector:4318",
                "https://synthetic secret")) {
            assertThatThrownBy(() -> processed(value)).as(value).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("ORDERHUB_OTLP_ENDPOINT").hasMessageNotContaining("synthetic");
        }
    }

    @Test
    void aSampledCallerDoesNotForceTheSampling() {
        var parent = SpanContext.createFromRemoteParent("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331",
                TraceFlags.getSampled(), TraceState.getDefault());
        var sampler = new TelemetryConfiguration().traceSampler(0);

        var result = sampler.shouldSample(Context.root().with(Span.wrap(parent)), parent.getTraceId(), "request",
                SpanKind.SERVER, io.opentelemetry.api.common.Attributes.empty(), List.of());

        assertThat(result.getDecision()).isEqualTo(SamplingDecision.DROP);
        assertThatThrownBy(() -> new TelemetryConfiguration().traceSampler(1.5))
                .hasMessageContaining("ORDERHUB_TRACE_SAMPLING_RATIO");
    }
}
