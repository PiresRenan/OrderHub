package io.github.piresrenan.orderhub.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.nimbusds.jwt.JWTClaimsSet;
import com.sun.net.httpserver.HttpServer;

import io.github.piresrenan.orderhub.security.support.MlDsaTestSupport;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.TenantOperationalState;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.ResolveExternalIdentityUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.ResolvedUserIdentity;

/** A real ML-DSA-87 token, bigger than Tomcat's default header limit, through a real socket. */
class MlDsaTokenOverSocketTest {

    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUDIENCE = "https://api.example.test";

    @Test
    void aTokenAboveTheDefaultHeaderLimitIsServed() throws Exception {
        // Why: an ML-DSA-87 signature alone is 4627 bytes; with realistic claims the Authorization header passes
        // Tomcat's default 8 KB request-header limit and every request would be answered 400.
        // Covers: the packaged server.max-http-request-header-size with a real token over a real socket.
        // Prevents: a working verifier behind a connector that rejects the token before it arrives.
        var key = MlDsaTestSupport.generate("socket-key");
        var body = ("{\"keys\":[" + key.jwk() + "]}").getBytes(StandardCharsets.UTF_8);
        var keyServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        keyServer.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        keyServer.start();
        try {
            var token = MlDsaTestSupport.token(key, new JWTClaimsSet.Builder().issuer(ISSUER).subject("synthetic-user")
                    .audience(AUDIENCE).issueTime(Date.from(Instant.now().minusSeconds(5)))
                    .expirationTime(Date.from(Instant.now().plusSeconds(300)))
                    .claim("groups", "g".repeat(2000)).build());
            assertThat(token.length()).isBetween(8_300, 15_000);

            try (var context = new SpringApplicationBuilder(ServerConfiguration.class)
                    .web(WebApplicationType.SERVLET)
                    .properties("server.port=0", "spring.main.banner-mode=off",
                            "orderhub.security.jwt.issuer=" + ISSUER, "orderhub.security.jwt.audience=" + AUDIENCE,
                            "orderhub.security.jwt.token-profile=GENERIC",
                            "orderhub.security.jwt.algorithms=RS256",
                            "orderhub.security.jwt.algorithms=ML-DSA-87",
                            "orderhub.security.jwt.jwk-set-uri=http://127.0.0.1:" + keyServer.getAddress().getPort()
                                    + "/jwks")
                    .run()) {
                var port = ((WebServerApplicationContext) context).getWebServer().getPort();
                var response = HttpClient.newHttpClient().send(
                        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/orders"))
                                .header("Authorization", "Bearer " + token)
                                .POST(HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.discarding());

                assertThat(response.statusCode()).isEqualTo(201);
            }
        } finally {
            keyServer.stop(0);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import({TomcatServletWebServerAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            SecurityConfiguration.class})
    static class ServerConfiguration {
        @Bean
        Endpoint endpoint() {
            return new Endpoint();
        }

        @Bean
        ResolveExternalIdentityUseCase externalIdentities() {
            return query -> Optional.of(new ResolvedUserIdentity(UUID.randomUUID()));
        }

        @Bean
        IsTenantMembershipOperationallyActiveUseCase memberships() {
            return query -> true;
        }

        @Bean
        FindTenantOperationalStateUseCase tenants() {
            return query -> Optional.of(TenantOperationalState.ACTIVE);
        }
    }

    @RestController
    static class Endpoint {
        @PostMapping("/orders")
        ResponseEntity<Void> create() {
            return ResponseEntity.created(URI.create("/orders/synthetic")).build();
        }
    }
}
