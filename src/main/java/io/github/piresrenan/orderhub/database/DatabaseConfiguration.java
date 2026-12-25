package io.github.piresrenan.orderhub.database;

import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.jdbc.DataSourceUnwrapper;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.zaxxer.hikari.HikariConfigMXBean;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Applies the session limits to every application pool and gives readiness a pool of its own.
 *
 * <p>Readiness has one connection and a one second wait, so a pool exhausted by traffic keeps the replica in
 * service: the requests receive a retryable response, and only a database that does not answer removes the
 * replica.</p>
 */
@Configuration(proxyBeanMethods = false)
class DatabaseConfiguration {

    /** Name of the qualifier of the readiness pool. */
    static final String READINESS = "readinessDataSource";

    private static final int READINESS_WAIT_MILLIS = 1_000;

    @Bean
    static SessionLimitsPostProcessor databaseSessionLimits() {
        return new SessionLimitsPostProcessor();
    }

    @Bean(name = READINESS, defaultCandidate = false)
    @Qualifier(READINESS)
    HikariDataSource readinessDataSource(DataSource applicationDataSource) {
        // The application pool may be wrapped, for example to observe it.
        var application = DataSourceUnwrapper.unwrap(applicationDataSource, HikariConfigMXBean.class, HikariDataSource.class);
        if (application == null) {
            throw new IllegalStateException("The application database pool is not a HikariCP pool");
        }
        var pool = new HikariDataSource();
        pool.setPoolName("orderhub-readiness");
        pool.setJdbcUrl(application.getJdbcUrl());
        pool.setUsername(application.getUsername());
        pool.setPassword(application.getPassword());
        pool.setMaximumPoolSize(1);
        pool.setMinimumIdle(1);
        pool.setConnectionTimeout(READINESS_WAIT_MILLIS);
        pool.setValidationTimeout(READINESS_WAIT_MILLIS);
        return pool;
    }

    @Bean
    HandlerExceptionResolver transientFailureResolver() {
        return new TransientFailureResolver(
                request -> "POST".equals(request.getMethod()) && "/orders".equals(request.getRequestURI()));
    }

    @Bean
    HealthIndicator readinessDatabase(@Qualifier(READINESS) DataSource readinessDataSource) {
        return new DataSourceHealthIndicator(readinessDataSource, "SELECT 1");
    }

    /**
     * Sets the session options of a pool before any property is bound to it: binding may open a connection, which
     * seals the pool. A pool property bound afterwards must not replace the options, and a parameter of the URL wins
     * over the pool in the driver, so both are checked at the end.
     */
    static final class SessionLimitsPostProcessor implements BeanPostProcessor, EnvironmentAware, PriorityOrdered {

        /** The driver does not decode the names of the URL parameters, so the literal name is the only spelling. */
        private static final Pattern OPTIONS_IN_URL = Pattern.compile("[?&]options(=|&|$)");

        private Environment environment;

        @Override
        public void setEnvironment(Environment environment) {
            this.environment = environment;
        }

        @Override
        public int getOrder() {
            return Ordered.HIGHEST_PRECEDENCE;
        }

        @Override
        public Object postProcessBeforeInitialization(Object bean, String beanName) {
            if (bean instanceof HikariDataSource pool) {
                pool.addDataSourceProperty("options", DatabaseLimits.from(environment).sessionOptions());
            }
            return bean;
        }

        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
            if (bean instanceof HikariDataSource pool && (!DatabaseLimits.from(environment).sessionOptions()
                    .equals(pool.getDataSourceProperties().get("options"))
                    || pool.getJdbcUrl() != null && OPTIONS_IN_URL.matcher(pool.getJdbcUrl()).find())) {
                throw new IllegalStateException("The session limits must not be replaced by \"options\", in "
                        + "spring.datasource.url or in spring.datasource.hikari.data-source-properties: change them "
                        + "with orderhub.database.*");
            }
            return bean;
        }
    }
}
