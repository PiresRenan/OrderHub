package io.github.piresrenan.orderhub.telemetry;

import java.util.Collection;

import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import io.opentelemetry.context.propagation.TextMapSetter;

/**
 * W3C trace context only: {@code traceparent} continues the caller's trace and {@code tracestate} is not read. An
 * invalid {@code traceparent} starts a new trace.
 */
final class CallerTraceContextPropagator implements TextMapPropagator {

    private final TextMapPropagator w3c = W3CTraceContextPropagator.getInstance();

    @Override
    public Collection<String> fields() {
        return w3c.fields();
    }

    @Override
    public <C> void inject(Context context, C carrier, TextMapSetter<C> setter) {
        w3c.inject(context, carrier, setter);
    }

    @Override
    public <C> Context extract(Context context, C carrier, TextMapGetter<C> getter) {
        return w3c.extract(context, carrier, new TextMapGetter<C>() {
            @Override
            public Iterable<String> keys(C source) {
                return getter.keys(source);
            }

            @Override
            public String get(C source, String key) {
                return "tracestate".equalsIgnoreCase(key) ? null : getter.get(source, key);
            }
        });
    }
}
