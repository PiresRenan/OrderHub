package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.JWKSetCacheRefreshEvaluator;
import com.nimbusds.jose.jwk.source.JWKSetParseException;
import com.nimbusds.jose.jwk.source.JWKSetRetrievalException;
import com.nimbusds.jose.jwk.source.JWKSetSource;
import com.nimbusds.jose.proc.SecurityContext;

/**
 * Fetches one issuer's public key set with hard limits, using the JDK {@link HttpClient}.
 *
 * <p>The connection has its own deadline (1 s by default). The whole exchange, connection plus headers and body, is held
 * to the sum of the two deadlines (3.5 s by default), enforced by the clock and not by the server: a body trickled one byte at a time is cut at the deadline. Only status {@code 200} is
 * accepted, redirects are never followed, and the body is cut as soon as it passes {@value #MAXIMUM_BODY_BYTES} bytes
 * while it is being read. Failure messages carry neither the address nor any part of the answer.
 */
final class BoundedJwkSetSource implements JWKSetSource<SecurityContext> {

    /** Largest accepted response body, 64 KiB. */
    static final int MAXIMUM_BODY_BYTES = 64 * 1024;

    private static final Logger LOGGER = LoggerFactory.getLogger(BoundedJwkSetSource.class);

    private final HttpClient client;
    private final URI uri;
    private final Duration totalDeadline;

    BoundedJwkSetSource(URI uri, Duration connectTimeout, Duration responseTimeout) {
        this.uri = Objects.requireNonNull(uri);
        this.totalDeadline = connectTimeout.plus(responseTimeout);
        this.client = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    @Override
    public JWKSet getJWKSet(JWKSetCacheRefreshEvaluator refreshEvaluator, long currentTime, SecurityContext context)
            throws KeySourceException {
        var body = fetch();
        try {
            return PublicKeySetReader.parse(new String(body, StandardCharsets.UTF_8));
        } catch (java.text.ParseException | RuntimeException malformed) {
            LOGGER.warn("Public key retrieval failed: the response is not a JWK set");
            throw new JWKSetParseException("Unable to parse the JWK set", null);
        }
    }

    private byte[] fetch() throws JWKSetRetrievalException {
        var request = HttpRequest.newBuilder(uri)
                .timeout(totalDeadline)
                .header("Accept", "application/json")
                .GET()
                .build();
        var future = client.sendAsync(request, info -> new BoundedBody());
        try {
            var response = future.get(totalDeadline.toNanos(), TimeUnit.NANOSECONDS);
            if (response.statusCode() != 200) {
                LOGGER.warn("Public key retrieval failed: unexpected status {}", response.statusCode());
                throw new JWKSetRetrievalException("The public key endpoint did not answer 200", null);
            }
            return response.body();
        } catch (TimeoutException late) {
            future.cancel(true);
            LOGGER.warn("Public key retrieval failed: the response deadline passed");
            throw new JWKSetRetrievalException("The public key endpoint did not answer in time", null);
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new JWKSetRetrievalException("The public key retrieval was interrupted", null);
        } catch (ExecutionException failed) {
            var tooLarge = failed.getCause() instanceof BodyTooLargeException;
            LOGGER.warn("Public key retrieval failed: {}", tooLarge ? "the response is too large" : "transport error");
            throw new JWKSetRetrievalException("The public key endpoint could not be read", null);
        }
    }

    @Override
    public void close() throws IOException {
        client.shutdownNow();
    }

    /** Raised inside the body subscriber when the ceiling is passed. */
    private static final class BodyTooLargeException extends IOException {
        private static final long serialVersionUID = 1L;

        BodyTooLargeException() {
            super("The response body passed the limit");
        }
    }

    /** Accumulates the body and cancels the stream the moment it would pass the ceiling. */
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            for (var item : items) {
                if (buffer.size() + item.remaining() > MAXIMUM_BODY_BYTES) {
                    subscription.cancel();
                    result.completeExceptionally(new BodyTooLargeException());
                    return;
                }
                var chunk = new byte[item.remaining()];
                item.get(chunk);
                buffer.write(chunk, 0, chunk.length);
            }
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            result.complete(buffer.toByteArray());
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return result;
        }
    }
}
