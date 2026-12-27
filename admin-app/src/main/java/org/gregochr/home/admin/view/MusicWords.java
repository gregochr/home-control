package org.gregochr.home.admin.view;

import java.util.Map;

/** music-service's fixed words (its statuses, its problem reasons and its failures) as plain sentences. */
final class MusicWords {

    private static final Map<String, String> REASONS = Map.ofEntries(
        Map.entry("missing", "There is no list file."),
        Map.entry("not-a-file", "The list is not an ordinary file."),
        Map.entry("too-large", "The file is larger than 64 KB."),
        Map.entry("unreadable", "The file could not be read."),
        Map.entry("empty", "The file is empty."),
        Map.entry("not-utf8", "The file is not UTF-8 text."),
        Map.entry("not-yaml", "This is not valid YAML."),
        Map.entry("multiple-documents", "The file holds more than one document."),
        Map.entry("alias", "The file uses an alias, which is not allowed."),
        Map.entry("too-deep", "The file is nested too deeply."),
        Map.entry("no-entries", "The file has no entries: section."),
        Map.entry("entries-not-a-map", "entries: must hold named entries."),
        Map.entry("too-many-entries", "There are more than 200 entries."),
        Map.entry("unknown-key", "A setting the list does not know."),
        Map.entry("repeated-key", "A name is written twice."),
        Map.entry("bad-key", "A key must be a lower-case letter, then letters, digits or underscores, up to 32."),
        Map.entry("not-a-map", "The entry, or its item, must hold named settings."),
        Map.entry("no-name", "The entry has no name."),
        Map.entry("item-or-link", "Give an item or a link, and not both."),
        Map.entry("unknown-provider", "The item's provider is not known."),
        Map.entry("unknown-type", "The provider has no such type of item."),
        Map.entry("bad-id", "The item's id does not fit its type."),
        Map.entry("unsupported-link", "The link is not one that can be read."),
        Map.entry("bad-shuffle", "shuffle must be true or false."),
        Map.entry("shuffle-on-station", "A station cannot be shuffled."));

    private static final Map<String, String> SEARCH_FAILURES = Map.of(
        "problem busy", "The music service is busy with other searches. Try again in a moment.",
        "problem source-unavailable", "Apple did not give a usable answer, so there are no results. The same is said "
            + "when music.country is not set in config.yaml.",
        "problem invalid-request", "The music service did not accept that search.",
        "problem shutting-down", "The music service is stopping. Try again in a moment.",
        "timeout", "The music service did not answer in time.",
        "unreachable", "The music service could not be reached.",
        "too-large", "The music service's answer was too large to read.",
        "bad-json", "The music service's answer could not be understood.");

    private MusicWords() {
    }

    /** The status as the pill shows it. */
    static String statusName(String list) {
        return switch (list) {
            case "ok" -> "ok";
            case "stale" -> "stale";
            case "incomplete" -> "incomplete";
            default -> "unknown";
        };
    }

    /** What the status means. */
    static String statusText(String list) {
        return switch (list) {
            case "ok" -> "The list is what the file says.";
            case "stale" -> "The file is wrong, so the last good list is shown.";
            case "incomplete" -> "No right file has been read since the music service started, so the list may lack "
                + "entries.";
            default -> "The music service did not say how its list stands.";
        };
    }

    static Tone statusTone(String list) {
        return "ok".equals(list) ? Tone.GOOD : Tone.WARN;
    }

    /** A problem's reason in words; one this page does not know is shown as the service named it. */
    static String reason(String reason) {
        String words = REASONS.get(reason);
        return words == null ? "A problem this page does not know: " + reason : words;
    }

    /** Why a search gave nothing, from the reason of its read. */
    static String searchFailure(String why) {
        String words = SEARCH_FAILURES.get(why);
        return words == null ? "The search failed (" + why + ")." : words;
    }
}
