package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSetRetrievalException;
import com.nimbusds.jose.jwk.source.JWKSetSource;
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException;
import com.nimbusds.jose.proc.SecurityContext;

class OneFetchPerWindowJwkSetSourceTest {

    private static final long WINDOW = 30_000L;
    private static final long FAILED_WINDOW = 5_000L;
    private final AtomicInteger calls = new AtomicInteger();
    private boolean failing;

    private final JWKSetSource<SecurityContext> origin = new JWKSetSource<>() {
        @Override
        public JWKSet getJWKSet(JWKSetCacheRefreshEvaluator evaluator, long currentTime, SecurityContext context)
                throws KeySourceException {
            calls.incrementAndGet();
            if (failing) {
                throw new JWKSetRetrievalException("down", null);
            }
            return new JWKSet();
        }

        @Override
        public void close() throws IOException {
            // Nothing to release.
        }
    };

    @Test
    void admitsExactlyOneFetchInsideTheWindow() throws Exception {
        // Why: the Nimbus limiter lets two fetches through per window; the contract here is one.
        // Covers: a second and a hundredth call inside the same 30 s window.
        // Prevents: a limiter that counts one too many.
        var limiter = new OneFetchPerWindowJwkSetSource<>(origin, WINDOW, FAILED_WINDOW);

        limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 1_000L, null);

        for (var i = 0; i < 100; i++) {
            assertThatThrownBy(() -> limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 1_000L + 29_999L, null))
                    .isInstanceOf(JWKSetUnavailableException.class);
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void opensAgainExactlyWhenTheWindowEnds() throws Exception {
        // Why: the window is half open; refusing past its end would starve legitimate key rotation.
        // Covers: the instant the window ends and the next one.
        // Prevents: an off-by-one at the boundary, in either direction.
        var limiter = new OneFetchPerWindowJwkSetSource<>(origin, WINDOW, FAILED_WINDOW);
        limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 0L, null);

        assertThatThrownBy(() -> limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), WINDOW - 1, null))
                .isInstanceOf(JWKSetUnavailableException.class);
        limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), WINDOW, null);
        assertThatThrownBy(() -> limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), WINDOW + 1, null))
                .isInstanceOf(JWKSetUnavailableException.class);

        assertThat(calls).hasValue(2);
    }

    @Test
    void aFailedFetchStillSpendsTheShortWindow() throws Exception {
        // Why: a dead issuer must be probed once per short window, not once per request.
        // Covers: a failing fetch followed by a call inside the 5 s failure window.
        // Prevents: hammering an issuer that is already down.
        failing = true;
        var limiter = new OneFetchPerWindowJwkSetSource<>(origin, WINDOW, FAILED_WINDOW);

        assertThatThrownBy(() -> limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 0L, null))
                .isInstanceOf(JWKSetRetrievalException.class);
        assertThatThrownBy(() -> limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 1L, null))
                .isInstanceOf(JWKSetUnavailableException.class)
                .isNotInstanceOf(JWKSetRetrievalException.class);

        assertThat(calls).hasValue(1);
    }

    @Test
    void concurrentCallersInTheSameInstantAdmitOnlyOne() throws Exception {
        // Why: the check and the claim of the window must be one atomic step.
        // Covers: 32 threads released together at the same instant.
        // Prevents: a race that admits several fetches into one window.
        var limiter = new OneFetchPerWindowJwkSetSource<>(origin, WINDOW, FAILED_WINDOW);
        var start = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(32);
        try {
            var results = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (var i = 0; i < 32; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 5L, null);
                    } catch (JWKSetUnavailableException refused) {
                        // Expected for every caller but one.
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var result : results) {
                result.get(10, java.util.concurrent.TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void afterAFailureTheNextFetchIsAdmittedAtFiveSecondsAndASuccessKeepsThirtySeconds() throws Exception {
        // Why: a replica whose first fetch hit a network hiccup must not answer 503 for 30 s with the issuer back.
        // Covers: failure then retry at 5 s, and success then refusal until 30 s.
        // Prevents: one failure closing the window for the full period.
        failing = true;
        var limiter = new OneFetchPerWindowJwkSetSource<>(origin, WINDOW, FAILED_WINDOW);
        assertThatThrownBy(() -> limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), 0L, null))
                .isInstanceOf(JWKSetRetrievalException.class);
        assertThatThrownBy(() -> limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), FAILED_WINDOW - 1, null))
                .isInstanceOf(JWKSetUnavailableException.class).isNotInstanceOf(JWKSetRetrievalException.class);
        assertThat(calls).hasValue(1);

        failing = false;
        limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), FAILED_WINDOW, null);
        assertThat(calls).hasValue(2);
        assertThatThrownBy(() -> limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), FAILED_WINDOW + WINDOW - 1, null))
                .isInstanceOf(JWKSetUnavailableException.class);
        limiter.getJWKSet(JWKSetCacheRefreshEvaluator.noRefresh(), FAILED_WINDOW + WINDOW, null);
        assertThat(calls).hasValue(3);
    }
}
