package io.github.piresrenan.orderhub.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registers the request body limit after the authentication filters, so only an authenticated body is read. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class RequestBodyLimitConfiguration {

    /** Runs after Spring Security, whose filter chain is registered at order -100. */
    private static final int AFTER_SECURITY = 0;

    @Bean
    FilterRegistrationBean<RequestBodyLimitFilter> requestBodyLimitFilter(
            @Value("${orderhub.http.max-request-body-bytes}") int maxBytes) {
        var registration = new FilterRegistrationBean<>(new RequestBodyLimitFilter(maxBytes));
        registration.setOrder(AFTER_SECURITY);
        return registration;
    }
}
