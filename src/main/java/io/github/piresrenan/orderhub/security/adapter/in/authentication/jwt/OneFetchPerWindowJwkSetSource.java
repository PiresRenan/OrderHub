package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.io.IOException;
import java.util.Objects;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSetSource;
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException;
import com.nimbusds.jose.proc.SecurityContext;

/**
 * Admits one fetch per time window and refuses every other call inside it.
 *
 * <p>The limiter shipped with Nimbus JOSE+JWT 10.9.1 admits two calls per window: the first call opens the window with
 * a counter of one, and the next call decrements it instead of being refused. This one admits exactly one. A fetch
 * that succeeds closes the window for the full period; one that fails closes it for the shorter failure period, so
 * an issuer that is down is probed a bounded number of times per minute and a replica whose first fetch hit a
 * network hiccup recovers quickly. A refused call throws {@link JWKSetUnavailableException}, which the outage-tolerant source above this one
 * answers from its last good key set when it has one.
 *
 * @param <C> security context type
 */
final class OneFetchPerWindowJwkSetSource<C extends SecurityContext> implements JWKSetSource<C> {

    private final JWKSetSource<C> source;
    private final long windowMillis;
    private final long failedWindowMillis;
    private long nextOpening = Long.MIN_VALUE;

    OneFetchPerWindowJwkSetSource(JWKSetSource<C> source, long windowMillis, long failedWindowMillis) {
        this.source = Objects.requireNonNull(source);
        if (windowMillis <= 0 || failedWindowMillis <= 0 || failedWindowMillis > windowMillis) {
            throw new IllegalArgumentException("The fetch window must be positive");
        }
        this.windowMillis = windowMillis;
        this.failedWindowMillis = failedWindowMillis;
    }

    @Override
    public JWKSet getJWKSet(JWKSetCacheRefreshEvaluator refreshEvaluator, long currentTime, C context)
            throws KeySourceException {
        synchronized (this) {
            if (currentTime < nextOpening) {
                throw new JWKSetUnavailableException("The public key fetch window is spent");
            }
            nextOpening = currentTime + windowMillis;
        }
        try {
            return source.getJWKSet(refreshEvaluator, currentTime, context);
        } catch (KeySourceException | RuntimeException failed) {
            synchronized (this) {
                nextOpening = currentTime + failedWindowMillis;
            }
            throw failed;
        }
    }

    @Override
    public void close() throws IOException {
        source.close();
    }
}
