package org.gregochr.home.history.store;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import java.util.Set;

/**
 * Connections that die at a chosen step: every prepare, execute, commit and change of auto-commit is a step, and at
 * step {@code at} the real connection is closed, as a killed process would leave it, either before the step or just
 * after it.
 */
final class FailingConnections implements ConnectionOpener {

    private static final Set<String> STEPS = Set.of("prepareStatement", "execute", "executeQuery", "executeUpdate",
        "commit", "setAutoCommit");
    private static final int IOERR = 10;

    private final int at;
    private final boolean after;
    private int count;
    private boolean fired;

    FailingConnections(int at, boolean after) {
        this.at = at;
        this.after = after;
    }

    boolean fired() {
        return fired;
    }

    @Override
    public Connection open(String url, Properties properties) throws SQLException {
        Connection real = DriverManager.getConnection(url, properties);
        return wrap(Connection.class, real, real);
    }

    private <T> T wrap(Class<T> type, Object target, Connection real) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            boolean step = STEPS.contains(method.getName()) && !fired && ++count == at;
            if (step && !after) {
                die(real);
            }
            Object result;
            try {
                result = method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
            if (step) {
                die(real);
            }
            if (result instanceof PreparedStatement statement) {
                return wrap(PreparedStatement.class, statement, real);
            }
            return result instanceof Statement statement ? wrap(Statement.class, statement, real) : result;
        };
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private void die(Connection real) throws SQLException {
        fired = true;
        real.close();
        throw new SQLException("the process was killed", "08", IOERR);
    }
}
