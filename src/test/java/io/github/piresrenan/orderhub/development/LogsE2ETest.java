package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.github.piresrenan.orderhub.workforce.application.model.WorkforceAuthorityChangeAuditRecorded;

/**
 * Why: logs leave the process and are kept; an operator needs a fixed code to search for and nobody may find a
 * credential or the value of a row in them.
 * Covers: ECS lines with the incoming trace id, the events of a refusal, a transient failure, an unexpected failure
 * and a failed projection, one ERROR for one unexpected failure, and canaries with the framework at {@code DEBUG}.
 * Prevents: a token, subject, idempotency key or row value written to the log (#73).
 */
@ExtendWith(OutputCaptureExtension.class)
class LogsE2ETest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final Map<String, String> PROPERTIES = Map.of(
            "logging.structured.format.console", "ecs",
            // Boot keeps the value of the first context of the JVM in this property.
            "CONSOLE_LOG_STRUCTURED_FORMAT", "ecs",
            "logging.level.org.springframework", "DEBUG",
            "logging.level.io.github.piresrenan", "DEBUG",
            "logging.level.org.apache", "DEBUG",
            "logging.level.com.zaxxer", "DEBUG",
            "logging.level.org.postgresql", "DEBUG");

    private static SeededE2E e2e;

    @BeforeAll
    static void start() throws Exception {
        PROPERTIES.forEach(System::setProperty);
        // Cached contexts of earlier tests leave logging initialised, and then the format is not applied again.
        reinitialiseLogging();
        e2e = SeededE2E.start();
    }

    @AfterAll
    static void stop() {
        if (e2e != null) e2e.close();
        PROPERTIES.keySet().forEach(System::clearProperty);
        reinitialiseLogging();
    }

    /** The next application that starts configures the logging again. */
    private static void reinitialiseLogging() {
        LoggingSystem.get(LogsE2ETest.class.getClassLoader()).cleanUp();
    }

    @Test
    void withoutACollectorAddressNothingIsBuiltToSend() {
        assertThat(e2e.beans(io.micrometer.core.instrument.MeterRegistry.class))
                .noneMatch(name -> name.toLowerCase().contains("otlp"));
        assertThat(e2e.beans(io.opentelemetry.sdk.trace.export.SpanExporter.class)).isEmpty();
        assertThat(e2e.beans(io.opentelemetry.sdk.logs.export.LogRecordExporter.class)).isEmpty();
    }

    private static List<String> lines(CapturedOutput output, String eventCode) {
        return output.getAll().lines().filter(line -> line.contains("\"code\":\"" + eventCode + "\""))
                .collect(Collectors.toList());
    }

    @Test
    void eventsCarryACodeAndTheTraceAndNoCanaryReachesTheLog(CapturedOutput output) throws Exception {
        var staff = e2e.token("staff");
        var customer = e2e.token("customer");
        var tenant = e2e.tenant("alpha");
        var key = "canary-idem-" + UUID.randomUUID();
        var sku = "CANARY-SKU-7Q";
        var order = Map.of("customerId", e2e.customer("alpha-linked"), "items",
                List.of(Map.of("variantId", e2e.variant("alpha", "PAPER-A4"), "quantity", 1)));

        e2e.read(e2e.raw("POST", "/orders", customer, tenant, order, key), 201);
        var variants = "/catalog/products/" + e2e.product("alpha", "paper-ream") + "/variants";
        e2e.read(e2e.raw("POST", variants, staff, tenant,
                Map.of("id", UUID.randomUUID(), "sku", sku, "attributes", List.of()), null), 201);
        e2e.read(e2e.raw("POST", variants, staff, tenant,
                Map.of("id", UUID.randomUUID(), "sku", sku, "attributes", List.of()), null), 409);
        e2e.read(e2e.traced("GET", "/catalog/products", customer, e2e.tenant("beta"), TRACE_ID), 403);
        e2e.publish(new WorkforceAuthorityChangeAuditRecorded(UUID.randomUUID(), UUID.randomUUID()));
        e2e.jdbc.execute("REVOKE SELECT ON catalog.products FROM orderhub_app");
        try {
            e2e.read(e2e.raw("GET", "/catalog/products", staff, tenant, null, null), 500);
        } finally {
            e2e.jdbc.execute("GRANT SELECT ON catalog.products TO orderhub_app");
        }
        var deadline = System.nanoTime() + java.time.Duration.ofSeconds(10).toNanos();
        while (lines(output, "projection_failed").isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }

        assertThat(lines(output, "access_denied")).singleElement().asString()
                .startsWith("{").contains(TRACE_ID).contains("\"level\":\"WARN\"");
        assertThat(lines(output, "projection_failed")).hasSize(1);
        assertThat(lines(output, "unexpected_failure")).singleElement().asString()
                .contains("\"level\":\"ERROR\"").contains("CatalogAdminUnavailableException").contains("at io.github.piresrenan")
                .doesNotContain("permission denied");
        assertThat(output.getAll().lines().filter(line -> line.contains("\"level\":\"ERROR\"")
                && line.contains("catalog")).filter(line -> !line.contains("projection"))).hasSize(1);
        for (var canary : List.of(staff, customer, staff.substring(staff.lastIndexOf('.') + 1),
                customer.substring(customer.lastIndexOf('.') + 1), DevelopmentIssuer.subject("staff"),
                DevelopmentIssuer.subject("customer"), key, sku)) {
            assertThat(output.getAll().lines().filter(line -> line.contains(canary))
                    .map(line -> line.substring(0, Math.min(line.length(), 400))))
                    .as("lines with canary").isEmpty();
        }
    }
}
