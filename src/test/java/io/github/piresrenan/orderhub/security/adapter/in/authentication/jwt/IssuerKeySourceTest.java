package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSetRetrievalException;
import com.nimbusds.jose.jwk.source.JWKSetSource;
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException;
import com.nimbusds.jose.proc.SecurityContext;

/** Cache, refresh, limit and outage behaviour of the per-issuer key source, on a controlled clock. */
class IssuerKeySourceTest {

    private static final long SECOND = 1_000L;
    private static final long MINUTE = 60 * SECOND;
    private static RSAKey first;
    private static RSAKey second;

    private final AtomicLong now = new AtomicLong(1_000_000_000L);
    private final AtomicInteger fetches = new AtomicInteger();
    private volatile JWKSet published;
    private volatile boolean down;
    private IssuerKeySource keys;

    @BeforeAll
    static void generateKeys() throws Exception {
        first = new RSAKeyGenerator(2048).keyID("first").generate().toPublicJWK();
        second = new RSAKeyGenerator(2048).keyID("second").generate().toPublicJWK();
    }

    private IssuerKeySource source() {
        published = new JWKSet(first);
        keys = new IssuerKeySource(new JWKSetSource<SecurityContext>() {
            @Override
            public JWKSet getJWKSet(JWKSetCacheRefreshEvaluator evaluator, long currentTime, SecurityContext context)
                    throws KeySourceException {
                fetches.incrementAndGet();
                if (down) {
                    throw new JWKSetRetrievalException("down", null);
                }
                return published;
            }

            @Override
            public void close() throws IOException {
                // Nothing to release.
            }
        }, now::get);
        return keys;
    }

    @AfterEach
    void close() throws IOException {
        if (keys != null) {
            keys.close();
        }
    }

    private java.util.List<JWK> find(String keyId) throws KeySourceException {
        return keys.get(new JWKSelector(new JWKMatcher.Builder().keyID(keyId).build()), null);
    }

    @Test
    void anEmptyCacheFetchesOnceAndThenServesFromTheCache() throws Exception {
        // Why: every token must not cost a network fetch.
        // Covers: 20 lookups of a known kid on a cold cache.
        // Prevents: no cache, or a cache that is never filled.
        source();
        for (var i = 0; i < 20; i++) {
            assertThat(find("first")).hasSize(1);
        }
        assertThat(fetches).hasValue(1);
    }

    @Test
    void fiftyUnknownKeyIdsInsideTheWindowCauseNoExtraFetchAndNeverAnError() throws Exception {
        // Why: whoever invents a kid must not be able to drive fetches or errors.
        // Covers: a warm cache, 50 distinct unknown kids, the window still spent by the first fetch.
        // Prevents: one fetch per invented kid and any exception reaching the caller.
        source();
        find("first");
        for (var i = 0; i < 50; i++) {
            assertThat(find("invented-" + i)).isEmpty();
        }
        assertThat(fetches).hasValue(1);
    }

    @Test
    void unknownKeyIdsAfterTheWindowCauseExactlyOneFetch() throws Exception {
        // Why: once the window opens, a miss may refresh, but only once per window.
        // Covers: 50 unknown kids after the window, then 50 more still inside the new window.
        // Prevents: a limiter that stops limiting after the first window.
        source();
        find("first");
        now.addAndGet(31 * SECOND);
        for (var i = 0; i < 50; i++) {
            assertThat(find("invented-" + i)).isEmpty();
        }
        assertThat(fetches).hasValue(2);
        now.addAndGet(31 * SECOND);
        for (var i = 0; i < 50; i++) {
            find("invented-again-" + i);
        }
        assertThat(fetches).hasValue(3);
    }

    @Test
    void aKeyAddedAtTheIssuerEntersWithOneFetch() throws Exception {
        // Why: rotation must work without waiting for the cache to expire.
        // Covers: a new key published after the window, looked up by its kid.
        // Prevents: new keys being invisible until the 5 minute expiry.
        source();
        find("first");
        published = new JWKSet(java.util.List.of(first, second));
        now.addAndGet(31 * SECOND);

        assertThat(find("second")).hasSize(1);
        assertThat(fetches).hasValue(2);
        assertThat(find("second")).hasSize(1);
        assertThat(fetches).hasValue(2);
    }

    @Test
    void aKeyRemovedAtTheIssuerStopsWorkingAtTheNextRenewal() throws Exception {
        // Why: a retired key must stop verifying tokens, bounded by the cache lifetime.
        // Covers: the key removed, still served from cache, then gone after the 5 minute renewal.
        // Prevents: a retired key trusted indefinitely.
        source();
        find("first");
        published = new JWKSet(second);

        now.addAndGet(2 * MINUTE);
        assertThat(find("first")).hasSize(1);

        now.addAndGet(4 * MINUTE);
        assertThat(find("first")).isEmpty();
        assertThat(find("second")).hasSize(1);
    }

    @Test
    void keysAreServedForAnHourWhileTheIssuerIsDownButNotLonger() throws Exception {
        // Why: a short issuer outage must not take authentication down, a long one must not be hidden forever.
        // Covers: expired cache plus a failing fetch at 10 minutes and at 61 minutes.
        // Prevents: outage tolerance missing, or unbounded.
        source();
        find("first");
        down = true;

        now.addAndGet(10 * MINUTE);
        assertThat(find("first")).hasSize(1);

        now.addAndGet(51 * MINUTE);
        assertThatThrownBy(() -> find("first")).isInstanceOf(JWKSetUnavailableException.class);
    }

    @Test
    void anUnknownKeyIdDuringAnOutageIsAnEmptyAnswerNotAnError() throws Exception {
        // Why: with keys in hand, a kid that is not among them is simply unknown, whatever the issuer is doing.
        // Covers: warm cache, issuer down, window open, unknown kid.
        // Prevents: the failed refresh surfacing as unavailability for a token that is merely unknown.
        source();
        find("first");
        down = true;
        now.addAndGet(31 * SECOND);

        assertThat(find("invented")).isEmpty();
        assertThat(find("first")).hasSize(1);
    }

    @Test
    void withNoKeysAtAllAnOutageIsUnavailabilityAndIsNotRetriedInsideTheWindow() throws Exception {
        // Why: no keys and a dead issuer is the one case that must be reported as unavailable, without a fetch storm.
        // Covers: a cold cache, issuer down, repeated lookups inside one window, then after it.
        // Prevents: silent empty answers (401) and one fetch per request.
        source();
        down = true;

        for (var i = 0; i < 10; i++) {
            assertThatThrownBy(() -> find("first")).isInstanceOf(JWKSetUnavailableException.class);
            now.addAndGet(400L);
        }
        assertThat(fetches).hasValue(1);

        now.addAndGet(5 * SECOND);
        down = false;
        assertThat(find("first")).hasSize(1);
        assertThat(fetches).hasValue(2);

        // A successful fetch closes the window for 30 s, not 5 s.
        find("invented");
        now.addAndGet(6 * SECOND);
        find("invented");
        assertThat(fetches).hasValue(2);
    }

    @Test
    void anIssuerThatPublishesNoKeyIsUnavailabilityWhetherItAnswersOrNot() throws Exception {
        // Why: with no key held nobody can be judged; 401 would tell every client that its credential is wrong.
        // Covers: a valid but empty key set, inside the fetch window, after it, with the issuer down, and the recovery.
        // Prevents: an outage reported as 401 because the last good answer happened to be empty, and an answer that
        // changes with the fetch window.
        source();
        published = new JWKSet();

        assertThatThrownBy(() -> find("first")).isInstanceOf(JWKSetUnavailableException.class);
        now.addAndGet(31 * SECOND);
        assertThatThrownBy(() -> find("first")).isInstanceOf(JWKSetUnavailableException.class);
        now.addAndGet(31 * SECOND);
        down = true;
        assertThatThrownBy(() -> find("first")).isInstanceOf(JWKSetUnavailableException.class);

        down = false;
        published = new JWKSet(first);
        now.addAndGet(31 * SECOND);
        assertThat(find("first")).hasSize(1);
    }
}
