package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import io.github.piresrenan.orderhub.platform.tls.SyntheticTlsMaterial;
import io.github.piresrenan.orderhub.workforce.application.model.WorkforceAuthorityChangeAuditRecorded;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Why: the operator learns about failures only from what the application sends, and what it sends must not carry
 * identifiers.
 * Covers: metrics and traces received by an HTTPS collector, the incoming trace id, the closed list of labels, the
 * absence of a metrics route, and requests while the collector is down.
 * Prevents: an application that sends nothing, sends identifiers or slows requests because of its telemetry (#73).
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class TelemetryExportE2ETest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final Pattern IDENTIFIER = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|[0-9a-fA-F]{24,}|\\d{9,}");
    private static final List<String> OUR_METRICS = List.of("orderhub.orders.create.allocation",
            "orderhub.orders.create.failure", "orderhub.orders.transaction.duration", "orderhub.orders.idempotency",
            "orderhub.authorization.decisions", "orderhub.analytics.workforce.authority.change.projections",
            "orderhub.analytics.housekeeping.executions", "orderhub.analytics.housekeeping.rows.deleted");

    private static final List<byte[]> METRICS = new CopyOnWriteArrayList<>();
    private static final List<byte[]> TRACES = new CopyOnWriteArrayList<>();
    private static final Map<String, String> PROPERTIES = new java.util.HashMap<>();

    @TempDir
    static Path material;

    private static HttpsServer collector;
    private static SSLContext previousDefault;
    private static SeededE2E e2e;

    @BeforeAll
    static void start() throws Exception {
        var tls = SyntheticTlsMaterial.generate(material, "OrderHub Synthetic Collector CA", "localhost");
        var factory = CertificateFactory.getInstance("X.509");
        var ca = factory.generateCertificate(new ByteArrayInputStream(Files.readAllBytes(tls.caCertificate())));
        var leaf = factory.generateCertificate(new ByteArrayInputStream(Files.readAllBytes(tls.serverCertificate())));
        var pem = Files.readString(tls.serverPrivateKey()).replaceAll("-----[A-Z ]+-----|\\s", "");
        var key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));

        var keys = KeyStore.getInstance("PKCS12");
        keys.load(null, null);
        keys.setKeyEntry("server", key, new char[0], new Certificate[] {leaf, ca});
        var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, new char[0]);
        var server = SSLContext.getInstance("TLS");
        server.init(keyManagers.getKeyManagers(), null, null);
        collector = HttpsServer.create(new InetSocketAddress(0), 0);
        collector.setHttpsConfigurator(new HttpsConfigurator(server));
        collector.createContext("/", exchange -> {
            var body = exchange.getRequestBody().readAllBytes();
            (exchange.getRequestURI().getPath().equals("/v1/metrics") ? METRICS
                    : exchange.getRequestURI().getPath().equals("/v1/traces") ? TRACES : new ArrayList<byte[]>())
                    .add(body);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        collector.start();

        // The application trusts what the JVM trusts, so the collector authority becomes the JVM trust here: the
        // trust store property for clients that read it, the default context for clients that use that one.
        var anchors = KeyStore.getInstance("PKCS12");
        anchors.load(null, null);
        anchors.setCertificateEntry("collector", ca);
        var trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(anchors);
        var client = SSLContext.getInstance("TLS");
        client.init(null, trustManagers.getTrustManagers(), null);
        var store = material.resolve("trust.p12");
        try (var output = Files.newOutputStream(store)) {
            anchors.store(output, "synthetic-test-store".toCharArray());
        }
        PROPERTIES.put("javax.net.ssl.trustStore", store.toString());
        PROPERTIES.put("javax.net.ssl.trustStorePassword", "synthetic-test-store");
        previousDefault = SSLContext.getDefault();
        SSLContext.setDefault(client);

        PROPERTIES.put("orderhub.telemetry.otlp-endpoint", "https://localhost:" + collector.getAddress().getPort());
        PROPERTIES.put("orderhub.telemetry.trace-sampling-ratio", "1");
        PROPERTIES.put("management.otlp.metrics.export.step", "1s");
        PROPERTIES.put("management.opentelemetry.tracing.export.schedule-delay", "200ms");
        PROPERTIES.put("orderhub.analytics.housekeeping.enabled", "true");
        PROPERTIES.put("orderhub.analytics.housekeeping.retention-window", "30d");
        PROPERTIES.put("orderhub.analytics.housekeeping.fixed-delay", "1s");
        PROPERTIES.forEach(System::setProperty);
        e2e = SeededE2E.start();
    }

    @AfterAll
    static void stop() {
        if (e2e != null) e2e.close();
        PROPERTIES.keySet().forEach(System::clearProperty);
        if (previousDefault != null) SSLContext.setDefault(previousDefault);
        if (collector != null) collector.stop(0);
    }

    private Map<String, Object> order(String variant) {
        return Map.of("customerId", e2e.customer("alpha-linked"),
                "items", List.of(Map.of("variantId", variant, "quantity", 1)));
    }

    private HttpResponse<String> get(String path, Map<String, String> headers) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(e2e.app + path)).timeout(Duration.ofSeconds(15));
        headers.forEach(builder::header);
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Order(1)
    void theEightMetricsAndTheIncomingTraceReachTheCollector() throws Exception {
        e2e.order("customer", "alpha", "telemetry-" + UUID.randomUUID(), order(e2e.variant("alpha", "PAPER-A4")), 201);
        e2e.raw("POST", "/orders", e2e.token("customer"), e2e.tenant("alpha"), order(UUID.randomUUID().toString()),
                "telemetry-" + UUID.randomUUID());
        e2e.publish(new WorkforceAuthorityChangeAuditRecorded(UUID.randomUUID(), UUID.randomUUID()));
        var reference = "SENTINEL-telemetry-reference";
        var customers = "/administration/tenants/" + e2e.tenant("alpha") + "/customers";
        e2e.call("PUT", customers + "/" + UUID.randomUUID(), "staff", null, Map.of("reference", reference), 201);
        e2e.call("PUT", customers + "/" + UUID.randomUUID(), "staff", null, Map.of("reference", reference), 409);
        e2e.call("GET", customers + "?reference=" + reference, "staff", null, null, 200);
        var traced = get("/catalog/products/" + e2e.product("alpha", "paper-ream"), Map.of(
                "Authorization", "Bearer " + e2e.token("staff"), "X-Tenant-Id", e2e.tenant("alpha"),
                "traceparent", "00-" + TRACE_ID + "-b7ad6b7169203331-00",
                "tracestate", "vendor=caller-state-canary", "baggage", "user=caller-baggage-canary"));
        assertThat(traced.statusCode()).isEqualTo(200);
        assertThat(traced.headers().firstValue("traceparent")).isEmpty();

        await(() -> OUR_METRICS.stream().allMatch(name -> contains(METRICS, name)));
        await(() -> contains(TRACES, HexFormat.of().parseHex(TRACE_ID)));
        for (var name : OUR_METRICS) {
            assertThat(contains(METRICS, name)).as(name).isTrue();
        }
        // The route of those requests arrived, so their spans are among the ones searched below.
        await(() -> contains(TRACES, "/administration/tenants/{tenantId}/customers"));
        for (var absent : List.of(reference, "caller-state-canary", "caller-baggage-canary", e2e.tenant("alpha"),
                e2e.product("alpha", "paper-ream"), "SELECT ")) {
            assertThat(contains(TRACES, absent)).as(absent).isFalse();
            assertThat(contains(METRICS, absent)).as(absent).isFalse();
        }
    }

    @Test
    @Order(2)
    void everyLabelIsOfTheClosedListAndNoValueLooksLikeAnIdentifier() throws Exception {
        get("/nothing/" + UUID.randomUUID(), Map.of("Authorization", "Bearer " + e2e.token("staff")));
        var allowed = java.util.Set.of("action", "area", "cause", "dataset", "decision", "error", "exception", "gc",
                "id", "level", "method", "name", "outcome", "permission", "persona", "pool", "reason", "result",
                "state", "status", "uri");
        var meters = e2e.bean(MeterRegistry.class).getMeters();

        assertThat(meters).isNotEmpty();
        for (var meter : meters) {
            for (var tag : meter.getId().getTags()) {
                assertThat(allowed).as("%s label", meter.getId().getName()).contains(tag.getKey());
                assertThat(IDENTIFIER.matcher(tag.getValue()).find())
                        .as("%s %s=%s", meter.getId().getName(), tag.getKey(), tag.getValue()).isFalse();
            }
        }
    }

    @Test
    @Order(3)
    void thereIsNoMetricsRouteAndAStoppedCollectorDoesNotDelayARequest() throws Exception {
        var token = e2e.token("staff");
        for (var path : List.of("/actuator/metrics", "/actuator/prometheus")) {
            assertThat(get(path, Map.of("Authorization", "Bearer " + token)).statusCode()).as(path).isEqualTo(404);
        }
        collector.stop(0);

        for (var request = 0; request < 5; request++) {
            var started = System.nanoTime();
            var response = e2e.raw("GET", "/catalog/products", token, e2e.tenant("alpha"), null, null);

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        }
    }

    private static boolean contains(List<byte[]> bodies, String text) {
        return contains(bodies, text.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean contains(List<byte[]> bodies, byte[] wanted) {
        var latin = new String(wanted, StandardCharsets.ISO_8859_1);
        return bodies.stream().anyMatch(body -> new String(body, StandardCharsets.ISO_8859_1).contains(latin));
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("collector received the signal in time").isLessThan(deadline);
            Thread.sleep(100);
        }
    }
}
