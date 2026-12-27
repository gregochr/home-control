package org.gregochr.home.admin.client;

import org.gregochr.home.platform.core.media.ShareLink;

/** The platform's share-link reader, for the check of the search box: a link to an item may be longer than words. */
public final class ShareLinks {

    private ShareLinks() {
    }

    /**
     * Says whether a text is a share link that names an item, as music-service reads it.
     *
     * @param text the text
     * @return true if it is
     */
    public static boolean isItemLink(String text) {
        return ShareLink.parse(text).flatMap(ShareLink::item).isPresent();
    }
}
