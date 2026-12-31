package org.gregochr.home.hue.state.model;

import java.util.Set;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;

/**
 * The first exception the service caught and only logged: what the model throws inside a listener or a queued task
 * would otherwise pass for a quiet run.
 */
final class Swallowed extends AppenderBase<ILoggingEvent> {

    /** The words of the three places that catch a RuntimeException, log it and go on. */
    private static final Set<String> CAUGHT = Set.of("The Hue event stream connection failed unexpectedly: {}",
        "What the bridge status listener was to be told could not be read: {}",
        "The bridge status listener threw {}");

    private String first;

    static Swallowed watch() {
        Swallowed swallowed = new Swallowed();
        swallowed.setContext((ch.qos.logback.classic.LoggerContext) LoggerFactory.getILoggerFactory());
        swallowed.start();
        Logger logger = logger();
        logger.setLevel(Level.WARN);
        logger.setAdditive(false);
        logger.addAppender(swallowed);
        return swallowed;
    }

    private static Logger logger() {
        return (Logger) LoggerFactory.getLogger("org.gregochr.home");
    }

    void unwatch() {
        logger().detachAppender(this);
    }

    /** The first of them, or null. */
    String first() {
        return first;
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (first == null && (event.getThrowableProxy() != null || CAUGHT.contains(event.getMessage()))) {
            first = event.getFormattedMessage();
        }
    }
}
