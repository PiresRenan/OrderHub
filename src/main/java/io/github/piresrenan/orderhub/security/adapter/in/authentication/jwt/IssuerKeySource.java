package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.io.Closeable;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSetSource;
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.OutageTolerantJWKSetSource;
import com.nimbusds.jose.jwk.source.RefreshAheadCachingJWKSetSource;
import com.nimbusds.jose.proc.SecurityContext;

/**
 * Public keys of one issuer, behind the cache and the limits that protect both sides.
 *
 * <p>From the outside in: a five-minute cache with refresh ahead and a two-second wait for a fetch already running; a
 * tolerance of one hour with the issuer down, answered from the last good set; at most one fetch per 30 seconds (per 5 seconds after a failed fetch); the
 * bounded fetch itself. Because the limiter sits below the outage tolerance, a refresh that the window refuses is
 * answered from the last good set, never with an error.
 *
 * <p>A key id that is not among the keys held is an empty answer, which the decoder turns into {@code 401}. The
 * failure of the refresh that such a miss triggers is deliberately swallowed: whoever invents a key id must not be
 * able to cause an availability error. With no key held at all, because the issuer is down or because it publishes none,
 * nobody can be judged and the call fails: that is the {@code 503} case.
 */
final class IssuerKeySource implements JWKSource<SecurityContext>, Closeable {

    static final long CACHE_TIME_TO_LIVE_MILLIS = 5 * 60_000L;
    static final long REFRESH_WAIT_MILLIS = 2_000L;
    static final long REFRESH_AHEAD_MILLIS = 30_000L;
    static final long OUTAGE_TOLERANCE_MILLIS = 60 * 60_000L;
    static final long FETCH_WINDOW_MILLIS = 30_000L;
    static final long FAILED_FETCH_WINDOW_MILLIS = 5_000L;

    private final JWKSetSource<SecurityContext> chain;
    private final LongSupplier clock;

    /**
     * Builds the key source for one issuer's public endpoint.
     *
     * @param jwkSetUri validated key endpoint
     * @param fetch fetch deadlines
     * @return the key source
     */
    static IssuerKeySource forEndpoint(URI jwkSetUri, JwkFetchProperties fetch) {
        return new IssuerKeySource(
                new BoundedJwkSetSource(jwkSetUri, fetch.connectTimeout(), fetch.responseTimeout()),
                System::currentTimeMillis);
    }

    IssuerKeySource(JWKSetSource<SecurityContext> origin, LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock);
        JWKSetSource<SecurityContext> source = new OneFetchPerWindowJwkSetSource<>(origin, FETCH_WINDOW_MILLIS, FAILED_FETCH_WINDOW_MILLIS);
        source = new OutageTolerantJWKSetSource<>(source, OUTAGE_TOLERANCE_MILLIS, null);
        ExecutorService refresher = Executors.newSingleThreadExecutor(task -> {
            var thread = new Thread(task, "orderhub-jwks-refresh");
            thread.setDaemon(true);
            return thread;
        });
        this.chain = new RefreshAheadCachingJWKSetSource<>(source, CACHE_TIME_TO_LIVE_MILLIS, REFRESH_WAIT_MILLIS,
                REFRESH_AHEAD_MILLIS, false, refresher, true, null);
    }

    @Override
    public List<JWK> get(JWKSelector selector, SecurityContext context) throws KeySourceException {
        var now = clock.getAsLong();
        var held = chain.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), now, context);
        var selected = selector.select(held);
        if (!selected.isEmpty()) {
            return selected;
        }
        try {
            var refreshed = chain.getJWKSet(JWKSetCacheRefreshEvaluator.referenceComparison(held), now, context);
            if (refreshed.isEmpty()) {
                throw new JWKSetUnavailableException("The issuer publishes no key");
            }
            return selector.select(refreshed);
        } catch (JWKSetUnavailableException refreshFailed) {
            if (held.isEmpty()) {
                throw refreshFailed;
            }
            return selected;
        }
    }

    @Override
    public void close() throws IOException {
        chain.close();
    }
}
