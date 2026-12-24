package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Decides which public-key endpoints may be configured: {@code https} anywhere, plain {@code http} only to loopback.
 *
 * <p>Public keys fetched in the clear can be replaced by anyone on the network path. Loopback stays allowed for local
 * development and tests. Host names are never resolved here: only {@code localhost} and literal addresses qualify.
 */
final class JwkSetUriPolicy {

    private static final Pattern IPV4_LITERAL = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    private JwkSetUriPolicy() {
    }

    /**
     * Parses the configured key endpoint and refuses anything that is not safe to fetch keys from.
     *
     * @param jwkSetUri configured key endpoint
     * @return the validated endpoint
     * @throws IllegalArgumentException when the value is not an absolute {@code https} URI or a loopback
     *         {@code http} URI; the message never repeats the configured value
     */
    static URI require(String jwkSetUri) {
        URI uri;
        try {
            uri = new URI(jwkSetUri);
        } catch (URISyntaxException invalid) {
            throw new IllegalArgumentException("JWT JWK Set URI is not a valid URI");
        }
        var scheme = uri.getScheme();
        var host = uri.getHost();
        if (scheme == null || host == null || host.isEmpty()) {
            throw new IllegalArgumentException("JWT JWK Set URI must be absolute and name a host");
        }
        if ("https".equalsIgnoreCase(scheme)) {
            return uri;
        }
        if ("http".equalsIgnoreCase(scheme) && isLoopback(host)) {
            return uri;
        }
        throw new IllegalArgumentException("JWT JWK Set URI must use https unless it targets loopback");
    }

    private static boolean isLoopback(String host) {
        if ("localhost".equalsIgnoreCase(host)) {
            return true;
        }
        var literal = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (!IPV4_LITERAL.matcher(literal).matches() && literal.indexOf(':') < 0) {
            return false;
        }
        try {
            return InetAddress.getByName(literal).isLoopbackAddress();
        } catch (UnknownHostException notALiteral) {
            return false;
        }
    }
}
