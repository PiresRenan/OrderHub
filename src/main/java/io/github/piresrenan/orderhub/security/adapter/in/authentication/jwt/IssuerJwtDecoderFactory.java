package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.security.Key;
import java.util.List;
import java.util.Set;

import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

/**
 * Builds the decoder of one trusted issuer: its own bounded key source, the signature check, and the shared
 * issuer, audience, profile and temporal validation policy.
 */
public final class IssuerJwtDecoderFactory {

    private IssuerJwtDecoderFactory() {
    }

    /**
     * Creates the decoder for one issuer.
     *
     * @param issuer exact trusted issuer
     * @param audience exact required audience
     * @param jwkSetUri public key endpoint, validated by the configuration properties
     * @param profile token profile policy
     * @param allowedClientIds admitted client identifiers for the Cognito profile
     * @param fetch key fetch deadlines
     * @return decoder verifying signatures against the issuer's own keys
     */
    public static NimbusJwtDecoder create(String issuer, String audience, String jwkSetUri, JwtTokenProfile profile,
            List<String> allowedClientIds, JwkFetchProperties fetch) {
        var keys = IssuerKeySource.forEndpoint(JwkSetUriPolicy.require(jwkSetUri), fetch);
        var decoder = new NimbusJwtDecoder(new IssuerJwtProcessor(keys));
        decoder.setJwtValidator(new JwtValidationPolicy(issuer, audience, profile, allowedClientIds));
        return decoder;
    }

    /**
     * Verifies the signature only; every trust claim is checked afterwards by the validation policy.
     *
     * <p>A failure to obtain any key is raised as {@link PublicKeysUnavailableException}. Spring's decoder would turn a
     * checked key-source failure into a plain decoder error, which the filter rethrows as a server error; the unchecked
     * exception is instead wrapped as an invalid token and found in the cause chain by the entry point, which answers
     * {@code 503} and {@code Retry-After}.
     */
    private static final class IssuerJwtProcessor extends DefaultJWTProcessor<SecurityContext> {

        IssuerJwtProcessor(JWKSource<SecurityContext> keys) {
            setJWSTypeVerifier((type, context) -> { });
            setJWTClaimsSetVerifier((claims, context) -> { });
            setJWSKeySelector(new JWSVerificationKeySelector<>(Set.of(JWSAlgorithm.RS256), keys));
        }

        @Override
        protected List<? extends Key> selectKeys(JWSHeader header, JWTClaimsSet claimsSet, SecurityContext context)
                throws KeySourceException, BadJOSEException {
            try {
                return super.selectKeys(header, claimsSet, context);
            } catch (JWKSetUnavailableException unavailable) {
                throw new PublicKeysUnavailableException(unavailable);
            }
        }
    }
}
