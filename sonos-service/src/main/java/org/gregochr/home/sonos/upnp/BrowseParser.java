package org.gregochr.home.sonos.upnp;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;

/**
 * Reads one page of a {@code Browse} of {@code FV:2}, the Sonos favourites (PLAN 5.5).
 *
 * <p>An item's {@code r:type} is {@code instantPlay} or {@code shortcut}; absent, or anything but
 * {@code shortcut}, is treated as {@code instantPlay}. A shortcut (a link into a music service's browse tree) is
 * listed but never playable. {@code res} may be absent (spike C3). {@code r:resMD} is itself a DIDL document: it
 * is kept as a string, and parsed only for its {@code upnp:class}.
 */
public final class BrowseParser {

    private static final String SHORTCUT = "shortcut";

    private BrowseParser() {
    }

    /**
     * One page of favourites.
     *
     * @param favourites the favourites on this page
     * @param numberReturned the speaker's count for this page
     * @param totalMatches the speaker's count of favourites in all
     */
    public record Page(List<Favourite> favourites, int numberReturned, int totalMatches) {

        /**
         * Copies the list.
         *
         * @throws NullPointerException if the list is null
         */
        public Page {
            favourites = List.copyOf(favourites);
        }
    }

    /**
     * Reads a {@code Browse} answer.
     *
     * @param out the response's output arguments: {@code Result}, {@code NumberReturned} and
     *     {@code TotalMatches}
     * @return the page
     * @throws XmlRejectedException if the result, or a favourite's metadata, is rejected, or a count is missing
     *     or not a number
     */
    public static Page parse(Map<String, String> out) throws XmlRejectedException {
        String result = out.get("Result");
        if (result == null) {
            throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        }
        int numberReturned = count(out.get("NumberReturned"));
        int totalMatches = count(out.get("TotalMatches"));
        List<Favourite> favourites = new ArrayList<>();
        for (DidlItem item : DidlParser.items(result)) {
            if (!item.id().isBlank()) {
                favourites.add(favourite(item));
            }
        }
        return new Page(favourites, numberReturned, totalMatches);
    }

    private static Favourite favourite(DidlItem item) throws XmlRejectedException {
        FavouriteType type = SHORTCUT.equals(item.type()) ? FavouriteType.SHORTCUT : FavouriteType.INSTANT_PLAY;
        String metadataClass = null;
        String metadataItemId = null;
        if (item.resMd() != null) {
            try {
                Optional<DidlItem> inner = DidlParser.firstItem(item.resMd());
                metadataClass = inner.map(DidlItem::upnpClass).orElse(null);
                metadataItemId = inner.map(DidlItem::id).filter(id -> !id.isBlank()).orElse(null);
            } catch (XmlRejectedException e) {
                // A resMD that cannot be read costs only this favourite; an attack still rejects the page.
                DidlParser.rethrowIfAttack(e);
            }
        }
        String title = item.title() == null ? "" : item.title();
        return new Favourite(item.id(), title, type, item.res(), item.resMd(), metadataClass, metadataItemId,
            item.albumArtUri());
    }

    private static int count(String text) throws XmlRejectedException {
        try {
            int count = Integer.parseInt(text == null ? "" : text.strip());
            if (count < 0) {
                throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
            }
            return count;
        } catch (NumberFormatException e) {
            // Missing or not a number: the page is no use.
            throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        }
    }
}
