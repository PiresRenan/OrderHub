package io.github.piresrenan.orderhub.telemetry;

import java.util.Collection;
import java.util.List;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.DelegatingSpanData;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import io.opentelemetry.sdk.trace.export.SpanExporter;

/**
 * Removes exception messages and stack traces from spans before they leave: a database message may carry the values
 * of a row. The exception type stays.
 */
final class MessageFreeSpanExporter implements SpanExporter {

    private static final AttributeKey<String> MESSAGE = AttributeKey.stringKey("exception.message");
    private static final AttributeKey<String> STACK_TRACE = AttributeKey.stringKey("exception.stacktrace");

    private final SpanExporter delegate;

    MessageFreeSpanExporter(SpanExporter delegate) {
        this.delegate = delegate;
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> spans) {
        return delegate.export(spans.stream().map(MessageFreeSpanExporter::withoutMessages).toList());
    }

    static SpanData withoutMessages(SpanData span) {
        List<EventData> events = span.getEvents().stream()
                .map(event -> EventData.create(event.getEpochNanos(), event.getName(), attributes(event.getAttributes()),
                        event.getTotalAttributeCount()))
                .toList();
        var status = StatusData.create(span.getStatus().getStatusCode(), "");
        return new DelegatingSpanData(span) {
            @Override
            public List<EventData> getEvents() {
                return events;
            }

            @Override
            public StatusData getStatus() {
                return status;
            }
        };
    }

    private static Attributes attributes(Attributes attributes) {
        return attributes.toBuilder().remove(MESSAGE).remove(STACK_TRACE).build();
    }

    @Override
    public CompletableResultCode flush() {
        return delegate.flush();
    }

    @Override
    public CompletableResultCode shutdown() {
        return delegate.shutdown();
    }
}
