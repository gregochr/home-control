package org.gregochr.home.deck.deck;

import org.gregochr.home.deck.events.CommandOutcome;

/**
 * Words for the deck's latest failed command (STEP-5 5b, "{@code deck_last_error}"): {@code <key> <command>:
 * <reason>}, such as {@code lounge playpause: device-offline}. The key is the resource path's last segment, the
 * reason the problem type's slug, or {@code stale} for a command dropped as stale. A part the event lacks is left
 * out. The whole text is sanitised and cut like any other value.
 */
final class ErrorText {

    private static final String DROPPED_STALE = "dropped_stale";
    private static final String STALE = "stale";
    private static final String FAILED = "failed";

    private ErrorText() {
    }

    static String of(CommandOutcome outcome) {
        StringBuilder text = new StringBuilder();
        append(text, lastSegment(outcome.resource(), '/'));
        append(text, outcome.command());
        String reason = reason(outcome);
        return Formats.text(text.isEmpty() ? reason : text + ": " + reason);
    }

    private static void append(StringBuilder text, String part) {
        if (part != null && !part.isBlank()) {
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(part);
        }
    }

    private static String reason(CommandOutcome outcome) {
        if (DROPPED_STALE.equals(outcome.status())) {
            return STALE;
        }
        String slug = lastSegment(outcome.problemType(), ':');
        return slug == null || slug.isBlank() ? FAILED : slug;
    }

    /** What follows the last {@code separator}, or the whole text if there is none; null stays null. */
    private static String lastSegment(String text, char separator) {
        return text == null ? null : text.substring(text.lastIndexOf(separator) + 1);
    }
}
