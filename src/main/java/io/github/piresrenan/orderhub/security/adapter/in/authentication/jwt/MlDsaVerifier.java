package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Set;

import com.nimbusds.jose.CriticalHeaderParamsAware;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.crypto.impl.CriticalHeaderParamsDeferral;
import com.nimbusds.jose.jca.JCAContext;
import com.nimbusds.jose.util.Base64URL;

/**
 * Verifies an ML-DSA-87 JWS signature with the JDK {@link Signature}, with the empty context.
 *
 * <p>The signature must be exactly 4627 bytes. A header with a critical parameter nobody declared as understood is
 * refused, as the classical verifiers do. Any verification failure answers {@code false}; only a missing algorithm in
 * the JDK is an error.
 */
final class MlDsaVerifier implements JWSVerifier, CriticalHeaderParamsAware {

    /** Exact length of an ML-DSA-87 signature. */
    static final int SIGNATURE_BYTES = 4627;

    private final PublicKey publicKey;
    private final JCAContext jcaContext = new JCAContext();
    private final CriticalHeaderParamsDeferral critical = new CriticalHeaderParamsDeferral();

    MlDsaVerifier(PublicKey publicKey) {
        this.publicKey = publicKey;
    }

    @Override
    public Set<com.nimbusds.jose.JWSAlgorithm> supportedJWSAlgorithms() {
        return Set.of(MlDsaPublicJwk.ALGORITHM);
    }

    @Override
    public JCAContext getJCAContext() {
        return jcaContext;
    }

    @Override
    public Set<String> getProcessedCriticalHeaderParams() {
        return critical.getProcessedCriticalHeaderParams();
    }

    @Override
    public Set<String> getDeferredCriticalHeaderParams() {
        return critical.getDeferredCriticalHeaderParams();
    }

    @Override
    public boolean verify(JWSHeader header, byte[] signingInput, Base64URL signature) throws JOSEException {
        if (!MlDsaPublicJwk.ALGORITHM.equals(header.getAlgorithm()) || !critical.headerPasses(header)) {
            return false;
        }
        var raw = signature.decode();
        if (raw.length != SIGNATURE_BYTES) {
            return false;
        }
        try {
            var verifier = Signature.getInstance("ML-DSA-87");
            verifier.initVerify(publicKey);
            verifier.update(signingInput);
            return verifier.verify(raw);
        } catch (SignatureException malformed) {
            return false;
        } catch (GeneralSecurityException unavailable) {
            throw new JOSEException("ML-DSA-87 verification is not available", unavailable);
        }
    }
}
