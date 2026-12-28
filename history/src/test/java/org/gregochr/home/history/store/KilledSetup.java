package org.gregochr.home.history.store;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Set;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;

/**
 * The program of a child JVM: opens the store on a file and ends the process outright, with no close and no hooks,
 * at one boundary of the set-up. There is a boundary before every step of every connection, which is also after the
 * step before it, and one after the last: numbered from 1 in the order they come. It ends with {@link #HALTED} at the
 * boundary, or {@link #OPENED} if there were fewer.
 */
public final class KilledSetup {

    static final int HALTED = 75;
    static final int OPENED = 0;
    private static final Set<String> STEPS = Set.of("prepareStatement", "execute", "executeQuery", "executeUpdate",
        "commit", "setAutoCommit", "close");

    private final int at;
    private int boundary;

    private KilledSetup(int at) {
        this.at = at;
    }

    /**
     * Runs the set-up.
     *
     * @param arguments the database file, and the boundary to die at
     * @throws StoreException if the store does not open
     */
    public static void main(String[] arguments) throws StoreException {
        KilledSetup killer = new KilledSetup(Integer.parseInt(arguments[1]));
        ManualClock clock = new ManualClock(Instant.parse("2027-01-10T08:00:00Z"));
        StoreSettings settings = new StoreSettings(Path.of(arguments[0]), 0, () -> 1, clock, clock.ticker(),
            new ManualScheduler(clock), (url, properties) -> {
                killer.boundary();
                return killer.wrap(Connection.class, DriverManager.getConnection(url, properties));
            });
        try (HistoryStore store = new HistoryStore(settings)) {
            store.open();
            killer.boundary();
        }
    }

    private void boundary() {
        if (++boundary == at) {
            Runtime.getRuntime().halt(HALTED);
        }
    }

    private <T> T wrap(Class<T> type, Object target) {
        InvocationHandler handler = (proxy, method, arguments) -> {
            if (STEPS.contains(method.getName())) {
                boundary();
            }
            Object result;
            try {
                result = method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause() instanceof SQLException cause ? cause : e;
            }
            if (result instanceof PreparedStatement statement) {
                return wrap(PreparedStatement.class, statement);
            }
            return result instanceof Statement statement ? wrap(Statement.class, statement) : result;
        };
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
