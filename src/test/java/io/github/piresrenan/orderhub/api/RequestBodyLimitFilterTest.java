package io.github.piresrenan.orderhub.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;

/** The request body limit is counted in bytes while the body is read, with or without a declared length. */
class RequestBodyLimitFilterTest {

    private static final int LIMIT = 1000;

    /** A request that reports no length and streams the given bytes, counting what the filter pulls. */
    private static final class ChunkedRequest extends MockHttpServletRequest {
        final AtomicLong pulled = new AtomicLong();
        private final long available;

        ChunkedRequest(long available) {
            super("POST", "/orders");
            this.available = available;
            addHeader("Transfer-Encoding", "chunked");
        }

        @Override
        public long getContentLengthLong() {
            return -1;
        }

        @Override
        public int getContentLength() {
            return -1;
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                @Override
                public int read() {
                    if (pulled.get() >= available) {
                        return -1;
                    }
                    pulled.incrementAndGet();
                    return 'a';
                }

                @Override
                public boolean isFinished() {
                    return pulled.get() >= available;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }

    private static MockHttpServletResponse run(HttpServletRequest request, MockFilterChain chain) throws Exception {
        var response = new MockHttpServletResponse();
        new RequestBodyLimitFilter(LIMIT).doFilter(request, response, chain);
        return response;
    }

    @Test
    void aDeclaredLengthAboveTheLimitIsRefusedWithoutReadingAnything() throws Exception {
        // Why: the declared length already proves the body is too large.
        // Covers: Content-Length one byte over the limit.
        // Prevents: reading a body that is certain to be refused.
        var request = new MockHttpServletRequest("POST", "/orders");
        request.setContent(new byte[LIMIT + 1]);
        var chain = new MockFilterChain();

        var response = run(request, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).contains("\"code\":\"REQUEST_TOO_LARGE\"");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void aBodyOfExactlyTheLimitIsPassedOnIntact() throws Exception {
        // Why: the limit is inclusive; the downstream reader must still see every byte.
        // Covers: a declared body of exactly the limit and a chunked body of exactly the limit.
        // Prevents: an off-by-one at the boundary and a body lost by the buffering.
        var declared = new MockHttpServletRequest("POST", "/orders");
        declared.setContent(new byte[LIMIT]);
        var declaredChain = new MockFilterChain();
        assertThat(run(declared, declaredChain).getStatus()).isEqualTo(200);
        assertThat(declaredChain.getRequest().getInputStream().readAllBytes()).hasSize(LIMIT);

        var chunked = new ChunkedRequest(LIMIT);
        var chunkedChain = new MockFilterChain();
        assertThat(run(chunked, chunkedChain).getStatus()).isEqualTo(200);
        assertThat(chunkedChain.getRequest().getInputStream().readAllBytes()).hasSize(LIMIT);
        assertThat(((HttpServletRequest) chunkedChain.getRequest()).getContentLengthLong()).isEqualTo(LIMIT);
    }

    @Test
    void aChunkedBodyOneByteOverTheLimitIsRefused() throws Exception {
        // Why: without Content-Length the only honest count is the one made while reading.
        // Covers: a body of the limit plus one byte with no declared length.
        // Prevents: trusting a missing header as "small".
        var request = new ChunkedRequest(LIMIT + 1);
        var chain = new MockFilterChain();

        assertThat(run(request, chain).getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void anEndlessBodyIsCutOneByteAfterTheLimit() throws Exception {
        // Why: the server must never read an attacker's stream to its end.
        // Covers: a stream of a billion bytes and the number of bytes the filter pulled from it.
        // Prevents: unbounded reading or buffering.
        var request = new ChunkedRequest(1_000_000_000L);

        assertThat(run(request, new MockFilterChain()).getStatus()).isEqualTo(413);
        assertThat(request.pulled.get()).isEqualTo(LIMIT + 1);
    }

    @Test
    void aRequestWithoutBodyIsNotTouched() throws Exception {
        // Why: reads carry no body and must not pay for the buffering.
        // Covers: a GET with no length, an empty POST with a declared zero length and an empty body of unknown length.
        // Prevents: wrapping every request.
        var get = new MockHttpServletRequest("GET", "/catalog/products");
        var getChain = new MockFilterChain();
        assertThat(run(get, getChain).getStatus()).isEqualTo(200);
        assertThat(getChain.getRequest()).isSameAs(get);

        var empty = new MockHttpServletRequest("POST", "/platform/organizations");
        empty.setContent(new byte[0]);
        var emptyChain = new MockFilterChain();
        assertThat(run(empty, emptyChain).getStatus()).isEqualTo(200);
        assertThat(emptyChain.getRequest()).isSameAs(empty);

        var unknownLength = new ChunkedRequest(0);
        var unknownChain = new MockFilterChain();
        assertThat(run(unknownLength, unknownChain).getStatus()).isEqualTo(200);
        assertThat(unknownChain.getRequest().getInputStream().readAllBytes()).isEmpty();
    }

    @Test
    void theBufferStartsSmallWhateverLengthTheCallerDeclares() {
        // Why: a declared length costs the caller nothing; reserving it at once lets many idle requests fill the memory.
        // Covers: the first allocation for no length, a small length, the limit and a length far above it.
        // Prevents: memory reserved for bytes that never arrive.
        assertThat(RequestBodyLimitFilter.initialCapacity(-1)).isEqualTo(8192);
        assertThat(RequestBodyLimitFilter.initialCapacity(100)).isEqualTo(100);
        assertThat(RequestBodyLimitFilter.initialCapacity(1_048_576)).isEqualTo(8192);
        assertThat(RequestBodyLimitFilter.initialCapacity(Long.MAX_VALUE)).isEqualTo(8192);
    }

    @Test
    void theLimitMustBePositiveAndBounded() {
        // Why: a limit of zero or a negative value would refuse everything or nothing.
        // Covers: zero, negative and the largest int.
        // Prevents: a deployment disabling the cap by a typo.
        for (var invalid : new int[] {0, -1, Integer.MAX_VALUE}) {
            assertThatThrownBy(() -> new RequestBodyLimitFilter(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
