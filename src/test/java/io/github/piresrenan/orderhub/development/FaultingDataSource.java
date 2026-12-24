package io.github.piresrenan.orderhub.development;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLTransientConnectionException;
import java.util.Locale;

import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;

/**
 * Test-only wrapper of the application pool. While armed it refuses the N-th connection asked for by a request thread
 * of the web server, and records whether that thread had already made a write durable. Background threads never count.
 * It is deliberately not annotated as a configuration, so component scanning cannot pick it up.
 */
public class FaultingDataSource {

    private static final Object LOCK = new Object();
    private static int target;
    private static int asked;
    private static boolean fired;
    private static boolean written;
    private static boolean firedAfterWrite;

    /** Public so that the application accepts this class as one of its sources. */
    public FaultingDataSource() {
    }

    /** Arms the fault for the next request: the given connection, counted from one, is refused. */
    static void arm(int connectionNumber) {
        synchronized (LOCK) {
            target = connectionNumber;
            asked = 0;
            fired = false;
            written = false;
            firedAfterWrite = false;
        }
    }

    /** Disarms and tells what happened since {@link #arm}. */
    static Outcome disarm() {
        synchronized (LOCK) {
            target = 0;
            return new Outcome(fired, firedAfterWrite);
        }
    }

    record Outcome(boolean fired, boolean afterWrite) {
    }

    @Bean
    static BeanPostProcessor faultingApplicationPool() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (!"developmentDataSource".equals(beanName)) {
                    return bean;
                }
                var factory = new ProxyFactory(bean);
                factory.setProxyTargetClass(true);
                factory.addAdvice((MethodInterceptor) call -> {
                    if (!"getConnection".equals(call.getMethod().getName()) || !onRequestThread()) {
                        return call.proceed();
                    }
                    refuseWhenDue();
                    return watched((Connection) call.proceed());
                });
                return factory.getProxy();
            }
        };
    }

    private static boolean onRequestThread() {
        var name = Thread.currentThread().getName();
        return name.startsWith("http-") && name.contains("-exec-");
    }

    private static void refuseWhenDue() throws SQLTransientConnectionException {
        synchronized (LOCK) {
            if (target > 0 && ++asked == target) {
                fired = true;
                firedAfterWrite = written;
                throw new SQLTransientConnectionException("Injected: no connection available");
            }
        }
    }

    private static Connection watched(Connection connection) {
        var pending = new boolean[1];
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, arguments) -> {
                    if (method.getName().startsWith("prepare") && writes((String) arguments[0])) {
                        if (connection.getAutoCommit()) {
                            markWritten();
                        } else {
                            pending[0] = true;
                        }
                    }
                    try {
                        var result = method.invoke(connection, arguments);
                        if ("commit".equals(method.getName()) && pending[0]) {
                            markWritten();
                        }
                        if ("commit".equals(method.getName()) || "rollback".equals(method.getName())) {
                            pending[0] = false;
                        }
                        return result;
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    private static boolean writes(String sql) {
        var text = sql.stripLeading().toLowerCase(Locale.ROOT);
        return text.startsWith("insert") || text.startsWith("update") || text.startsWith("delete");
    }

    private static void markWritten() {
        synchronized (LOCK) {
            written = true;
        }
    }
}
