package io.github.piresrenan.orderhub.support;

import java.sql.SQLException;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Empties tables between tests of a disposable database (#68).
 *
 * <p>Evidence tables refuse {@code TRUNCATE} with a trigger, for every account. A test that needs a clean slate
 * therefore empties them in one transaction with {@code session_replication_role = replica}, which only the
 * superuser of the test container may set. No trigger is dropped or disabled: it simply does not fire in that
 * transaction, and the setting ends with it.</p>
 */
public final class TestTables {

    private TestTables() {
    }

    /**
     * Empties the given tables and everything that references them.
     *
     * @param jdbcTemplate template whose data source connects as the superuser of the test container
     * @param tables       schema-qualified table names
     */
    public static void truncate(JdbcTemplate jdbcTemplate, String... tables) {
        var dataSource = java.util.Objects.requireNonNull(jdbcTemplate.getDataSource(), "dataSource");
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("SET LOCAL session_replication_role = replica");
                statement.execute("TRUNCATE TABLE " + String.join(", ", tables) + " CASCADE");
                connection.commit();
            } catch (SQLException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("The test tables could not be emptied", exception);
        }
    }
}
