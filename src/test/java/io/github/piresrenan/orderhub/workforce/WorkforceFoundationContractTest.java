package io.github.piresrenan.orderhub.workforce;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

import io.github.piresrenan.orderhub.OrderHubApplication;

class WorkforceFoundationContractTest {

    @Test
    void workforceIsDetectedAsAnIndependentApplicationModule() {

        var modules =
                ApplicationModules.of(
                        OrderHubApplication.class);

        assertThat(
                modules.getModuleByName(
                        "workforce"))
                .isPresent();
    }
}
