package org.gregochr.home.admin.testing;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.slf4j.LoggerFactory;

/**
 * Collects what one logger writes, at the level a test asks for, and puts the logger back on {@link #close()}. Server
 * threads log while a test reads, so the list is one that can be read at any time.
 */
public final class LogCapture extends AppenderBase<ILoggingEvent> implements AutoCloseable {

    private final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();
    private final Logger logger;
    private final Level before;

    /**
     * Starts collecting.
     *
     * @param name the logger's name, {@link Logger#ROOT_LOGGER_NAME} for the root
     * @param level the level to collect at
     */
    public LogCapture(String name, Level level) {
        logger = (Logger) LoggerFactory.getLogger(name);
        before = logger.getLevel();
        logger.setLevel(level);
        start();
        logger.addAppender(this);
    }

    @Override
    protected void append(ILoggingEvent event) {
        events.add(event);
    }

    /**
     * Gives every event so far.
     *
     * @return the events, oldest first
     */
    public List<ILoggingEvent> events() {
        return List.copyOf(events);
    }

    /**
     * Gives the formatted message of every event so far.
     *
     * @return the messages, oldest first
     */
    public List<String> messages() {
        return events.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** Forgets what was collected. */
    public void clear() {
        events.clear();
    }

    @Override
    public void close() {
        logger.detachAppender(this);
        stop();
        logger.setLevel(before);
    }
}
