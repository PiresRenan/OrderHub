package io.github.piresrenan.orderhub.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import io.github.piresrenan.orderhub.security.adapter.in.authentication.jwt.JwtResourceServerProperties;
import io.github.piresrenan.orderhub.users.application.port.in.IsTenantMembershipOperationallyActiveUseCase;
import io.github.piresrenan.orderhub.users.application.port.in.ResolveExternalIdentityUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.FindTenantOperationalStateUseCase;
import io.github.piresrenan.orderhub.tenants.application.port.in.operational.TenantOperationalState;

class SecurityConfigurationPropertiesBindingTest {

    private static final String ISSUER =
            "https://Issuer.Example.test/Provider";

    private static final String AUDIENCE =
            "OrderHub-API";

    private static final String JWK_SET_URI =
            "https://Issuer.Example.test/Provider/.well-known/jwks.json";

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(
                            SecurityConfiguration.class)
                .withBean(
                        FindTenantOperationalStateUseCase.class,
                        () -> query ->
                                java.util.Optional.of(
                                        TenantOperationalState.ACTIVE))
                    .withBean(
                            ResolveExternalIdentityUseCase.class,
                            () -> query -> {
                                throw new AssertionError(
                                        "JWT properties binding must not resolve external identity");
                            })
                    .withBean(
                            IsTenantMembershipOperationallyActiveUseCase.class,
                            () -> query -> {
                                throw new AssertionError(
                                        "JWT properties binding must not resolve tenant membership");
                            });

    @Test
    void omittedTokenProfileRejectsBindingInsteadOfSelectingGeneric() {
        // Why: official production trust is Cognito; Covers: externally omitted
        // profile; Prevents: incomplete Cognito configuration running as GENERIC.
        contextRunner
                .withPropertyValues(
                        "orderhub.security.jwt.issuer=" + ISSUER,
                        "orderhub.security.jwt.audience=" + AUDIENCE,
                        "orderhub.security.jwt.jwk-set-uri=" + JWK_SET_URI)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void bindsCompleteExternalizedJwtTrustConfiguration() {
        // Why: production authentication configuration must be supplied by the
        // Spring Environment rather than constructed with embedded defaults.
        // Covers: real ConfigurationProperties registration and binding for
        // issuer, audience and JWK Set URI.
        // Prevents: a correct record existing in isolation while Spring never
        // registers or populates it in the production composition root.

        contextRunner
                .withPropertyValues(
                        "orderhub.security.jwt.token-profile=GENERIC",
                        "orderhub.security.jwt.algorithms=RS256",
                        "orderhub.security.jwt.issuer=" + ISSUER,
                        "orderhub.security.jwt.audience=" + AUDIENCE,
                        "orderhub.security.jwt.jwk-set-uri=" + JWK_SET_URI)
                .run(context -> {
                    assertThat(context)
                            .hasNotFailed()
                            .hasSingleBean(
                                    JwtResourceServerProperties.class);

                    var properties =
                            context.getBean(
                                    JwtResourceServerProperties.class);

                    assertThat(properties.issuer())
                            .isEqualTo(ISSUER);

                    assertThat(properties.audience())
                            .isEqualTo(AUDIENCE);

                    assertThat(properties.jwkSetUri())
                            .isEqualTo(JWK_SET_URI);
                });
    }

    @Test
    void failsContextWhenIssuerIsMissing() {
        // Why: Spring registration must preserve the fail-closed constructor
        // contract when deployment configuration omits the trusted issuer.
        // Covers: missing issuer through the real configuration binding path.
        // Prevents: successful application startup with an incomplete issuer
        // trust boundary.

        contextRunner
                .withPropertyValues(
                        "orderhub.security.jwt.audience=" + AUDIENCE,
                        "orderhub.security.jwt.jwk-set-uri=" + JWK_SET_URI)
                .run(context -> {
                    assertThat(context)
                            .hasFailed();

                    assertThat(context.getStartupFailure())
                            .isNotNull()
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class)
                            .hasRootCauseMessage(
                                    "JWT issuer is required");
                });
    }

    @Test
    void failsContextWhenIssuerIsBlank() {
        // Why: a deployment variable that exists but contains no issuer must not
        // satisfy the production authentication contract.
        // Covers: blank issuer through Spring property binding.
        // Prevents: whitespace or empty configuration degrading into startup.

        contextRunner
                .withPropertyValues(
                        "orderhub.security.jwt.token-profile=GENERIC",
                        "orderhub.security.jwt.algorithms=RS256",
                        "orderhub.security.jwt.issuer=   ",
                        "orderhub.security.jwt.audience=" + AUDIENCE,
                        "orderhub.security.jwt.jwk-set-uri=" + JWK_SET_URI)
                .run(context -> {
                    assertThat(context)
                            .hasFailed();

                    assertThat(context.getStartupFailure())
                            .isNotNull()
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class)
                            .hasRootCauseMessage(
                                    "JWT issuer is required");
                });
    }

    @Test
    void failsContextWhenAudienceIsMissing() {
        // Why: issuer validation without audience binding does not prove that the
        // access token was issued for OrderHub.
        // Covers: missing audience through the real Spring binding path.
        // Prevents: application startup with resource binding accidentally
        // disabled.

        contextRunner
                .withPropertyValues(
                        "orderhub.security.jwt.token-profile=GENERIC",
                        "orderhub.security.jwt.algorithms=RS256",
                        "orderhub.security.jwt.issuer=" + ISSUER,
                        "orderhub.security.jwt.jwk-set-uri=" + JWK_SET_URI)
                .run(context -> {
                    assertThat(context)
                            .hasFailed();

                    assertThat(context.getStartupFailure())
                            .isNotNull()
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class)
                            .hasRootCauseMessage(
                                    "JWT audience is required");
                });
    }

    @Test
    void failsContextWhenAudienceIsBlank() {
        // Why: an empty audience must behave exactly like missing audience.
        // Covers: blank audience supplied by Spring configuration.
        // Prevents: a deployment placeholder silently disabling audience
        // validation.

        contextRunner
                .withPropertyValues(
                        "orderhub.security.jwt.token-profile=GENERIC",
                        "orderhub.security.jwt.algorithms=RS256",
                        "orderhub.security.jwt.issuer=" + ISSUER,
                        "orderhub.security.jwt.audience=   ",
                        "orderhub.security.jwt.jwk-set-uri=" + JWK_SET_URI)
                .run(context -> {
                    assertThat(context)
                            .hasFailed();

                    assertThat(context.getStartupFailure())
                            .isNotNull()
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class)
                            .hasRootCauseMessage(
                                    "JWT audience is required");
                });
    }

    @Test
    void failsContextWhenJwkSetUriIsMissing() {
        // Why: signature verification cannot be established without a configured
        // trusted public-key source.
        // Covers: missing JWK Set URI through production-style Spring binding.
        // Prevents: discovery assumptions or embedded signing material becoming
        // an implicit fallback.

        contextRunner
                .withPropertyValues(
                        "orderhub.security.jwt.token-profile=GENERIC",
                        "orderhub.security.jwt.algorithms=RS256",
                        "orderhub.security.jwt.issuer=" + ISSUER,
                        "orderhub.security.jwt.audience=" + AUDIENCE)
                .run(context -> {
                    assertThat(context)
                            .hasFailed();

                    assertThat(context.getStartupFailure())
                            .isNotNull()
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class)
                            .hasRootCauseMessage(
                                    "JWT JWK Set URI is required");
                });
    }

    @Test
    void failsContextWhenJwkSetUriIsBlank() {
        // Why: an empty JWK endpoint is not a usable cryptographic trust source.
        // Covers: blank JWK Set URI through the real configuration binding path.
        // Prevents: a partially populated environment reaching runtime with no
        // signature-verification source.

        contextRunner
                .withPropertyValues(
                        "orderhub.security.jwt.token-profile=GENERIC",
                        "orderhub.security.jwt.algorithms=RS256",
                        "orderhub.security.jwt.issuer=" + ISSUER,
                        "orderhub.security.jwt.audience=" + AUDIENCE,
                        "orderhub.security.jwt.jwk-set-uri=   ")
                .run(context -> {
                    assertThat(context)
                            .hasFailed();

                    assertThat(context.getStartupFailure())
                            .isNotNull()
                            .hasRootCauseInstanceOf(
                                    IllegalArgumentException.class)
                            .hasRootCauseMessage(
                                    "JWT JWK Set URI is required");
                });
    }

    private ApplicationContextRunner withAlgorithms(String... algorithmProperties) {
        return contextRunner.withPropertyValues(
                "orderhub.security.jwt.token-profile=GENERIC",
                "orderhub.security.jwt.issuer=" + ISSUER,
                "orderhub.security.jwt.audience=" + AUDIENCE,
                "orderhub.security.jwt.jwk-set-uri=" + JWK_SET_URI)
                .withPropertyValues(algorithmProperties);
    }

    @Test
    void algorithmsAreMandatoryForThePrimaryIssuer() {
        // Why: the signature algorithm is a deployment decision; defaulting it would let the library or the token choose.
        // Covers: no property at all, an empty value and a blank value.
        // Prevents: starting with an undeclared algorithm.
        withAlgorithms().run(context -> assertThat(context).hasFailed());
        withAlgorithms("orderhub.security.jwt.algorithms=").run(context -> assertThat(context).hasFailed());
        withAlgorithms("orderhub.security.jwt.algorithms= ").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void onlyTheClosedListOfAlgorithmsStarts() {
        // Why: the list is closed; each deviation must stop start-up rather than be corrected.
        // Covers: unknown names (none, HS256, ES256, other ML-DSA sets, wrong case), a repeat, and the valid forms.
        // Prevents: widening trust through configuration.
        for (var bad : new String[] {"none", "HS256", "ES256", "ML-DSA-65", "rs256", "RS256,RS256", "ML-DSA-87,,RS256",
                "RS256,HS256", "ML-DSA-87,RS256,ML-DSA-87"}) {
            withAlgorithms("orderhub.security.jwt.algorithms=" + bad)
                    .run(context -> assertThat(context).as(bad).hasFailed());
        }
        for (var good : new String[] {"RS256", "ML-DSA-87", "ML-DSA-87,RS256", "RS256,ML-DSA-87"}) {
            withAlgorithms("orderhub.security.jwt.algorithms=" + good)
                    .run(context -> assertThat(context).as(good).hasNotFailed());
        }
    }

    @Test
    void everyAdditionalIssuerDeclaresItsOwnAlgorithms() {
        // Why: each issuer signs with its own algorithm; one issuer's list must never stand in for another's.
        // Covers: an additional issuer without, with a bad, with a repeated and with a valid list.
        // Prevents: an additional issuer inheriting the primary algorithms or skipping the closed list.
        var issuer = new String[] {"orderhub.security.jwt.additional-issuers[0].issuer=https://other.example.test",
                "orderhub.security.jwt.additional-issuers[0].jwk-set-uri=https://other.example.test/jwks",
                "orderhub.security.jwt.additional-issuers[0].token-profile=GENERIC"};
        withAlgorithms("orderhub.security.jwt.algorithms=RS256").withPropertyValues(issuer)
                .run(context -> assertThat(context).hasFailed());
        for (var bad : new String[] {"HS256", "RS256,RS256", ""}) {
            withAlgorithms("orderhub.security.jwt.algorithms=RS256").withPropertyValues(issuer)
                    .withPropertyValues("orderhub.security.jwt.additional-issuers[0].algorithms=" + bad)
                    .run(context -> assertThat(context).as(bad).hasFailed());
        }
        withAlgorithms("orderhub.security.jwt.algorithms=RS256").withPropertyValues(issuer)
                .withPropertyValues("orderhub.security.jwt.additional-issuers[0].algorithms=ML-DSA-87")
                .run(context -> assertThat(context).hasNotFailed());
    }
}
