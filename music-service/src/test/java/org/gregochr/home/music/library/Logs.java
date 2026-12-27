package org.gregochr.home.music.library;

import java.util.List;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** What one class logs while this is open. */
final class Logs implements AutoCloseable {

    private final Logger logger;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    Logs(Class<?> source) {
        logger = (Logger) LoggerFactory.getLogger(source);
        appender.start();
        logger.addAppender(appender);
    }

    List<String> at(Level level) {
        return appender.list.stream().filter(event -> event.getLevel() == level)
            .map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** The messages of the exceptions logged with any event, which would print their stack traces. */
    List<String> throwables() {
        return appender.list.stream().filter(event -> event.getThrowableProxy() != null)
            .map(event -> event.getThrowableProxy().getMessage()).toList();
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
    }
}
