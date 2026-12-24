package io.github.piresrenan.orderhub.telemetry;

import java.util.HashMap;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Turns the one collector address into the export settings. Without an address both exports are off, so nothing is
 * sent and nothing tries to be sent.
 */
class TelemetryEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String ENDPOINT = "orderhub.telemetry.otlp-endpoint";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        var value = environment.getProperty(ENDPOINT, "");
        var settings = new HashMap<String, Object>();
        var enabled = !value.isBlank();
        settings.put("management.otlp.metrics.export.enabled", enabled);
        settings.put("management.tracing.export.otlp.enabled", enabled);
        if (enabled) {
            var endpoint = OtlpEndpoint.parse(value);
            settings.put("management.otlp.metrics.export.url", endpoint.metrics());
            settings.put("management.opentelemetry.tracing.export.otlp.endpoint", endpoint.traces());
        }
        settings.put("logging.structured.json.stacktrace.printer", MessageFreeStackTraces.class.getName());
        environment.getPropertySources().addFirst(new MapPropertySource("orderhubTelemetry", settings));
    }

    /** After the configuration files were read. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
