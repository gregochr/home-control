package org.gregochr.home.music.library;

/**
 * Why the list file, or one entry of it, is wrong. The list is fixed, so that a problem never carries the file's text
 * (docs/STEP-12B.md section 4).
 */
public enum ProblemReason {

    /** There is no file. */
    MISSING("missing"),
    /** The path is not a regular file. */
    NOT_A_FILE("not-a-file"),
    /** The file is larger than 64 KB. */
    TOO_LARGE("too-large"),
    /** The file could not be read. */
    UNREADABLE("unreadable"),
    /** The file has no content. */
    EMPTY("empty"),
    /** The file is not UTF-8 text. */
    NOT_UTF8("not-utf8"),
    /** The file is not valid YAML. */
    NOT_YAML("not-yaml"),
    /** The file holds more than one document. */
    MULTIPLE_DOCUMENTS("multiple-documents"),
    /** The file uses an alias. */
    ALIAS("alias"),
    /** The file nests more than ten deep. */
    TOO_DEEP("too-deep"),
    /** The file has no {@code entries}. */
    NO_ENTRIES("no-entries"),
    /** {@code entries} is not a map. */
    ENTRIES_NOT_A_MAP("entries-not-a-map"),
    /** There are more than 200 entries. */
    TOO_MANY_ENTRIES("too-many-entries"),
    /** A key the list does not know. */
    UNKNOWN_KEY("unknown-key"),
    /** A key written twice in one map. */
    REPEATED_KEY("repeated-key"),
    /** An entry's key is not a resource key. */
    BAD_KEY("bad-key"),
    /** An entry, or its item, is not a map. */
    NOT_A_MAP("not-a-map"),
    /** An entry has no name, or one that is blank. */
    NO_NAME("no-name"),
    /** An entry has neither {@code item} nor {@code link}, or both. */
    ITEM_OR_LINK("item-or-link"),
    /** The item's provider is not known. */
    UNKNOWN_PROVIDER("unknown-provider"),
    /** The item's type is not one the provider has. */
    UNKNOWN_TYPE("unknown-type"),
    /** The item's id does not match its type. */
    BAD_ID("bad-id"),
    /** The link is not one that can be read. */
    UNSUPPORTED_LINK("unsupported-link"),
    /** {@code shuffle} is not {@code true} or {@code false}. */
    BAD_SHUFFLE("bad-shuffle"),
    /** A station has {@code shuffle}. */
    SHUFFLE_ON_STATION("shuffle-on-station");

    private final String label;

    ProblemReason(String label) {
        this.label = label;
    }

    /**
     * The reason as the API writes it.
     *
     * @return for example {@code not-yaml}
     */
    public String label() {
        return label;
    }
}
