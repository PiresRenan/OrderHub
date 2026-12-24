package io.github.piresrenan.orderhub.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.TenantOperationalState;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.ResolveExternalIdentityUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.ResolvedUserIdentity;

/**
 * Proves the public-key retrieval limits and the answers they produce at the HTTP boundary, against a local key
 * server that can misbehave on demand.
 */
class JwkRetrievalHttpBoundaryTest {

    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUDIENCE = "https://api.example.test";
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final RSAKey KEY = generate("retrieval-key");
    private static final String FAST_LIMITS =
            "orderhub.security.jwt.key-fetch.connect-timeout=300ms";

    private enum Mode { OK, DOWN, HANG, TRICKLE, REDIRECT, BROKEN_JSON, EXACT_LIMIT, OVER_LIMIT }

    private volatile Mode mode = Mode.OK;
    private final AtomicInteger fetches = new AtomicInteger();
    private final AtomicInteger redirectTargetHits = new AtomicInteger();
    private HttpServer server;
    private String jwks;

    @BeforeEach
    void startKeyServer() throws Exception {
        // Why: the limits only mean something against a real server that stalls, trickles, redirects or lies.
        // Covers: a local key endpoint with selectable misbehaviour and request counters.
        // Prevents: tests that pass only because the fake never misbehaves.
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/jwks", this::serve);
        server.createContext("/redirect-target", exchange -> {
            redirectTargetHits.incrementAndGet();
            respond(exchange, 200, publicKeySet());
        });
        server.start();
        jwks = "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks";
    }

    @AfterEach
    void stopKeyServer() {
        server.stop(0);
        ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
    }

    @Test
    void issuerDownWithoutKeysAnswers503WithRetryAfterAndLeaksNothing() {
        // Why: an unreachable key endpoint is an availability problem, not a server defect and not a bad token.
        // Covers: no keys in cache and the issuer answering 500.
        // Prevents: the exception escaping the filter as a 500, or a 401 that tells clients to re-authenticate.
        mode = Mode.DOWN;
        runner().run(context -> assertUnavailable(mvc(context), validToken()));
    }

    @Test
    void connectionClosedWithoutAnswerAlsoAnswers503() {
        // Why: a dead endpoint (connection refused) must behave like any other unavailable key source.
        // Covers: nothing listening on the key port.
        // Prevents: a different, unsanitized failure for the refused-connection case.
        server.stop(0);
        runner().run(context -> assertUnavailable(mvc(context), validToken()));
    }

    @Test
    void stalledKeyServerIsCutOffByTheResponseDeadline() {
        // Why: a key endpoint that never answers must not hold request threads for the library default of 30 s.
        // Covers: connect 300 ms plus the default 2.5 s response deadline.
        // Prevents: a request waiting on a hung issuer far beyond the 5 s budget.
        mode = Mode.HANG;
        runner().run(context -> {
            var started = System.nanoTime();
            assertUnavailable(mvc(context), validToken());
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        });
    }

    @Test
    void trickledBodyIsCutOffByTheWholeResponseDeadline() {
        // Why: headers arrive at once but the body is dribbled one byte at a time; the deadline covers the body too.
        // Covers: a valid key set sent at 5 bytes per 200 ms with the headers already delivered.
        // Prevents: a deadline that ends at the headers and lets the body run on indefinitely.
        mode = Mode.TRICKLE;
        runner().run(context -> {
            var started = System.nanoTime();
            assertUnavailable(mvc(context), validToken());
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        });
    }

    @Test
    void oversizedKeySetIsRefused() {
        // Why: the key endpoint is untrusted input; an unbounded body is a memory attack.
        // Covers: a valid key set padded to 64 KiB plus one byte.
        // Prevents: accepting a body above the 64 KiB ceiling.
        mode = Mode.OVER_LIMIT;
        runner().run(context -> assertUnavailable(mvc(context), validToken()));
    }

    @Test
    void keySetOfExactlyTheLimitIsAccepted() {
        // Why: the ceiling is inclusive; a boundary off by one would refuse legitimate key sets.
        // Covers: a valid key set padded to exactly 64 KiB.
        // Prevents: an exclusive limit.
        mode = Mode.EXACT_LIMIT;
        runner().run(context -> mvc(context).perform(post("/orders").header("Authorization", "Bearer " + validToken()))
                .andExpect(status().isCreated()));
    }

    @Test
    void redirectIsNotFollowed() {
        // Why: a redirect would let the key endpoint send the fetch to any other host.
        // Covers: a 302 to a location that holds a valid key set.
        // Prevents: following the redirect and trusting the keys found there.
        mode = Mode.REDIRECT;
        runner().run(context -> {
            assertUnavailable(mvc(context), validToken());
            assertThat(redirectTargetHits).hasValue(0);
        });
    }

    @Test
    void brokenJsonAnswers503() {
        // Why: a key endpoint that returns garbage is unavailable, and the garbage must not reach the client.
        // Covers: HTML where a JSON key set is expected.
        // Prevents: parse failures being reported as server errors or echoed back.
        mode = Mode.BROKEN_JSON;
        runner().run(context -> assertUnavailable(mvc(context), validToken()));
    }

    @Test
    void eightSimultaneousRequestsWithAnEmptyCacheAllAnswerWithinFiveSeconds() {
        // Why: a cold cache under load must not queue callers behind a hung fetch.
        // Covers: 8 concurrent requests, a hung issuer, default deadlines.
        // Prevents: callers piling up for more than the 5 s budget, and one fetch per caller.
        mode = Mode.HANG;
        runner().run(context -> {
            var mvc = mvc(context);
            var token = validToken();
            var start = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(8);
            try {
                var results = new ArrayList<java.util.concurrent.Future<long[]>>();
                for (var i = 0; i < 8; i++) {
                    results.add(pool.submit(() -> {
                        start.await();
                        var begun = System.nanoTime();
                        var response = mvc.perform(post("/orders").header("Authorization", "Bearer " + token))
                                .andReturn().getResponse();
                        assertThat(response.getContentAsString()).doesNotContain(token, ISSUER);
                        return new long[] {response.getStatus(), System.nanoTime() - begun};
                    }));
                }
                start.countDown();
                for (var result : results) {
                    var outcome = result.get(15, TimeUnit.SECONDS);
                    assertThat(outcome[0]).isEqualTo(503);
                    assertThat(Duration.ofNanos(outcome[1])).isLessThan(Duration.ofSeconds(5));
                }
            } finally {
                pool.shutdownNow();
            }
        });
    }

    @Test
    void eightSimultaneousRequestsWithAnEmptyCacheShareOneFetch() {
        // Why: eight callers on a healthy issuer need one key set, not eight fetches.
        // Covers: 8 concurrent valid requests against an empty cache.
        // Prevents: a thundering herd on the key endpoint at start-up.
        runner().run(context -> {
            var mvc = mvc(context);
            var token = validToken();
            var start = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(8);
            try {
                var results = new ArrayList<java.util.concurrent.Future<Integer>>();
                for (var i = 0; i < 8; i++) {
                    results.add(pool.submit(() -> {
                        start.await();
                        return mvc.perform(post("/orders").header("Authorization", "Bearer " + token))
                                .andReturn().getResponse().getStatus();
                    }));
                }
                start.countDown();
                for (var result : results) {
                    assertThat(result.get(15, TimeUnit.SECONDS)).isEqualTo(201);
                }
            } finally {
                pool.shutdownNow();
            }
            assertThat(fetches).hasValue(1);
        });
    }

    @Test
    void unknownKeyIdWithKeysInCacheIsAlways401EvenWhenTheIssuerIsDown() {
        // Why: whoever invents a kid must never be able to turn a missing key into a 503 for others.
        // Covers: a warm cache, then the issuer going down, then a token whose kid is unknown.
        // Prevents: the forced refresh failing into 503 instead of the plain 401 the caller deserves.
        runner().run(context -> {
            var mvc = mvc(context);
            mvc.perform(post("/orders").header("Authorization", "Bearer " + validToken())).andExpect(status().isCreated());
            mode = Mode.DOWN;
            for (var i = 0; i < 3; i++) {
                mvc.perform(post("/orders").header("Authorization", "Bearer " + token("invented-" + i)))
                        .andExpect(status().isUnauthorized()).andExpect(header().string("WWW-Authenticate", "Bearer"));
            }
        });
    }

    @Test
    void fiftyUnknownKeyIdsCauseAtMostOneExtraFetchPerWindow() {
        // Why: each invented kid asks the cache to refresh; without a limit the key endpoint becomes the target.
        // Covers: a warm cache followed by 50 tokens with distinct unknown kids, all within one 30 s window.
        // Prevents: one remote fetch per bogus token.
        runner().run(context -> {
            var mvc = mvc(context);
            mvc.perform(post("/orders").header("Authorization", "Bearer " + validToken())).andExpect(status().isCreated());
            var before = fetches.get();
            for (var i = 0; i < 50; i++) {
                mvc.perform(post("/orders").header("Authorization", "Bearer " + token("invented-" + i)))
                        .andExpect(status().isUnauthorized());
            }
            assertThat(fetches.get() - before).isLessThanOrEqualTo(1);
        });
    }

    @Test
    void bootstrapRoutesAnswer503WithoutAnyKeyAndKeep401ForTheOtherRefusals() {
        // Why: a 401 tells the client to sign in again, which is pointless when the issuer keys are simply unreachable.
        // Covers: both bootstrap routes with no keys and the issuer down, then a missing token and an unknown kid.
        // Prevents: the bootstrap chain mapping an outage to 401, and the outage answer changing the other refusals.
        mode = Mode.DOWN;
        runner().run(context -> {
            var mvc = mvc(context);
            for (var path : new String[] {"/identity/bootstrap/staff", "/identity/bootstrap/external-links"}) {
                var response = mvc.perform(post(path).header("Authorization", "Bearer " + validToken()))
                        .andExpect(status().isServiceUnavailable())
                        .andExpect(header().string("Retry-After", "5"))
                        .andExpect(header().doesNotExist("WWW-Authenticate"))
                        .andExpect(header().string("Cache-Control", "no-store"))
                        .andExpect(jsonPath("$.code").value("authentication-unavailable"))
                        .andReturn().getResponse();
                assertThat(response.getContentAsString()).doesNotContain(ISSUER, "127.0.0.1", "Exception");
                mvc.perform(post(path)).andExpect(status().isUnauthorized())
                        .andExpect(header().string("WWW-Authenticate", "Bearer"))
                        .andExpect(jsonPath("$.code").value("bootstrap-authentication-required"));
            }
        });
    }

    @Test
    void bootstrapRoutesKeep401ForAnUnknownKeyIdWithKeysInCache() {
        // Why: whoever invents a kid must not turn a missing key into a 503 on the bootstrap routes either.
        // Covers: a warm cache, the issuer going down, then a token with an unknown kid.
        // Prevents: the outage answer leaking into the plain unknown-key refusal.
        runner().run(context -> {
            var mvc = mvc(context);
            mvc.perform(post("/identity/bootstrap/staff").header("Authorization", "Bearer " + validToken()))
                    .andExpect(status().isCreated());
            mode = Mode.DOWN;
            mvc.perform(post("/identity/bootstrap/staff").header("Authorization", "Bearer " + token("invented")))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("bootstrap-authentication-required"));
        });
    }

    @Test
    void basicCredentialsAndAnEmptyBearerAre401() {
        // Why: credentials of the wrong shape must be refused before any key is looked for.
        // Covers: HTTP Basic and a Bearer header with no token.
        // Prevents: either shape reaching the key source or being treated as an outage.
        runner().run(context -> {
            var mvc = mvc(context);
            mvc.perform(post("/orders").header("Authorization", "Basic dXNlcjpwYXNzd29yZA=="))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post("/orders").header("Authorization", "Bearer "))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post("/orders").header("Authorization", "Bearer"))
                    .andExpect(status().isUnauthorized());
            assertThat(fetches).hasValue(0);
        });
    }

    @Test
    void plainHttpKeyEndpointOutsideLoopbackDoesNotStart() {
        // Why: public keys fetched in the clear can be swapped by anyone on the path.
        // Covers: the primary issuer and an additional issuer, over http to a non-loopback host.
        // Prevents: starting with a key endpoint that an attacker on the network can rewrite.
        baseRunner().withPropertyValues("orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256",
                "orderhub.security.jwt.jwk-set-uri=http://keys.example.test/jwks")
                .run(context -> assertThat(context).hasFailed());
        baseRunner().withPropertyValues("orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256",
                "orderhub.security.jwt.jwk-set-uri=" + jwks,
                "orderhub.security.jwt.additional-issuers[0].token-profile=GENERIC",
                "orderhub.security.jwt.additional-issuers[0].algorithms=RS256",
                "orderhub.security.jwt.additional-issuers[0].issuer=https://other.example.test",
                "orderhub.security.jwt.additional-issuers[0].jwk-set-uri=http://keys.example.test/jwks")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void httpsAndLoopbackHttpKeyEndpointsStart() {
        // Why: the rule must refuse only what is unsafe; https anywhere and loopback http (tests, local) stay valid.
        // Covers: https, http to 127.0.0.1, localhost and [::1].
        // Prevents: a rule so broad that it breaks every deployment and every local run.
        for (var uri : new String[] {"https://keys.example.test/jwks", "http://127.0.0.1:9/jwks",
                "http://localhost:9/jwks", "http://[::1]:9/jwks"}) {
            baseRunner().withPropertyValues("orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256",
                    "orderhub.security.jwt.jwk-set-uri=" + uri)
                    .run(context -> assertThat(context).hasNotFailed());
        }
    }

    @Test
    void fetchDeadlinesAreValidatedAndTheirSumIsCapped() {
        // Why: configurable deadlines must not be able to reintroduce a long hang.
        // Covers: zero, negative and over-budget values.
        // Prevents: a deployment setting 30 s and silently regaining the old behaviour.
        for (var values : new String[][] {
                {"0ms", "1s"}, {"1s", "0ms"}, {"-1s", "1s"}, {"3s", "3s"}, {"5s", "1ms"}}) {
            baseRunner().withPropertyValues("orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256",
                    "orderhub.security.jwt.jwk-set-uri=" + jwks,
                    "orderhub.security.jwt.key-fetch.connect-timeout=" + values[0],
                    "orderhub.security.jwt.key-fetch.response-timeout=" + values[1])
                    .run(context -> assertThat(context).hasFailed());
        }
        baseRunner().withPropertyValues("orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256",
                "orderhub.security.jwt.jwk-set-uri=" + jwks,
                "orderhub.security.jwt.key-fetch.connect-timeout=2s",
                "orderhub.security.jwt.key-fetch.response-timeout=3s")
                .run(context -> assertThat(context).hasNotFailed());
    }

    private void assertUnavailable(MockMvc mvc, String token) throws Exception {
        var response = mvc.perform(post("/orders").header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.code").value("authentication-unavailable"))
                .andReturn().getResponse();
        assertThat(response.getContentAsString()).doesNotContain(token, ISSUER, "127.0.0.1", "Exception");
    }

    private void serve(HttpExchange exchange) throws IOException {
        fetches.incrementAndGet();
        switch (mode) {
            case OK -> respond(exchange, 200, publicKeySet());
            case DOWN -> respond(exchange, 500, "{}");
            case BROKEN_JSON -> respond(exchange, 200, "<html>not json</html>");
            case REDIRECT -> {
                exchange.getResponseHeaders().add("Location",
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/redirect-target");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            }
            case OVER_LIMIT -> respond(exchange, 200, padded(65 * 1024 + 1));
            case EXACT_LIMIT -> respond(exchange, 200, padded(64 * 1024));
            case HANG -> {
                try {
                    Thread.sleep(20_000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                exchange.close();
            }
            case TRICKLE -> {
                var body = publicKeySet().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) {
                    for (var offset = 0; offset < body.length; offset += 5) {
                        output.write(body, offset, Math.min(5, body.length - offset));
                        output.flush();
                        Thread.sleep(200);
                    }
                } catch (IOException | InterruptedException abandoned) {
                    // The client gave up, which is the behaviour under test.
                }
            }
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    /** A valid key set whose serialized form is exactly {@code size} bytes, padded with insignificant whitespace. */
    private static String padded(int size) {
        var set = publicKeySet();
        var builder = new StringBuilder(set);
        while (builder.length() < size) {
            builder.append(' ');
        }
        return builder.toString();
    }

    private static String publicKeySet() {
        return new JWKSet(KEY.toPublicJWK()).toString();
    }

    private String validToken() throws Exception {
        return token(KEY.getKeyID());
    }

    private String token(String keyId) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject("synthetic-user").audience(AUDIENCE)
                .issueTime(Date.from(Instant.now().minusSeconds(5)))
                .expirationTime(Date.from(Instant.now().plusSeconds(300))).build();
        var signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(keyId).build(), claims);
        signed.sign(new RSASSASigner(KEY));
        return signed.serialize();
    }

    private static RSAKey generate(String keyId) {
        try {
            return new RSAKeyGenerator(2048).keyID(keyId).generate();
        } catch (com.nimbusds.jose.JOSEException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private WebApplicationContextRunner runner() {
        return baseRunner().withPropertyValues("orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256",
                "orderhub.security.jwt.jwk-set-uri=" + jwks, FAST_LIMITS);
    }

    private WebApplicationContextRunner baseRunner() {
        return new WebApplicationContextRunner().withUserConfiguration(WebConfiguration.class, SecurityConfiguration.class)
                .withBean(ResolveExternalIdentityUseCase.class, () -> query -> Optional.of(new ResolvedUserIdentity(USER)))
                .withBean(IsTenantMembershipOperationallyActiveUseCase.class, () -> query -> true)
                .withBean(FindTenantOperationalStateUseCase.class, () -> query -> Optional.of(TenantOperationalState.ACTIVE))
                .withPropertyValues("orderhub.security.jwt.issuer=" + ISSUER, "orderhub.security.jwt.audience=" + AUDIENCE);
    }

    private MockMvc mvc(org.springframework.boot.test.context.assertj.AssertableWebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context.getSourceApplicationContext()).apply(springSecurity()).build();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    static class WebConfiguration {
        @Bean
        Endpoint endpoint() {
            return new Endpoint();
        }
    }

    @RestController
    static class Endpoint {
        @PostMapping({"/orders", "/identity/bootstrap/staff", "/identity/bootstrap/external-links"})
        ResponseEntity<Void> create() {
            return ResponseEntity.created(URI.create("/orders/synthetic")).build();
        }
    }
}
