package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Why: the schema owner credential must reach only the migration step, never the application (#68, OH-034).
 * Scenario: the committed Kubernetes, Compose and example-environment definitions.
 * Covers: the migration Job outside the base and its hardening, its own Secret, the Compose migrate service, the
 * application waiting for it, and the example file carrying no password.
 * Prevents: an owner credential in the Deployment, a Job that retries forever or never cleans up, and a published
 * default password.
 */
class MigrationManifestTest {

    @Test
    void theJobIsOutsideTheBaseHardenedBoundedAndUsesItsOwnSecret() throws IOException {
        var job = read("infra/kubernetes/migration/job.yaml");

        assertThat(job).contains("kind: Job", "restartPolicy: Never", "backoffLimit: 0", "activeDeadlineSeconds: 300",
                "ttlSecondsAfterFinished: 3600", "- migrate", "name: orderhub-database-migrator",
                "runAsNonRoot: true", "readOnlyRootFilesystem: true", "allowPrivilegeEscalation: false",
                "automountServiceAccountToken: false", "type: RuntimeDefault", "- ALL");
        assertThat(job).doesNotContain("name: orderhub-database\n");
        // The retained profile makes the command check its own connection before it opens it.
        assertThat(job).contains("            - name: SPRING_PROFILES_ACTIVE\n              value: retained\n");
        assertThat(read("infra/kubernetes/base/kustomization.yaml")).doesNotContain("migration", "job.yaml");
        assertThat(read("infra/kubernetes/base/deployment.yaml")).doesNotContain("migrator");
        assertThat(read("infra/kubernetes/overlays/local/kustomization.yaml")).doesNotContain("migration");
        assertThat(read("infra/kubernetes/overlays/scale/kustomization.yaml")).doesNotContain("migration");
    }

    @Test
    void composeMigratesBeforeTheApplicationAndTheApplicationNeverMigrates() throws IOException {
        var compose = read("compose.yaml");

        assertThat(compose).contains("  migrate:", "command: [\"migrate\"]", "SPRING_DATASOURCE_USERNAME: orderhub_owner",
                "SPRING_DATASOURCE_USERNAME: orderhub_app", "condition: service_completed_successfully",
                "SPRING_FLYWAY_ENABLED: \"false\"", "/docker-entrypoint-initdb.d/10-roles.sql:ro");
        assertThat(compose).contains("ORDERHUB_DB_OWNER_PASSWORD:?", "ORDERHUB_DB_APP_PASSWORD:?");
        var application = compose.substring(compose.indexOf("  orderhub:\n"));
        assertThat(application).doesNotContain("orderhub_owner", "ORDERHUB_DB_OWNER_PASSWORD");
    }

    @Test
    void theDatabaseProbesAskOverTcpBecauseTheInitialisationServerOnlyListensOnTheSocket() throws IOException {
        assertThat(read("compose.yaml")).contains("pg_isready --host=127.0.0.1 --username=");
        assertThat(read("infra/kubernetes/ci/postgres-fixture.yaml")).contains("pg_isready\n"
                + "                  --host=127.0.0.1\n");
    }

    @Test
    void theExampleEnvironmentCarriesNoPassword() throws IOException {
        var example = read(".env.example");

        for (var name : new String[] {"ORDERHUB_DB_PASSWORD", "ORDERHUB_DB_OWNER_PASSWORD", "ORDERHUB_DB_APP_PASSWORD"}) {
            assertThat(example.lines().filter(line -> line.startsWith(name + "="))).containsExactly(name + "=");
        }
    }

    private static String read(String path) throws IOException {
        return Files.readString(Path.of(path), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
