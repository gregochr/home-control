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
