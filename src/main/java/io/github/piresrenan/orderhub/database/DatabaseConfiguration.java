package io.github.piresrenan.orderhub.database;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.jdbc.DataSourceUnwrapper;
import org.springframework.boot.jdbc.health.DataSourceHealthIndicator;
import org.springframework.context.EnvironmentAware;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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
    static BeanPostProcessor databaseSessionLimits() {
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

    /** Adds the session options to a pool before its first connection is opened. */
    static final class SessionLimitsPostProcessor implements BeanPostProcessor, EnvironmentAware {

        private Environment environment;

        @Override
        public void setEnvironment(Environment environment) {
            this.environment = environment;
        }

        @Override
        public Object postProcessBeforeInitialization(Object bean, String beanName) {
            if (bean instanceof HikariDataSource pool) {
                var limits = DatabaseLimits.from(environment);
                var existing = pool.getDataSourceProperties().getProperty("options");
                var options = existing == null || existing.isBlank() ? limits.sessionOptions()
                        : existing + " " + limits.sessionOptions();
                pool.addDataSourceProperty("options", options);
            }
            return bean;
        }
    }
}
