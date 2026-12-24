package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.security.AsymmetricKey;
import java.security.Key;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.NamedParameterSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jca.JCAContext;
import com.nimbusds.jose.jwk.JWKMatcher;
import com.nimbusds.jose.jwk.JWKSelector;
import com.nimbusds.jose.jwk.KeyConverter;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.source.JWKSetUnavailableException;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.JWSKeySelector;
import com.nimbusds.jose.proc.JWSVerifierFactory;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

/**
 * Builds the decoder of one trusted issuer: its own bounded key source, the signature check for the algorithms the
 * issuer is configured with, and the shared issuer, audience, profile and temporal validation policy.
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
     * @param algorithms signature algorithms of this issuer, from the closed list
     * @param fetch key fetch deadlines
     * @return decoder verifying signatures against the issuer's own keys
     */
    public static NimbusJwtDecoder create(String issuer, String audience, String jwkSetUri, JwtTokenProfile profile,
            List<String> allowedClientIds, Set<TokenAlgorithm> algorithms, JwkFetchProperties fetch) {
        var keys = IssuerKeySource.forEndpoint(JwkSetUriPolicy.require(jwkSetUri), fetch);
        var decoder = new NimbusJwtDecoder(new IssuerJwtProcessor(keys, algorithms));
        decoder.setJwtValidator(new JwtValidationPolicy(issuer, audience, profile, allowedClientIds));
        return decoder;
    }

    /**
     * Verifies the signature only; every trust claim is checked afterwards by the validation policy.
     *
     * <p>The algorithm comes from the issuer's configuration. A header naming any other algorithm is refused with a
     * message that names it, before any key is looked up. A failure to obtain any key is raised as
     * {@link PublicKeysUnavailableException}: Spring's decoder would turn a checked key-source failure into a plain
     * decoder error, which the filter rethrows as a server error, whereas the unchecked exception is wrapped as an
     * invalid token and found in the cause chain by the entry point, which answers {@code 503} and
     * {@code Retry-After}.
     */
    private static final class IssuerJwtProcessor extends DefaultJWTProcessor<SecurityContext> {

        private final Set<String> allowed;

        IssuerJwtProcessor(JWKSource<SecurityContext> keys, Set<TokenAlgorithm> algorithms) {
            this.allowed = algorithms.stream().map(TokenAlgorithm::jwsName).collect(Collectors.toUnmodifiableSet());
            setJWSTypeVerifier((type, context) -> { });
            setJWTClaimsSetVerifier((claims, context) -> { });
            setJWSKeySelector(new IssuerKeySelector(algorithms, keys));
            setJWSVerifierFactory(new IssuerVerifierFactory());
        }

        @Override
        protected List<? extends Key> selectKeys(JWSHeader header, JWTClaimsSet claimsSet, SecurityContext context)
                throws KeySourceException, BadJOSEException {
            var algorithm = header.getAlgorithm().getName();
            if (!allowed.contains(algorithm)) {
                throw new BadJOSEException("Unsupported JWT algorithm: " + TokenAlgorithm.printable(algorithm));
            }
            try {
                return super.selectKeys(header, claimsSet, context);
            } catch (JWKSetUnavailableException unavailable) {
                throw new PublicKeysUnavailableException(unavailable);
            }
        }
    }

    /**
     * Selects the keys for the header's algorithm only: classical RSA keys for RS256, {@code AKP} keys for
     * ML-DSA-87. A key of the other family is never a candidate, whatever its key id.
     */
    private static final class IssuerKeySelector implements JWSKeySelector<SecurityContext> {

        private final Set<TokenAlgorithm> algorithms;
        private final JWKSource<SecurityContext> keys;

        IssuerKeySelector(Set<TokenAlgorithm> algorithms, JWKSource<SecurityContext> keys) {
            this.algorithms = algorithms;
            this.keys = keys;
        }

        @Override
        public List<? extends Key> selectJWSKeys(JWSHeader header, SecurityContext context) throws KeySourceException {
            var algorithm = TokenAlgorithm.of(header.getAlgorithm()).filter(algorithms::contains).orElse(null);
            if (algorithm == null) {
                return List.of();
            }
            var matcher = switch (algorithm) {
                case RS256 -> JWKMatcher.forJWSHeader(header);
                case ML_DSA_87 -> new JWKMatcher.Builder()
                        .keyType(MlDsaPublicJwk.KEY_TYPE)
                        .keyID(header.getKeyID())
                        .keyUses(KeyUse.SIGNATURE, null)
                        .algorithms(MlDsaPublicJwk.ALGORITHM, null)
                        .build();
            };
            var matches = keys.get(new JWKSelector(matcher), context);
            var selected = new ArrayList<Key>();
            if (algorithm == TokenAlgorithm.ML_DSA_87) {
                for (var match : matches) {
                    if (match instanceof MlDsaPublicJwk key) {
                        selected.add(key.publicKey());
                    }
                }
            } else {
                for (var key : KeyConverter.toJavaKeys(matches)) {
                    if (key instanceof PublicKey) {
                        selected.add(key);
                    }
                }
            }
            return selected;
        }
    }

    /**
     * Creates the verifier for the header's algorithm. A key that does not belong to the algorithm yields no verifier,
     * which the processor reports as a rejected token and never as a server error.
     */
    private static final class IssuerVerifierFactory implements JWSVerifierFactory {

        private final JCAContext jcaContext = new JCAContext();

        @Override
        public Set<JWSAlgorithm> supportedJWSAlgorithms() {
            return Set.of(JWSAlgorithm.RS256, MlDsaPublicJwk.ALGORITHM);
        }

        @Override
        public JCAContext getJCAContext() {
            return jcaContext;
        }

        @Override
        public JWSVerifier createJWSVerifier(JWSHeader header, Key key) throws JOSEException {
            var algorithm = TokenAlgorithm.of(header.getAlgorithm()).orElse(null);
            if (algorithm == TokenAlgorithm.RS256 && key instanceof RSAPublicKey rsa) {
                return new RSASSAVerifier(rsa);
            }
            if (algorithm == TokenAlgorithm.ML_DSA_87 && key instanceof PublicKey mlDsa && isMlDsa87(mlDsa)) {
                return new MlDsaVerifier(mlDsa);
            }
            return null;
        }

        private static boolean isMlDsa87(PublicKey key) {
            return key instanceof AsymmetricKey asymmetric && asymmetric.getParams() instanceof NamedParameterSpec spec
                    && "ML-DSA-87".equals(spec.getName());
        }
    }
}
