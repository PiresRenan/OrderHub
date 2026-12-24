package io.github.piresrenan.orderhub.api;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Refuses a request body above a fixed number of bytes with {@code 413}, counting the bytes while they are read.
 *
 * <p>A declared {@code Content-Length} above the limit is refused at once. A body without {@code Content-Length}
 * (chunked) is read through a counting loop that stops one byte past the limit, so an endless body costs at most the
 * limit in memory and is never read to its end. A body within the limit is handed on unchanged. The filter runs
 * after the authentication filters: a caller without a valid token never makes the server read a body.
 */
final class RequestBodyLimitFilter extends OncePerRequestFilter {

    private static final int BUFFER = 8192;
    private static final String PROBLEM = "{\"type\":\"urn:orderhub:problem:request-too-large\","
            + "\"title\":\"Request too large\",\"status\":413,"
            + "\"detail\":\"The request exceeds the supported processing limits.\",\"code\":\"REQUEST_TOO_LARGE\"}";

    private static final java.util.Set<String> SAFE_METHODS = java.util.Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final int maxBytes;

    RequestBodyLimitFilter(int maxBytes) {
        if (maxBytes < 1 || maxBytes == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("orderhub.http.max-request-body-bytes must be between 1 and 2147483646");
        }
        this.maxBytes = maxBytes;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var declared = request.getContentLengthLong();
        var chunked = request.getHeader("Transfer-Encoding") != null;
        var bodiless = declared == 0 || declared < 0 && !chunked && SAFE_METHODS.contains(request.getMethod());
        if (bodiless) {
            chain.doFilter(request, response);
            return;
        }
        if (declared > maxBytes) {
            refuse(response);
            return;
        }
        var body = new ByteArrayOutputStream(initialCapacity(declared));
        var buffer = new byte[BUFFER];
        var total = 0;
        var input = request.getInputStream();
        while (total <= maxBytes) {
            var read = input.read(buffer, 0, Math.min(buffer.length, maxBytes + 1 - total));
            if (read < 0) {
                break;
            }
            body.write(buffer, 0, read);
            total += read;
        }
        if (total > maxBytes) {
            refuse(response);
            return;
        }
        chain.doFilter(new BufferedBodyRequest(request, body.toByteArray()), response);
    }

    /** The first allocation for a body; a declared length is the caller's word, so only its small part is trusted. */
    static int initialCapacity(long declared) {
        return declared > 0 && declared < BUFFER ? (int) declared : BUFFER;
    }

    private static void refuse(HttpServletResponse response) throws IOException {
        response.setStatus(413);
        response.setContentType("application/problem+json");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Connection", "close");
        response.getWriter().write(PROBLEM);
    }

    /** Replays the bytes that were already read, within the limit. */
    private static final class BufferedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        BufferedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            return new Replay(body);
        }

        @Override
        public BufferedReader getReader() {
            var name = getCharacterEncoding();
            var charset = name == null ? StandardCharsets.UTF_8 : Charset.forName(name);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }

    private static final class Replay extends ServletInputStream {

        private final InputStream bytes;
        private final int size;
        private int consumed;

        Replay(byte[] body) {
            this.bytes = new ByteArrayInputStream(body);
            this.size = body.length;
        }

        @Override
        public int read() throws IOException {
            var value = bytes.read();
            if (value >= 0) {
                consumed++;
            }
            return value;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            var read = bytes.read(target, offset, length);
            if (read > 0) {
                consumed += read;
            }
            return read;
        }

        @Override
        public boolean isFinished() {
            return consumed >= size;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException("Asynchronous reads are not supported on a buffered body");
        }
    }
}
