package io.github.piresrenan.orderhub.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Why: a transient database failure is recognized by its chain of causes.
 * Covers: every {@code catch} of a database, persistence or unavailability failure in the production sources.
 * Prevents: a translation that drops the cause and turns a repeatable failure into {@code 500} or a denial (#72).
 */
class CauseGuardsTest {

    /** A {@code catch} that is allowed to lose its cause, with the reason. */
    private record Exemption(String className, String type, String reason) {
    }

    private static final List<Exemption> EXEMPTIONS = List.of(
            new Exemption("PostgreSqlCatalogAdministrationRepository", "DuplicateKeyException",
                    "A repeated key is the answer of the request, a conflict, and not a failure of the database."),
            new Exemption("PostgreSqlCatalogAdminTransactionExecutor", "CatalogPersistenceException",
                    "A repeated key becomes a conflict; every other failure keeps its cause."),
            new Exemption("AuthenticatedUserJwtAuthenticationConverter", "AuthenticatedUserResolutionUnavailableException",
                    "Authentication answers its own 503, and keeps persistence details out of the servlet error path."));

    @Test
    void everyCaughtFailureIsPassedOn() throws IOException {
        var lost = CauseGuards.read(Path.of("src", "main", "java"));

        assertThat(lost).filteredOn(found -> EXEMPTIONS.stream().noneMatch(exemption -> matches(exemption, found)))
                .isEmpty();
    }

    @Test
    void everyExemptionIsStillNeeded() throws IOException {
        var lost = CauseGuards.read(Path.of("src", "main", "java"));

        assertThat(EXEMPTIONS).filteredOn(exemption -> lost.stream().noneMatch(found -> matches(exemption, found)))
                .isEmpty();
    }

    @Test
    void theGuardRejectsADroppedCauseAndASwallowedFailure(@TempDir Path directory) throws IOException {
        var file = directory.resolve("Sample.java");
        Files.writeString(file, """
                class Sample {
                    void dropped() {
                        try { run(); } catch (DataAccessException exception) { throw new Unavailable(); }
                    }
                    void message() {
                        try { run(); } catch (SQLException e) { throw new Unavailable(e.getMessage()); }
                    }
                    void swallowed() {
                        try { run(); } catch (IllegalStateException | ThingUnavailableException e) { run(); }
                    }
                    void kept() {
                        try { run(); } catch (DataAccessException exception) { throw new Unavailable(exception); }
                        try { run(); } catch (TransactionException exception) { throw exception; }
                    }
                }
                """, StandardCharsets.UTF_8);

        assertThat(CauseGuards.readFiles(List.of(file))).extracting(CauseGuards.Lost::type)
                .containsExactly("DataAccessException", "SQLException", "ThingUnavailableException");
    }

    private static boolean matches(Exemption exemption, CauseGuards.Lost found) {
        return exemption.className().equals(found.className()) && exemption.type().equals(found.type());
    }
}
