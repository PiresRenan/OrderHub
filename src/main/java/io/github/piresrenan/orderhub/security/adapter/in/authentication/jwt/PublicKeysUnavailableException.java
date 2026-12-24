package io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt;

/**
 * No public key could be obtained for an issuer: nothing is cached and the issuer cannot be reached.
 *
 * <p>This is an availability problem, not an invalid credential. It is unchecked so that it crosses the decoder, which
 * wraps every unexpected failure as an invalid token; the authentication entry point finds it in the cause chain and
 * answers {@code 503} with {@code Retry-After} instead of {@code 401}. The message is fixed and carries nothing from
 * the token or the issuer.
 */
public final class PublicKeysUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param cause the key source failure
     */
    public PublicKeysUnavailableException(Throwable cause) {
        super("Public keys are temporarily unavailable", cause);
    }
}
