package io.github.piresrenan.orderhub.security.transport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.mock.env.MockEnvironment;

/**
 * Why: the guard must read the database URL the application really uses, and the operator must be able to name the
 * extra key exchange groups the way every other list is written.
 * Scenario: the web server customizer of the retained profile applied to a Tomcat factory, over a mock environment.
 * Covers: the URL of the environment, a URL without the required settings, and the three ways to write the groups.
 * Prevents: a guard that passes without looking at the URL, and an operator setting that is silently ignored.
 */
class TlsProfileConfigurationTest {

    private static final String SAFE_URL =
            "jdbc:postgresql://database.internal:5432/orderhub?sslmode=verify-full&channelBinding=require";

    @SuppressWarnings("unchecked")
    private static ObjectProvider<JdbcConnectionDetails> none() {
        return org.mockito.Mockito.mock(ObjectProvider.class);
    }

    @Test
    void theCustomizerAcceptsTheUrlOfTheEnvironmentWhenItMeetsTheProfile() {
        var environment = new MockEnvironment().withProperty("spring.datasource.url", SAFE_URL);
        var customizer = new TlsProfileConfiguration().transportProfileGuard(environment, none());

        assertThatCode(() -> customizer.customize(new TomcatServletWebServerFactory())).doesNotThrowAnyException();
    }

    @Test
    void theCustomizerRefusesAUrlWithoutTheRequiredSettingsAndShowsNoCredential() {
        var environment = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://orderhub_app:db-secret@database.internal/orderhub");
        var customizer = new TlsProfileConfiguration().transportProfileGuard(environment, none());

        assertThatThrownBy(() -> customizer.customize(new TomcatServletWebServerFactory()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sslmode=verify-full")
                .hasMessageContaining("channelBinding=require")
                .satisfies(failure -> assertThat(failure.getMessage()).doesNotContain("db-secret"));
    }

    @Test
    void theCustomizerRefusesWhenThereIsNoUrlAtAll() {
        var customizer = new TlsProfileConfiguration().transportProfileGuard(new MockEnvironment(), none());

        assertThatThrownBy(() -> customizer.customize(new TomcatServletWebServerFactory()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.datasource.url must set sslmode=verify-full");
    }

    @Test
    void theAllowedGroupsAreReadFromACommaSeparatedValueAnIndexedListOrNothing() {
        assertThat(TlsProfileConfiguration.allowedGroups(new MockEnvironment())).isEmpty();
        assertThat(TlsProfileConfiguration.allowedGroups(new MockEnvironment()
                .withProperty("orderhub.security.tls.allowed-groups", "x25519, secp384r1")))
                .containsExactly("x25519", "secp384r1");
        assertThat(TlsProfileConfiguration.allowedGroups(new MockEnvironment()
                .withProperty("orderhub.security.tls.allowed-groups[0]", "x25519")
                .withProperty("orderhub.security.tls.allowed-groups[1]", "secp384r1")))
                .containsExactly("x25519", "secp384r1");
    }
}
