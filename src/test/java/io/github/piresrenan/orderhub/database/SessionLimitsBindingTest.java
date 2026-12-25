package io.github.piresrenan.orderhub.database;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.zaxxer.hikari.HikariDataSource;

/**
 * Why: the pool connects as soon as a property of its wait is bound from the environment, and a started pool accepts
 * no more session options.
 * Covers: the application pool and the readiness pool with the pool wait set by an environment variable, and session
 * options set as a pool property or in the URL.
 * Prevents: a service that does not start with a common Spring setting, and session limits replaced without notice.
 */
class SessionLimitsBindingTest {

    private static final PostgreSQLContainer DATABASE = new PostgreSQLContainer(DockerImageName.parse(
            "postgres:18.6-trixie@sha256:4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
            .asCompatibleSubstituteFor("postgres"));

    @BeforeAll
    static void startDatabase() {
        DATABASE.start();
    }

    @AfterAll
    static void stopDatabase() {
        DATABASE.stop();
    }

    @Test
    void thePoolWaitOfTheEnvironmentKeepsTheSessionLimitsOfTheService() {
        runner().withInitializer(context -> context.getEnvironment().getPropertySources()
                .addFirst(new SystemEnvironmentPropertySource("synthetic-systemEnvironment",
                        Map.of("SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT", "4000"))))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var application = context.getBean("dataSource", HikariDataSource.class);
                    assertThat(application.getConnectionTimeout()).isEqualTo(4000);
                    assertSessionLimits(application);
                    var readiness = context.getBean(DatabaseConfiguration.READINESS, HikariDataSource.class);
                    assertThat(readiness.getConnectionTimeout()).isEqualTo(1000);
                    assertSessionLimits(readiness);
                });
    }

    @Test
    void sessionOptionsSetAsAPoolPropertyAreRefused() {
        runner().withPropertyValues("spring.datasource.hikari.data-source-properties.options=-c lock_timeout=0")
                .run(context -> assertThat(context).getFailure()
                        .hasStackTraceContaining("spring.datasource.hikari.data-source-properties:")
                        .hasStackTraceContaining("orderhub.database."));
    }

    @Test
    void sessionOptionsSetInTheDatabaseUrlAreRefusedWithoutRepeatingTheUrl() {
        runner().withPropertyValues("spring.datasource.url=jdbc:postgresql://127.0.0.1:1/synthetic-database"
                        + "?options=-c%20lock_timeout%3D0")
                .run(context -> assertThat(context).getFailure()
                        .hasStackTraceContaining("spring.datasource.url or in")
                        .hasStackTraceContaining("orderhub.database.")
                        .satisfies(failure -> assertThat(failure).rootCause().message()
                                .doesNotContain("synthetic-database", "lock_timeout%3D0")));
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
                .withUserConfiguration(DatabaseConfiguration.class)
                .withPropertyValues("spring.datasource.url=" + DATABASE.getJdbcUrl(),
                        "spring.datasource.username=" + DATABASE.getUsername(),
                        "spring.datasource.password=" + DATABASE.getPassword());
    }

    private static void assertSessionLimits(DataSource source) throws SQLException {
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            for (var limit : Map.of("lock_timeout", "3s", "statement_timeout", "10s",
                    "idle_in_transaction_session_timeout", "15s").entrySet()) {
                try (var result = statement.executeQuery("SHOW " + limit.getKey())) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getString(1)).as(limit.getKey()).isEqualTo(limit.getValue());
                }
            }
        }
    }
}
