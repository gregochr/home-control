package org.gregochr.home.sonos.testing;

import java.util.List;
import java.util.function.Predicate;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

/**
 * Captures every log event of this project's own loggers ({@code org.gregochr}) with the root logger at TRACE, and
 * everything an event carries. Only the project's loggers: with the root at TRACE the JDK's own loggers (its HTTP
 * server logs each request line) would join in, and whether they do depends on what an earlier test left in the
 * JVM, so a test could not tell what its own code logged.
 */
public final class LogCapture implements AutoCloseable {

    private static final String OWN = "org.gregochr.";

    private final Predicate<String> wanted;

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final Level previous = root.getLevel();
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>() {
        @Override
        protected void append(ILoggingEvent event) {
            if (wanted.test(event.getLoggerName())) {
                super.append(event);
            }
        }
    };

    /** Captures every event of the project's loggers. */
    public LogCapture() {
        this(name -> name.startsWith(OWN));
    }

    /**
     * Captures the events of one class's logger only, for a test of what that class logs: another component that
     * logs while the test runs (a discovery round on a thread an earlier test left behind, a context another test
     * class kept) is then not caught, so an exact assertion cannot be broken by something it does not test.
     *
     * @param source the class whose logger is captured (a logger named for a class nested in it is captured too)
     */
    public LogCapture(Class<?> source) {
        this(name -> name.equals(source.getName()) || name.startsWith(source.getName() + "$"));
    }

    private LogCapture(Predicate<String> wanted) {
        this.wanted = wanted;
        appender.start();
        root.addAppender(appender);
        root.setLevel(Level.TRACE);
    }

    /** Each event as one string: its message with arguments filled in, its arguments and its throwable chain. */
    public List<String> everything() {
        return List.copyOf(appender.list).stream().map(LogCapture::describe).toList();
    }

    /** As {@link #everything()}, for the events of the loggers under the prefix only. */
    public List<String> everythingFrom(String loggerPrefix) {
        return List.copyOf(appender.list).stream().filter(event -> event.getLoggerName().startsWith(loggerPrefix))
            .map(LogCapture::describe).toList();
    }

    /** The events themselves, for a test of their level. */
    public List<ILoggingEvent> events() {
        return List.copyOf(appender.list);
    }

    /** The formatted messages only. */
    public List<String> messages() {
        return List.copyOf(appender.list).stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String describe(ILoggingEvent event) {
        StringBuilder text = new StringBuilder(event.getFormattedMessage());
        if (event.getArgumentArray() != null) {
            for (Object argument : event.getArgumentArray()) {
                text.append(' ').append(argument);
            }
        }
        for (IThrowableProxy proxy = event.getThrowableProxy(); proxy != null; proxy = proxy.getCause()) {
            text.append(' ').append(proxy.getClassName()).append(' ').append(proxy.getMessage());
        }
        return text.toString();
    }

    @Override
    public void close() {
        root.detachAppender(appender);
        root.setLevel(previous);
        appender.stop();
    }
}
