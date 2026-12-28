package org.gregochr.home.history.store;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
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
 * The program of a child JVM: opens the store on a file, with a boundary before every step of every connection,
 * which is also after the step before it, and one after the last, numbered from 1 in the order they come. Told a
 * number, it ends outright at that boundary, with no close and no hooks. Told {@link #WAIT}, it stops at each
 * boundary, says so, and goes on when it is told to: what is on the disk meanwhile is what a kill there would leave.
 */
public final class KilledSetup {

    static final int HALTED = 75;
    static final String WAIT = "wait";
    static final String AT = "at boundary ";
    static final String DONE = "set up";
    private static final Set<String> STEPS = Set.of("prepareStatement", "execute", "executeQuery", "executeUpdate",
        "commit", "setAutoCommit", "close");

    private final int dieAt;
    private final BufferedReader told;
    private int boundary;

    private KilledSetup(int dieAt, BufferedReader told) {
        this.dieAt = dieAt;
        this.told = told;
    }

    /**
     * Runs the set-up.
     *
     * @param arguments the database file, and the boundary to die at or {@link #WAIT}
     * @throws StoreException if the store does not open
     */
    public static void main(String[] arguments) throws StoreException {
        boolean waiting = WAIT.equals(arguments[1]);
        KilledSetup setup = new KilledSetup(waiting ? 0 : Integer.parseInt(arguments[1]),
            waiting ? new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)) : null);
        ManualClock clock = new ManualClock(Instant.parse("2027-01-10T08:00:00Z"));
        StoreSettings settings = new StoreSettings(Path.of(arguments[0]), 0, () -> 1, clock, clock.ticker(),
            new ManualScheduler(clock), (url, properties) -> {
                setup.boundary();
                return setup.wrap(Connection.class, DriverManager.getConnection(url, properties));
            });
        try (HistoryStore store = new HistoryStore(settings)) {
            store.open();
            setup.boundary();
            System.out.println(DONE);
        }
    }

    private void boundary() {
        boundary++;
        if (boundary == dieAt) {
            Runtime.getRuntime().halt(HALTED);
        }
        if (told != null) {
            System.out.println(AT + boundary);
            System.out.flush();
            try {
                told.readLine();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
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
