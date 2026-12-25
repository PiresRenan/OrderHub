package io.github.piresrenan.orderhub.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import org.junit.jupiter.api.Test;

/**
 * Why: spans leave the process, and a database message may carry the values of a row.
 * Covers: a failed span with an exception event and a status description.
 * Prevents: an exception message or stack trace reaching the collector (#73).
 */
class MessageFreeSpanExporterTest {

    private static final String CANARY = "canary-row-value";

    @Test
    void theTypeOfAnExceptionIsSentButNotItsMessageNorItsStackTrace() {
        List<SpanData> sent = new ArrayList<>();
        try (var provider = SdkTracerProvider.builder().setSampler(Sampler.alwaysOn())
                .addSpanProcessor(SimpleSpanProcessor.create(new MessageFreeSpanExporter(collector(sent)))).build()) {
            var span = provider.get("test").spanBuilder("operation").startSpan();
            span.recordException(new IllegalStateException(CANARY));
            span.setStatus(StatusCode.ERROR, CANARY);
            span.end();
        }

        assertThat(sent).singleElement().satisfies(span -> {
            assertThat(span.getStatus().getStatusCode()).isEqualTo(StatusCode.ERROR);
            assertThat(span.getStatus().getDescription()).isEmpty();
            assertThat(span.getEvents()).singleElement().satisfies(event ->
                    assertThat(event.getAttributes().asMap().keySet()).extracting(AttributeKey::getKey)
                            .containsExactly("exception.type"));
        });
    }

    private static SpanExporter collector(List<SpanData> sent) {
        return new SpanExporter() {
            @Override
            public CompletableResultCode export(Collection<SpanData> spans) {
                sent.addAll(spans);
                return CompletableResultCode.ofSuccess();
            }

            @Override
            public CompletableResultCode flush() {
                return CompletableResultCode.ofSuccess();
            }

            @Override
            public CompletableResultCode shutdown() {
                return CompletableResultCode.ofSuccess();
            }
        };
    }
}
