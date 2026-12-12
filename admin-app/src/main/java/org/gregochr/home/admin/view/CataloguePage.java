package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.HueGroup;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Read;

/**
 * The Favourites and scenes page's model (STEP-8 8d): the Sonos favourites, each with its art, and the Hue scenes
 * grouped by their room or zone with the active one marked. It only shows: there is no button, and the request to
 * copy is text. It reads what the Devices page reads, so the sidebar's dots come from the same reads. Every field is
 * non-null.
 *
 * @param frame the page frame
 * @param banners the reads that failed
 * @param favourites the Sonos favourites, by name
 * @param sceneGroups the Hue scenes, by room or zone
 */
public record CataloguePage(Frame frame, List<Banner> banners, List<FavouriteRow> favourites,
        List<SceneGroup> sceneGroups) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public CataloguePage {
        Objects.requireNonNull(frame, "frame");
        banners = List.copyOf(banners);
        favourites = List.copyOf(favourites);
        sceneGroups = List.copyOf(sceneGroups);
    }

    /**
     * Builds the page from what was read.
     *
     * @param reads what each source gave; the catalogues, the Hue state and what the dots need are used
     * @param refreshSeconds the configured refresh in seconds, 0 for none
     * @return the page
     */
    public static CataloguePage of(DevicesReads reads, int refreshSeconds) {
        List<Banner> banners = new ArrayList<>();
        banner(banners, "Sonos catalogue", "", reads.sonosCatalogue());
        banner(banners, "Hue catalogue", "", reads.hueCatalogue());
        banner(banners, "Hue state", " The active scene is not shown.", reads.hueState());
        List<HueGroup> groups = reads.hueState() instanceof Read.Got<HueState> got ? got.value().groups() : List.of();
        List<Dot> dots = Dots.of(reads.sonosState(), reads.hueState(), reads.deckConfigured(), reads.deck());
        return new CataloguePage(Frame.of("Favourites and scenes", Links.CATALOGUE_PATH, refreshSeconds, dots),
            banners, FavouriteRows.of(catalogue(reads.sonosCatalogue())),
            SceneGroups.of(catalogue(reads.hueCatalogue()), groups));
    }

    /**
     * Gives the model the template renders: each part under the name the template uses for it.
     *
     * @return the model, in a fixed order
     */
    public Map<String, Object> model() {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("frame", frame);
        model.put("banners", banners);
        model.put("favourites", favourites);
        model.put("sceneGroups", sceneGroups);
        return model;
    }

    private static Catalogue catalogue(Read<Catalogue> read) {
        return read instanceof Read.Got<Catalogue> got ? got.value() : Catalogue.EMPTY;
    }

    private static void banner(List<Banner> banners, String what, String after, Read<?> read) {
        if (read instanceof Read.Missing<?> missing) {
            banners.add(new Banner(what + " could not be read (" + missing.why() + ")." + after));
        }
    }
}
