package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * A line saying a read failed.
 *
 * @param bannerText what could not be read and why, in words; never a body or an address
 */
public record Banner(String bannerText) {

    /**
     * Checks the text.
     *
     * @throws NullPointerException if the text is null
     */
    public Banner {
        Objects.requireNonNull(bannerText, "bannerText");
    }
}
