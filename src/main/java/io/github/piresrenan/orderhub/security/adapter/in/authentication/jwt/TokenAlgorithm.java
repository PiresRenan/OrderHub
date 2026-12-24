package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.nimbusds.jose.JWSAlgorithm;

/**
 * The closed list of signature algorithms an issuer may be configured with.
 *
 * <p>The algorithm of an issuer is a deployment decision, never taken from the token. Adding an algorithm here is a
 * security decision that needs its own record.
 */
public enum TokenAlgorithm {

    /** ML-DSA-87 (FIPS 204) with the JDK signature implementation and an empty context. */
    ML_DSA_87("ML-DSA-87"),

    /** RSASSA-PKCS1-v1_5 (the signature of the JOSE name RS256), still used by the current identity provider and by Amazon Cognito. */
    RS256("RS256");

    private final String jwsName;

    TokenAlgorithm(String jwsName) {
        this.jwsName = jwsName;
    }

    /** The name used in the JWS header and in configuration. */
    public String jwsName() {
        return jwsName;
    }

    /**
     * Finds the algorithm named in a JWS header.
     *
     * @param algorithm the header algorithm
     * @return the matching member of the closed list, empty for anything else
     */
    static Optional<TokenAlgorithm> of(JWSAlgorithm algorithm) {
        if (algorithm == null) {
            return Optional.empty();
        }
        for (var candidate : values()) {
            if (candidate.jwsName.equals(algorithm.getName())) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /**
     * Validates a configured list against the closed list.
     *
     * @param configured exact names, as configured
     * @return the algorithms, in configured order
     * @throws IllegalArgumentException when the list is missing, empty, holds an unknown name or repeats one
     */
    public static Set<TokenAlgorithm> requireClosedList(List<String> configured) {
        if (configured == null || configured.isEmpty()) {
            throw new IllegalArgumentException("JWT algorithms are required");
        }
        var result = new LinkedHashSet<TokenAlgorithm>();
        for (var name : configured) {
            var algorithm = Optional.ofNullable(name).flatMap(TokenAlgorithm::byExactName).orElseThrow(
                    () -> new IllegalArgumentException("JWT algorithm is not in the supported list: " + printable(name)));
            if (!result.add(algorithm)) {
                throw new IllegalArgumentException("JWT algorithms must not repeat");
            }
        }
        return Collections.unmodifiableSet(result);
    }

    private static Optional<TokenAlgorithm> byExactName(String name) {
        for (var candidate : values()) {
            if (candidate.jwsName.equals(name)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /** Renders a possibly hostile or oversized name safely for an exception message. */
    static String printable(String name) {
        if (name == null) {
            return "<null>";
        }
        return name.length() <= 32 && name.matches("[A-Za-z0-9_+.-]+") ? name : "<unprintable>";
    }
}
