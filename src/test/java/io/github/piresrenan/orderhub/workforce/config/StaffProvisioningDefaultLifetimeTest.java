package io.github.piresrenan.orderhub.workforce.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashMap;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

/**
 * Why: every one-time credential lives for 15 minutes, the Staff invitation included; a longer window is a longer
 * time to intercept and replay it.
 * Scenario: the packaged {@code application.properties}, bound to the properties record the way the application
 * binds it.
 * Covers: the default lifetime of a Staff invitation.
 * Prevents: an invitation that outlives the other credentials.
 */
class StaffProvisioningDefaultLifetimeTest {

    @Test
    void theStaffInvitationLivesForFifteenMinutesByDefault() throws Exception {
        var packaged = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        var source = new HashMap<String, Object>();
        packaged.forEach((key, value) -> source.put(key.toString(), value));

        var bound = new Binder(new MapConfigurationPropertySource(source))
                .bind("orderhub.workforce.staff-provisioning", StaffProvisioningProperties.class)
                .get();

        assertThat(bound.intentTtl()).isEqualTo(Duration.ofMinutes(15));
    }
}
