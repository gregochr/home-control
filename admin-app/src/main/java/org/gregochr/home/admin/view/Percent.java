package org.gregochr.home.admin.view;

/** Turns a reported level into what a {@code <meter>} and its caption show. */
final class Percent {

    private Percent() {
    }

    /**
     * Clamps a level to 0 to 100.
     *
     * @param level a volume or a brightness
     * @return the whole percent, rounded half up
     */
    static int meter(double level) {
        return (int) Math.max(0, Math.min(100, Math.round(level)));
    }

    /**
     * Writes a level for the caption, such as {@code 60 %}.
     *
     * @param level the level
     * @return the text
     */
    static String text(double level) {
        return meter(level) + " %";
    }
}
