package io.github.piresrenan.orderhub.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * Why: anonymous API documentation is a development convenience. Any profile that marks a real deployment must
 * leave it behind the normal bearer boundary, even when somebody also activates {@code dev}.
 * Scenario: the profile condition of the documentation chain, evaluated by Spring for each profile combination.
 * Covers: {@code dev} alone, and {@code dev} together with each of {@code retained}, {@code production}, {@code prod},
 * {@code staging} and {@code pre-release}, one test each.
 * Prevents: an anonymous documentation chain in a deployment that carries one of those profiles.
 */
class DocumentationProfileGateTest {

    private static final String CHAIN = "developmentDocumentationSecurityConfiguration";

    private static boolean chainIsRegistered(String... profiles) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles(profiles);
            context.register(DevelopmentDocumentationSecurityConfiguration.class);
            return context.containsBeanDefinition(CHAIN);
        }
    }

    @Test
    void theDevelopmentProfileAloneRegistersTheAnonymousDocumentationChain() {
        assertThat(chainIsRegistered("dev")).isTrue();
    }

    @Test
    void noProfileRegistersNoAnonymousDocumentationChain() {
        assertThat(chainIsRegistered()).isFalse();
    }

    @Test
    void retainedRefusesTheAnonymousDocumentationChainEvenWithDev() {
        assertThat(chainIsRegistered("dev", "retained")).isFalse();
    }

    @Test
    void productionRefusesTheAnonymousDocumentationChainEvenWithDev() {
        assertThat(chainIsRegistered("dev", "production")).isFalse();
    }

    @Test
    void prodRefusesTheAnonymousDocumentationChainEvenWithDev() {
        assertThat(chainIsRegistered("dev", "prod")).isFalse();
    }

    @Test
    void stagingRefusesTheAnonymousDocumentationChainEvenWithDev() {
        assertThat(chainIsRegistered("dev", "staging")).isFalse();
    }

    @Test
    void preReleaseRefusesTheAnonymousDocumentationChainEvenWithDev() {
        assertThat(chainIsRegistered("dev", "pre-release")).isFalse();
    }
}
