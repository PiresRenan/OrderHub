package io.github.piresrenan.orderhub.support;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Creates the two production database accounts in a disposable PostgreSQL container with the real
 * {@code infra/postgres/roles.sql}, run by psql exactly as an operator would run it (#68).
 */
public final class DatabaseAccounts {

    /** Schema owner; the only account that migrates. */
    public static final String OWNER = "orderhub_owner";

    /** Account the application connects with. */
    public static final String APP = "orderhub_app";

    /** Synthetic password of the owner account. */
    public static final String OWNER_PASSWORD = "synthetic-owner-password";

    /** Synthetic password of the application account. */
    public static final String APP_PASSWORD = "synthetic-application-password";

    private static final Path ROLES = Path.of("infra", "postgres", "roles.sql");

    private DatabaseAccounts() {
    }

    /**
     * Runs {@code roles.sql} against one database of the container; safe to repeat.
     *
     * @param container started container
     * @param database  database that receives the owner's grants
     */
    public static void install(PostgreSQLContainer container, String database) {
        container.copyFileToContainer(MountableFile.forHostPath(ROLES.toAbsolutePath()), "/tmp/roles.sql");
        ExecResult result;
        try {
            result = container.execInContainer("psql", "--no-psqlrc", "--set", "ON_ERROR_STOP=1",
                    "--username", container.getUsername(), "--dbname", database,
                    "--set", "owner_password=" + OWNER_PASSWORD, "--set", "app_password=" + APP_PASSWORD,
                    "--file", "/tmp/roles.sql");
        } catch (Exception exception) {
            throw new IllegalStateException("roles.sql could not run", exception);
        }
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("roles.sql failed: " + result.getStderr());
        }
    }

    /**
     * JDBC URL of a database of the container.
     *
     * @param container started container
     * @param database  database name
     * @return JDBC URL
     */
    public static String url(PostgreSQLContainer container, String database) {
        return "jdbc:postgresql://" + container.getHost() + ":" + container.getMappedPort(5432) + "/" + database;
    }

    /**
     * Opens a plain JDBC connection as one of the two accounts.
     *
     * @param container started container
     * @param database  database name
     * @param account   {@link #OWNER} or {@link #APP}
     * @return open connection; the caller closes it
     * @throws SQLException when the connection fails
     */
    public static java.sql.Connection connect(PostgreSQLContainer container, String database, String account)
            throws SQLException {
        var properties = new Properties();
        properties.setProperty("user", account);
        properties.setProperty("password", OWNER.equals(account) ? OWNER_PASSWORD : APP_PASSWORD);
        return DriverManager.getConnection(url(container, database), properties);
    }
}
