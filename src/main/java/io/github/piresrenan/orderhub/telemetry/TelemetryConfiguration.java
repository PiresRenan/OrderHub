package io.github.piresrenan.orderhub.telemetry;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.servlet.HandlerExceptionResolver;

import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.observation.ObservationFilter;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import io.opentelemetry.sdk.trace.samplers.Sampler;

/** Bounds what the exported metrics and traces may carry, and decides the sampling. */
@Configuration(proxyBeanMethods = false)
class TelemetryConfiguration {

    /** The sampling is ours: the sampled flag of the caller does not decide what is recorded and paid for. */
    @Bean
    Sampler traceSampler(@Value("${orderhub.telemetry.trace-sampling-ratio}") double ratio) {
        if (!(ratio >= 0 && ratio <= 1)) {
            throw new IllegalStateException("ORDERHUB_TRACE_SAMPLING_RATIO must be between 0 and 1");
        }
        return Sampler.traceIdRatioBased(ratio);
    }

    @Bean
    ContextPropagators callerContextPropagators() {
        return ContextPropagators.create(new CallerTraceContextPropagator());
    }

    @Bean
    MeterFilter closedLabels() {
        return new ClosedLabels();
    }

    /** The requested path holds identifiers; the route template, kept in another attribute, is enough. */
    @Bean
    ObservationFilter withoutRequestedPath() {
        return context -> context.removeHighCardinalityKeyValue("http.url");
    }

    @Bean
    HandlerExceptionResolver failureCapture() {
        return new FailureCapture();
    }

    /** Runs just inside the request observation, so that its lines carry the trace id. */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    FilterRegistrationBean<OutcomeLogFilter> outcomeLogFilter() {
        var registration = new FilterRegistrationBean<>(new OutcomeLogFilter());
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        return registration;
    }

    @Bean
    static BeanPostProcessor messageFreeSpans() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                return bean instanceof SpanExporter exporter ? new MessageFreeSpanExporter(exporter) : bean;
            }
        };
    }
}
