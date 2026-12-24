package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Carries the externalized trust configuration required by the OrderHub JWT
 * Resource Server.
 *
 * <p>No development issuer, audience, signing key or JWK endpoint is supplied
 * by this contract. All values must be provided explicitly by the deployment
 * environment.
 *
 * @param issuer exact trusted JWT issuer
 * @param audience exact audience required for OrderHub access tokens
 * @param jwkSetUri trusted JWK Set endpoint used for signature verification
 * @param tokenProfile deliberately selected provider policy; never defaulted by binding
 * @param allowedClientIds admitted Cognito App Client IDs; required for COGNITO, rejected for GENERIC
 * @param algorithms signature algorithms this issuer may use, from the closed list {@code ML-DSA-87} and
 *                   {@code RS256}; mandatory, taken from configuration and never from the token
 */
@ConfigurationProperties(prefix = "orderhub.security.jwt")
public record JwtResourceServerProperties(
        String issuer,
        String audience,
        String jwkSetUri,
        JwtTokenProfile tokenProfile,
        List<String> allowedClientIds,
        List<String> algorithms) {

    /** Preserves explicit generic-provider construction used by provider-neutral consumers; RS256 is stated here. */
    public JwtResourceServerProperties(String issuer, String audience, String jwkSetUri) {
        this(issuer, audience, jwkSetUri, JwtTokenProfile.GENERIC, List.of(), List.of("RS256"));
    }

    /**
     * Ensures that the complete production JWT trust boundary is configured.
     *
     * <p>Non-blank configured values are retained exactly. This validation does
     * not normalize, trim, lowercase or otherwise rewrite security identifiers.
     *
     * @throws IllegalArgumentException when issuer, audience or JWK Set location
     *                                  is missing or blank
     */
    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public JwtResourceServerProperties {
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException(
                    "JWT issuer is required");
        }

        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException(
                    "JWT audience is required");
        }

        if (jwkSetUri == null || jwkSetUri.isBlank()) {
            throw new IllegalArgumentException(
                    "JWT JWK Set URI is required");
        }
        JwkSetUriPolicy.require(jwkSetUri);
        if (tokenProfile == null) {
            throw new IllegalArgumentException(
                    "JWT token profile is required");
        }
        tokenProfile.validateAudience(audience);
        allowedClientIds = tokenProfile.validateAllowedClientIds(allowedClientIds);
        algorithms = List.copyOf(TokenAlgorithm.requireClosedList(algorithms).stream()
                .map(TokenAlgorithm::jwsName).toList());
    }

    /** The validated algorithms of the primary issuer. */
    public java.util.Set<TokenAlgorithm> tokenAlgorithms() {
        return TokenAlgorithm.requireClosedList(algorithms);
    }
}
