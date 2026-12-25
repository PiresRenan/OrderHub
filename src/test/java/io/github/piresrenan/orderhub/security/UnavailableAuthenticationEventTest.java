package io.github.piresrenan.orderhub.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;

/**
 * Why: an operator has to see that tokens stop being verified.
 * Covers: the event of the {@code 503} the entry point answers, without the reason of the failure.
 * Prevents: an identity outage that leaves no line in the log (#73).
 */
@ExtendWith(OutputCaptureExtension.class)
class UnavailableAuthenticationEventTest {

    @Test
    void theUnavailableAnswerRecordsOneEvent(CapturedOutput output) throws Exception {
        var response = new MockHttpServletResponse();

        new SanitizedBearerAuthenticationEntryPoint().commence(new MockHttpServletRequest(), response,
                new OAuth2AuthenticationException("temporarily_unavailable"));

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(output.getAll().lines().filter(line -> line.contains("authentication_unavailable"))).hasSize(1);
    }
}
