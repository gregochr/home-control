package org.gregochr.home.history.store;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** The one form of a time in the database: UTC with three decimals, so that the text sorts. */
final class Times {

    private static final DateTimeFormatter FORM =
        DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private Times() {
    }

    private static final long FIRST_SECOND = Instant.parse("0000-01-01T00:00:00Z").getEpochSecond();
    private static final long SECOND_AFTER_LAST = Instant.parse("+10000-01-01T00:00:00Z").getEpochSecond();

    /** Whether the time has the form's four digits of a year, without which the text would not sort. */
    static boolean writable(Instant time) {
        return time.getEpochSecond() >= FIRST_SECOND && time.getEpochSecond() < SECOND_AFTER_LAST;
    }

    static String text(Instant time) {
        return FORM.format(time);
    }

    static String earlier(String one, String other) {
        return one.compareTo(other) <= 0 ? one : other;
    }

    static String later(String one, String other) {
        return one.compareTo(other) >= 0 ? one : other;
    }
}
