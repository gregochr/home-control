package org.gregochr.home.admin.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import org.gregochr.home.platform.core.testing.Eventually;

/** What a test of "this never reaches a log" does with a {@link LogCapture}: the fence, and the search. */
public final class LogLeaks {

    private LogLeaks() {
    }

    /**
     * Everything one event holds that a reader of the log could see.
     *
     * @param event the event
     * @return its texts
     */
    public static List<String> textsOf(ILoggingEvent event) {
        List<String> texts = new ArrayList<>();
        texts.add(event.getFormattedMessage());
        texts.add(String.valueOf(event.getMessage()));
        texts.add(event.getLoggerName());
        texts.add(event.getThreadName());
        texts.addAll(event.getMDCPropertyMap().values());
        if (event.getArgumentArray() != null) {
            for (Object argument : event.getArgumentArray()) {
                texts.add(String.valueOf(argument));
            }
        }
        if (event.getKeyValuePairs() != null) {
            event.getKeyValuePairs().forEach(pair -> texts.add(pair.key + "=" + pair.value));
        }
        for (IThrowableProxy proxy = event.getThrowableProxy(); proxy != null; proxy = proxy.getCause()) {
            texts.add(String.valueOf(proxy.getMessage()));
        }
        return texts;
    }

    /**
     * Waits for the request line of a sentinel request, sent after every request under test had been read to the end
     * of its socket: the lines of all of them are then in the capture, and the sentinel shows the capture is alive.
     *
     * @param logs the capture
     * @param pathFragment the path the sentinel asked for
     */
    public static void awaitSentinel(LogCapture logs, String pathFragment) {
        Eventually.await("the request line of the sentinel", () -> logs.events().stream()
            .anyMatch(event -> event.getLoggerName().endsWith("ClientIdFilter")
                && event.getFormattedMessage().contains(pathFragment)));
    }

    /**
     * Checks that no text of any event holds any of the given values.
     *
     * @param logs the capture
     * @param values the ids that must not be there
     */
    public static void assertNoneLogged(LogCapture logs, String... values) {
        assertThat(logs.events()).as("something was logged, so the check can see").isNotEmpty();
        for (ILoggingEvent event : logs.events()) {
            for (String value : values) {
                assertThat(textsOf(event)).as(event.getLoggerName()).noneMatch(text -> text.contains(value));
            }
        }
    }
}
