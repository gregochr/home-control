package org.gregochr.home.admin.view;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * What every page's frame prints: the title, the refresh, the sidebar's links and service dots.
 *
 * @param frameTitle the page's title
 * @param frameRefreshes whether the page reloads itself
 * @param frameRefreshSeconds the seconds between reloads, 0 when it does not
 * @param frameNav the sidebar's links
 * @param frameDots the services' dots
 */
public record Frame(String frameTitle, boolean frameRefreshes, int frameRefreshSeconds, List<Nav> frameNav,
        List<Dot> frameDots) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public Frame {
        Objects.requireNonNull(frameTitle, "frameTitle");
        frameNav = List.copyOf(frameNav);
        frameDots = List.copyOf(frameDots);
    }

    /**
     * One link of the sidebar.
     *
     * @param navText the link's text
     * @param navPath the path it goes to, without its leading slash (the template writes that, so a tag never supplies
     *     the start of an address); empty for the Devices page
     * @param navCurrent whether it is the page being shown
     */
    public record Nav(String navText, String navPath, boolean navCurrent) {

        private static final Pattern NAV_PATH = Pattern.compile("[a-z0-9-]*");

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if a part is null
         * @throws IllegalArgumentException if the path holds anything but lowercase letters, digits and hyphens
         */
        public Nav {
            Objects.requireNonNull(navText, "navText");
            Objects.requireNonNull(navPath, "navPath");
            if (!NAV_PATH.matcher(navPath).matches()) {
                throw new IllegalArgumentException("a nav path holds only a-z, 0-9 and hyphens");
            }
        }
    }

    /**
     * Builds a frame.
     *
     * @param title the page's title
     * @param refreshSeconds the configured refresh in seconds, 0 for none
     * @param dots the services' dots
     * @return the frame, whose only link so far is Devices
     */
    static Frame of(String title, int refreshSeconds, List<Dot> dots) {
        return new Frame(title, refreshSeconds > 0, refreshSeconds, List.of(new Nav("Devices", "", true)), dots);
    }
}
