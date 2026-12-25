package io.github.piresrenan.orderhub.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/**
 * Why: the session limits only protect the database when the shorter limit is the one that fires first.
 * Covers: the defaults, the order lock wait &lt; statement &lt; idle session, the pool range and the options string.
 * Prevents: a configuration that silently makes a limit unreachable or the pool unbounded (#72).
 */
class DatabaseLimitsTest {

    @Test
    void defaultsAreThreeTenAndFifteenSecondsWithTenConnections() {
        var limits = DatabaseLimits.from(new MockEnvironment());

        assertThat(limits.poolSize()).isEqualTo(10);
        assertThat(limits.sessionOptions()).isEqualTo(
                "-c lock_timeout=3000 -c statement_timeout=10000 -c idle_in_transaction_session_timeout=15000");
    }

    @Test
    void aLockWaitNotShorterThanTheStatementIsRefusedWithTheKey() {
        var environment = new MockEnvironment().withProperty("orderhub.database.lock-timeout", "10s");

        assertThatThrownBy(() -> DatabaseLimits.from(environment))
                .hasMessageContaining("orderhub.database.lock-timeout must be shorter than");
    }

    @Test
    void aStatementNotShorterThanTheIdleSessionIsRefusedWithTheKey() {
        var environment = new MockEnvironment().withProperty("orderhub.database.statement-timeout", "15s");

        assertThatThrownBy(() -> DatabaseLimits.from(environment))
                .hasMessageContaining("orderhub.database.statement-timeout must be shorter than");
    }

    @Test
    void thePoolSizeIsLimitedToTwoThroughFifty() {
        assertThat(DatabaseLimits.from(new MockEnvironment().withProperty("orderhub.database.pool-size", "2"))
                .poolSize()).isEqualTo(2);
        assertThat(DatabaseLimits.from(new MockEnvironment().withProperty("orderhub.database.pool-size", "50"))
                .poolSize()).isEqualTo(50);
        for (var size : new String[] {"1", "51", "0", "-3"}) {
            var environment = new MockEnvironment().withProperty("orderhub.database.pool-size", size);
            assertThatThrownBy(() -> DatabaseLimits.from(environment))
                    .hasMessageContaining("orderhub.database.pool-size must be from 2 to 50");
        }
    }

    @Test
    void aNonPositiveLimitIsRefused() {
        assertThatThrownBy(() -> new DatabaseLimits(10, Duration.ZERO, Duration.ofSeconds(10), Duration.ofSeconds(15)))
                .hasMessageContaining("lock-timeout must be a positive duration");
    }
}
