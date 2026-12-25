package io.github.piresrenan.orderhub.telemetry;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;

/**
 * The root address of the collector. It is {@code https}, or {@code http} on a loopback address only, and it carries
 * no user information, path, query or fragment.
 */
record OtlpEndpoint(String root) {

    static final String KEY = "ORDERHUB_OTLP_ENDPOINT";

    private static final Set<String> LOOPBACK_NAMES = Set.of("localhost", "127.0.0.1", "[::1]");

    static OtlpEndpoint parse(String value) {
        URI uri;
        try {
            uri = new URI(value.strip());
        } catch (URISyntaxException exception) {
            // The value is not repeated: an address may carry a credential.
            throw refused("is not a valid address");
        }
        var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        var host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty() || !scheme.equals("https") && !scheme.equals("http")) {
            throw refused("must be an https address with a host");
        }
        if (scheme.equals("http") && !LOOPBACK_NAMES.contains(host)) {
            throw refused("may use http only on a loopback address");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw refused("must not have user information, a query or a fragment");
        }
        if (!uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/")) {
            throw refused("must not have a path: the signal paths are added by the application");
        }
        return new OtlpEndpoint(scheme + "://" + uri.getRawAuthority());
    }

    private static IllegalStateException refused(String reason) {
        return new IllegalStateException(KEY + " " + reason);
    }

    String metrics() {
        return root + "/v1/metrics";
    }

    String traces() {
        return root + "/v1/traces";
    }
}
