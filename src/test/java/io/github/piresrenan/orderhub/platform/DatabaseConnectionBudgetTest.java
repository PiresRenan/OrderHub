package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Why: every replica holds a full pool plus a readiness connection, and a rollout runs extra replicas at once.
 * Covers: replicas and maxSurge of the base manifest, the default pool size and the sum shown in the configuration
 * guide, against the 80 connections the application may use of the 100 of the reference database.
 * Prevents: a replica or pool change that exhausts the database connections without a failing test (#72).
 */
class DatabaseConnectionBudgetTest {

    private static final int BUDGET = 80;
    private static final int MIGRATION_CONNECTIONS = 2;

    @Test
    void theConnectionsOfARolloutStayWithinTheBudgetAndTheGuideShowsTheSum() throws Exception {
        var manifest = Files.readString(Path.of("infra/kubernetes/base/deployment.yaml"));
        var replicas = number(manifest, "(?m)^\\s*replicas:\\s*(\\d+)");
        var surge = number(manifest, "(?m)^\\s*maxSurge:\\s*(\\d+)");
        var properties = Files.readString(Path.of("src/main/resources/application.properties"));
        var pool = number(properties, "(?m)^orderhub\\.database\\.pool-size=\\$\\{ORDERHUB_DB_POOL_SIZE:(\\d+)}");

        var total = (replicas + surge) * (pool + 1) + MIGRATION_CONNECTIONS;

        assertThat(total).as("connections during a rollout").isLessThanOrEqualTo(BUDGET);
        assertThat(Files.readString(Path.of("docs/operations/configuration.md")))
                .contains("(" + replicas + " + " + surge + ") x (" + pool + " + 1) + " + MIGRATION_CONNECTIONS
                        + " = " + total);
    }

    private static int number(String text, String regex) {
        var matcher = Pattern.compile(regex).matcher(text);
        assertThat(matcher.find()).as(regex).isTrue();
        return Integer.parseInt(matcher.group(1));
    }
}
