package io.github.piresrenan.orderhub.support;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Proves that a database operation really waits for a lock before the lock is released (#71).
 *
 * <p>The harness opens the connection that holds the lock, runs the second operation on another thread, polls
 * {@code pg_blocking_pids} until the waiting backends list the holder, and only then releases the lock. A test
 * that expects a wait therefore fails when the production code stops taking the lock: the second operation
 * finishes without ever being blocked, or no backend waits within the observation window, and the failure
 * lists the locks that were seen.</p>
 */
public final class LockWaitHarness {

    /** Longest time to wait for the expected backends to block. */
    public static final long OBSERVATION_SECONDS = 5;
    /** Pause between two samples of the lock view. */
    public static final long POLL_MILLIS = 10;
    private static final long RESULT_SECONDS = 20;

    private LockWaitHarness() {
    }

    /** Takes a lock on the holder connection, which already runs inside a transaction. */
    @FunctionalInterface
    public interface Holder {
        /**
         * Acquires the lock to hold.
         *
         * @param connection the holder connection, with auto-commit off
         * @throws SQLException when the lock cannot be taken
         */
        void acquire(Connection connection) throws SQLException;
    }

    /**
     * Holds a lock, runs the second operation and releases the lock once one backend waits for it.
     *
     * @param dataSource the data source the holder connection comes from
     * @param holder     takes the lock to hold
     * @param second     the operation that must wait; it runs on its own thread
     * @param <T>        result type of the second operation
     * @return the result of the second operation, after the lock was released
     * @throws Exception what the second operation threw, or an assertion error when no wait was observed
     */
    public static <T> T runWhileHeld(DataSource dataSource, Holder holder, Callable<T> second) throws Exception {
        return runWhileHeld(dataSource, holder, 1, second);
    }

    /**
     * Holds a lock, runs the second operation and releases the lock once enough backends wait for it.
     *
     * @param dataSource     the data source the holder connection comes from
     * @param holder         takes the lock to hold
     * @param expectedWaiters number of backends that must be blocked by the holder before it releases
     * @param second         the operation that must wait; it runs on its own thread
     * @param <T>            result type of the second operation
     * @return the result of the second operation, after the lock was released
     * @throws Exception what the second operation threw, or an assertion error when no wait was observed
     */
    public static <T> T runWhileHeld(DataSource dataSource, Holder holder, int expectedWaiters, Callable<T> second)
            throws Exception {
        Objects.requireNonNull(dataSource, "dataSource");
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(second, "second");
        if (expectedWaiters < 1) {
            throw new IllegalArgumentException("At least one waiter is expected");
        }
        var executor = Executors.newSingleThreadExecutor();
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            var holderPid = backendPid(connection);
            holder.acquire(connection);
            Future<T> future = executor.submit(second);
            try {
                awaitBlockedBy(connection, holderPid, expectedWaiters, future);
                connection.commit();
            } catch (RuntimeException | Error | SQLException failure) {
                connection.rollback();
                throw failure;
            }
            return resultOf(future);
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Waits until the given backend is blocked, for operations whose holder is itself a running scope.
     *
     * @param jdbc       template used to sample the lock view
     * @param waiterPid  backend that is expected to wait
     * @param holderPid  backend that must be among its blockers
     * @return the backends that block the waiter
     */
    public static List<Integer> awaitBlockedBy(JdbcTemplate jdbc, int waiterPid, int holderPid) {
        return poll(jdbc, "SELECT pg_blocking_pids(?)::text", waiterPid, holderPid);
    }

    /**
     * Waits until the given backend is blocked by any other backend.
     *
     * @param jdbc      template used to sample the lock view
     * @param waiterPid backend that is expected to wait
     * @return the backends that block the waiter
     */
    public static List<Integer> awaitBlocked(JdbcTemplate jdbc, int waiterPid) {
        return poll(jdbc, "SELECT pg_blocking_pids(?)::text", waiterPid, null);
    }

    /**
     * Waits until any backend is blocked behind an advisory lock held by another backend.
     *
     * @param jdbc template used to sample the lock view
     * @return the backends that block the first waiter seen
     */
    public static List<Integer> awaitAdvisoryWait(JdbcTemplate jdbc) {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(OBSERVATION_SECONDS);
        do {
            var waiting = jdbc.queryForList("""
                    SELECT pg_blocking_pids(pid)::text FROM pg_locks
                    WHERE locktype = 'advisory' AND NOT granted AND cardinality(pg_blocking_pids(pid)) > 0
                    """, String.class);
            if (!waiting.isEmpty()) {
                return parse(waiting.getFirst());
            }
            pause();
        } while (System.nanoTime() < deadline);
        throw new AssertionError("No backend waited for an advisory lock. " + describeWaits(jdbc));
    }

    private static List<Integer> poll(JdbcTemplate jdbc, String sql, int waiterPid, Integer holderPid) {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(OBSERVATION_SECONDS);
        do {
            var blockers = parse(jdbc.queryForObject(sql, String.class, waiterPid));
            if (!blockers.isEmpty() && (holderPid == null || blockers.contains(holderPid))) {
                return blockers;
            }
            pause();
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Backend " + waiterPid + " was not blocked"
                + (holderPid == null ? "" : " by backend " + holderPid) + ". " + describeWaits(jdbc));
    }

    private static void awaitBlockedBy(Connection connection, int holderPid, int expectedWaiters, Future<?> second)
            throws SQLException {
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(OBSERVATION_SECONDS);
        var waiting = 0;
        do {
            waiting = countBlockedBy(connection, holderPid);
            if (waiting >= expectedWaiters) {
                return;
            }
            if (second.isDone()) {
                throw new AssertionError("The second operation finished without waiting for the lock held by backend "
                        + holderPid + ". " + describeWaits(connection));
            }
            pause();
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Expected " + expectedWaiters + " backend(s) blocked by backend " + holderPid
                + " but saw " + waiting + ". " + describeWaits(connection));
    }

    /** Reads {@code pg_locks}: unlike {@code pg_stat_activity}, it is not cached for the holder's transaction. */
    private static int countBlockedBy(Connection connection, int holderPid) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted AND ? = ANY (pg_blocking_pids(pid))")) {
            statement.setInt(1, holderPid);
            try (var rows = statement.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    private static String describeWaits(JdbcTemplate jdbc) {
        return "Ungranted locks: " + jdbc.queryForList("""
                SELECT format('pid=%s %s %s blockers=%s', pid, locktype, mode, pg_blocking_pids(pid))
                FROM pg_locks WHERE NOT granted
                """, String.class);
    }

    private static String describeWaits(Connection connection) throws SQLException {
        var seen = new ArrayList<String>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT format('pid=%s %s %s blockers=%s', pid, locktype, mode, pg_blocking_pids(pid))
                FROM pg_locks WHERE NOT granted
                """); ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                seen.add(rows.getString(1));
            }
        }
        return "Ungranted locks: " + seen;
    }

    private static int backendPid(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_backend_pid()");
                var rows = statement.executeQuery()) {
            rows.next();
            return rows.getInt(1);
        }
    }

    private static <T> T resultOf(Future<T> future) throws Exception {
        try {
            return future.get(RESULT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            if (exception.getCause() instanceof Exception cause) {
                throw cause;
            }
            if (exception.getCause() instanceof Error error) {
                throw error;
            }
            throw exception;
        }
    }

    private static List<Integer> parse(String pids) {
        var text = Objects.requireNonNull(pids).replace("{", "").replace("}", "").trim();
        var parsed = new ArrayList<Integer>();
        if (!text.isEmpty()) {
            for (var part : text.split(",")) {
                parsed.add(Integer.valueOf(part.trim()));
            }
        }
        return parsed;
    }

    private static void pause() {
        try {
            Thread.sleep(POLL_MILLIS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while observing a lock wait", exception);
        }
    }
}
