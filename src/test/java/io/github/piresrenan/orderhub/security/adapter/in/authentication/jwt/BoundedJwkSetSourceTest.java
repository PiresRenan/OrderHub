package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSetParseException;
import com.nimbusds.jose.jwk.source.JWKSetRetrievalException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

/** The bounded fetch of one key set: status, size, redirects and the deadline over the whole response. */
class BoundedJwkSetSourceTest {

    private static final Duration CONNECT = Duration.ofMillis(300);
    private static final Duration RESPONSE = Duration.ofMillis(700);
    private static final String BODY = keySet();

    private HttpServer server;
    private ExecutorService executor;
    private final AtomicInteger redirected = new AtomicInteger();

    @BeforeEach
    void start() throws Exception {
        // Why: the fetch is only trustworthy if it is exercised against a real server that misbehaves.
        // Covers: a local endpoint per test with the behaviour installed by the test.
        // Prevents: mocks that cannot stall, trickle or redirect.
        executor = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/target", exchange -> {
            redirected.incrementAndGet();
            send(exchange, 200, BODY);
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        executor.shutdownNow();
    }

    private BoundedJwkSetSource source(String path) {
        return new BoundedJwkSetSource(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path), CONNECT, RESPONSE);
    }

    private JWKSet fetch(BoundedJwkSetSource source) throws Exception {
        return source.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), System.currentTimeMillis(), null);
    }

    private void on(String path, HttpHandler handler) {
        server.createContext(path, handler);
    }

    @Test
    void returnsTheKeysOnA200() throws Exception {
        // Why: the happy path must work before any limit means anything.
        // Covers: a valid key set over a 200.
        // Prevents: limits that reject everything.
        on("/ok", exchange -> send(exchange, 200, BODY));

        assertThat(fetch(source("/ok")).getKeys()).hasSize(1);
    }

    @Test
    void refusesEveryStatusOtherThan200() {
        // Why: only a 200 carries a key set; a 204 or 3xx with a body must not be parsed as one.
        // Covers: 201, 204, 301, 304, 404, 500 and 503, each with a valid key set as body where allowed.
        // Prevents: trusting a body that came with the wrong status.
        for (var status : new int[] {201, 204, 301, 304, 404, 500, 503}) {
            var path = "/status-" + status;
            on(path, exchange -> {
                if (status == 204 || status == 304) {
                    exchange.sendResponseHeaders(status, -1);
                    exchange.close();
                } else {
                    send(exchange, status, BODY);
                }
            });
            assertThatThrownBy(() -> fetch(source(path)))
                    .as("status %d", status).isInstanceOf(JWKSetRetrievalException.class);
        }
    }

    @Test
    void doesNotFollowARedirect() {
        // Why: a redirect hands control of where the keys come from to whoever answers.
        // Covers: a 302 to a location holding a valid key set.
        // Prevents: following the redirect.
        on("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/target");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });

        assertThatThrownBy(() -> fetch(source("/moved"))).isInstanceOf(JWKSetRetrievalException.class);
        assertThat(redirected).hasValue(0);
    }

    @Test
    void acceptsExactlyTheLimitAndRefusesOneByteMore() throws Exception {
        // Why: the ceiling is 64 KiB inclusive; both sides of the boundary must be pinned.
        // Covers: bodies of 65536 and 65537 bytes, both valid JSON.
        // Prevents: an exclusive limit or one that does not exist.
        on("/exact", exchange -> send(exchange, 200, padded(64 * 1024)));
        on("/over", exchange -> send(exchange, 200, padded(64 * 1024 + 1)));

        assertThat(fetch(source("/exact")).getKeys()).hasSize(1);
        assertThatThrownBy(() -> fetch(source("/over"))).isInstanceOf(JWKSetRetrievalException.class);
    }

    @Test
    void cutsAnUnboundedBodyWhileReadingIt() {
        // Why: the limit must hold while reading, not after the whole body is in memory.
        // Covers: a chunked body that would never end, stopped by the 64 KiB ceiling well before the deadline.
        // Prevents: buffering an unbounded body until the deadline.
        var written = new AtomicInteger();
        on("/endless", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var output = exchange.getResponseBody()) {
                var chunk = new byte[8192];
                java.util.Arrays.fill(chunk, (byte) ' ');
                for (var i = 0; i < 100_000; i++) {
                    output.write(chunk);
                    output.flush();
                    written.addAndGet(chunk.length);
                }
            } catch (IOException abandoned) {
                // The client cut the connection, which is the behaviour under test.
            }
        });

        var started = System.nanoTime();
        assertThatThrownBy(() -> fetch(source("/endless"))).isInstanceOf(JWKSetRetrievalException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(RESPONSE);
        assertThat(written.get()).isLessThan(64 * 1024 * 200);
    }

    @Test
    void theDeadlineCoversTheBodyNotOnlyTheHeaders() {
        // Why: a server can send headers at once and dribble the body; the deadline is for the whole response.
        // Covers: a valid body at 5 bytes per 150 ms behind immediate headers.
        // Prevents: a deadline that stops at the headers.
        on("/trickle", exchange -> {
            var bytes = BODY.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var output = exchange.getResponseBody()) {
                for (var offset = 0; offset < bytes.length; offset += 5) {
                    output.write(bytes, offset, Math.min(5, bytes.length - offset));
                    output.flush();
                    Thread.sleep(150);
                }
            } catch (IOException | InterruptedException abandoned) {
                // The client gave up, which is the behaviour under test.
            }
        });

        var started = System.nanoTime();
        assertThatThrownBy(() -> fetch(source("/trickle"))).isInstanceOf(JWKSetRetrievalException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(CONNECT.plus(RESPONSE).plusMillis(700));
    }

    @Test
    void aServerThatNeverAnswersIsCutOffAtTheDeadline() {
        // Why: a hung endpoint must not hold the caller for the library default of 30 s.
        // Covers: a handler that sleeps far past the deadline.
        // Prevents: waiting on the server instead of the clock.
        on("/hang", exchange -> {
            try {
                Thread.sleep(10_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });

        var started = System.nanoTime();
        assertThatThrownBy(() -> fetch(source("/hang"))).isInstanceOf(JWKSetRetrievalException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(CONNECT.plus(RESPONSE).plusMillis(700));
    }

    @Test
    void aConnectionThatIsNeverAcceptedIsCutOffAtTheConnectDeadline() throws Exception {
        // Why: the connect phase has its own short budget.
        // Covers: a listening socket whose backlog is full and which never accepts.
        // Prevents: a connect that waits for the operating system timeout.
        try (var listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            var fillers = new java.util.ArrayList<Socket>();
            try {
                for (var i = 0; i < 8; i++) {
                    var filler = new Socket();
                    fillers.add(filler);
                    try {
                        filler.connect(listener.getLocalSocketAddress(), 200);
                    } catch (IOException full) {
                        break;
                    }
                }
                var blocked = new BoundedJwkSetSource(URI.create("http://127.0.0.1:" + listener.getLocalPort() + "/x"),
                        CONNECT, RESPONSE);

                var started = System.nanoTime();
                assertThatThrownBy(() -> fetch(blocked)).isInstanceOf(JWKSetRetrievalException.class);
                assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(CONNECT.plus(RESPONSE).plusMillis(700));
            } finally {
                for (var filler : fillers) {
                    filler.close();
                }
            }
        }
    }

    @Test
    void brokenOrWrongShapedJsonIsAParseFailure() {
        // Why: an HTML error page or a document without keys must never be read as an empty key set.
        // Covers: HTML, a JSON array, an object without keys and an empty body.
        // Prevents: garbage accepted as "no keys" or parsed leniently.
        var bodies = new String[] {"<html>no</html>", "[]", "{}", "", "{\"keys\":"};
        for (var i = 0; i < bodies.length; i++) {
            var body = bodies[i];
            var path = "/broken-" + i;
            on(path, exchange -> send(exchange, 200, body));
            assertThatThrownBy(() -> fetch(source(path))).as(body).isInstanceOf(JWKSetParseException.class);
        }
    }

    @Test
    void failureMessagesNeverCarryTheAddressOrTheBody() {
        // Why: these messages reach logs; the key endpoint address and its answer are not for them.
        // Covers: a refused status and a parse failure.
        // Prevents: leaking the issuer address or response content through exception text.
        on("/secret-path", exchange -> send(exchange, 500, "response-canary"));
        on("/garbled", exchange -> send(exchange, 200, "garbled-canary"));

        for (var path : new String[] {"/secret-path", "/garbled"}) {
            assertThatThrownBy(() -> fetch(source(path))).satisfies(error -> {
                var text = error.toString() + (error.getCause() == null ? "" : error.getCause().toString());
                assertThat(text).doesNotContain("127.0.0.1", "secret-path", "canary", String.valueOf(server.getAddress().getPort()));
            });
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (var output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        }
        exchange.close();
    }

    private static String padded(int size) {
        var builder = new StringBuilder(BODY);
        while (builder.length() < size) {
            builder.append(' ');
        }
        return builder.toString();
    }

    private static String keySet() {
        try {
            RSAKey key = new RSAKeyGenerator(2048).keyID("bounded").generate().toPublicJWK();
            return new JWKSet(key).toString();
        } catch (com.nimbusds.jose.JOSEException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
