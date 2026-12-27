package org.gregochr.home.music.library;

/** How the list stands (docs/STEP-12B.md section 4). A client treats an entry as removed only when it is {@code ok}. */
public enum ListStatus {

    /** The served list is what the file says. */
    OK("ok"),
    /** The file is wrong, and the last good list is served. */
    STALE("stale"),
    /** No good list has been read: the entries that are right are served, which may be none. */
    INCOMPLETE("incomplete");

    private final String label;

    ListStatus(String label) {
        this.label = label;
    }

    /**
     * The status as the API writes it.
     *
     * @return for example {@code ok}
     */
    public String label() {
        return label;
    }
}
