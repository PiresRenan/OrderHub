package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Deadlines for fetching an issuer's public keys.
 *
 * <p>The connection has its own budget; the whole request, connection included, is held to the sum of both budgets
 * (3.5 s by default), which may not exceed five seconds, so that no configuration can reintroduce a long wait on a hung issuer.
 *
 * @param connectTimeout time allowed to establish the connection
 * @param responseTimeout time added to the connect timeout to bound the whole exchange, body included
 */
@ConfigurationProperties(prefix = "orderhub.security.jwt.key-fetch")
public record JwkFetchProperties(
        @DefaultValue("1s") Duration connectTimeout,
        @DefaultValue("2500ms") Duration responseTimeout) {

    /** The longest total time a single key fetch may take. */
    public static final Duration MAXIMUM_TOTAL = Duration.ofSeconds(5);

    /** Binds the deadlines and refuses non-positive values or a total above the maximum. */
    @ConstructorBinding
    public JwkFetchProperties {
        if (connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()) {
            throw new IllegalArgumentException("JWT key fetch connect timeout must be positive");
        }
        if (responseTimeout == null || responseTimeout.isZero() || responseTimeout.isNegative()) {
            throw new IllegalArgumentException("JWT key fetch response timeout must be positive");
        }
        if (connectTimeout.plus(responseTimeout).compareTo(MAXIMUM_TOTAL) > 0) {
            throw new IllegalArgumentException("JWT key fetch deadlines must add up to at most 5 seconds");
        }
    }

    /** The deadlines used when nothing is configured. */
    public static JwkFetchProperties defaults() {
        return new JwkFetchProperties(Duration.ofSeconds(1), Duration.ofMillis(2500));
    }
}
