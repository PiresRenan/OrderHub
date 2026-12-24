package io.github.piresrenan.orderhub.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;

import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Counts the statements a test sends through a data source (OH-028 bounded-work proofs).
 *
 * <p>Every {@code execute}, {@code executeQuery}, {@code executeUpdate} and {@code executeBatch} call on a
 * statement obtained from a connection of this data source adds one. Read the counter before and after a request
 * to get the statements that request issued, then compare the count for one row with the count for many.</p>
 */
public final class StatementCountingDataSource extends DelegatingDataSource {

    private final AtomicLong executions = new AtomicLong();

    /**
     * Wraps a data source.
     *
     * @param target the data source whose statements are counted
     */
    public StatementCountingDataSource(DataSource target) {
        super(target);
    }

    /**
     * Statements executed so far through this data source.
     *
     * @return the running total
     */
    public long executions() {
        return executions.get();
    }

    @Override
    public Connection getConnection() throws SQLException {
        return counting(super.getConnection(), Connection.class);
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return counting(super.getConnection(username, password), Connection.class);
    }

    private <T> T counting(Object target, Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, arguments) -> {
            try {
                var result = method.invoke(target, arguments);
                if (method.getName().startsWith("execute")) {
                    executions.incrementAndGet();
                }
                if (result != null && method.getReturnType().isInterface()
                        && java.sql.Statement.class.isAssignableFrom(method.getReturnType())) {
                    return counting(result, method.getReturnType());
                }
                return result;
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }));
    }
}
