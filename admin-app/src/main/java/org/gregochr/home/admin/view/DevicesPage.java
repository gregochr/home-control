package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.DevicesReads;
import org.gregochr.home.admin.read.Health;
import org.gregochr.home.admin.read.HueGroup;
import org.gregochr.home.admin.read.HueState;
import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.read.SonosRoom;
import org.gregochr.home.admin.read.SonosState;

/**
 * The Devices page's model (STEP-8 8a): the sidebar's dots, the stats row, a banner for each read that failed, and
 * a card for each room and group. State says what exists and the catalogue only names it, so a thing in the
 * catalogue but not in the state is not shown, and one in the state alone is shown by its key. Every field is
 * non-null (an absent value is an empty text, an empty list or a flag), because the templates cannot take a null.
 *
 * @param frame the page frame
 * @param banners the reads that failed
 * @param stats the stats row
 * @param rooms the Sonos rooms, by name
 * @param groups the Hue rooms and zones, by name
 */
public record DevicesPage(Frame frame, List<Banner> banners, List<Stat> stats, List<RoomCard> rooms,
        List<HueCard> groups) {

    private static final String NONE = "-";
    private static final String SONOS = "Sonos";
    private static final String HUE = "Hue";

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public DevicesPage {
        Objects.requireNonNull(frame, "frame");
        banners = List.copyOf(banners);
        stats = List.copyOf(stats);
        rooms = List.copyOf(rooms);
        groups = List.copyOf(groups);
    }

    /**
     * Builds the page from what was read.
     *
     * @param reads what each source gave
     * @param refreshSeconds the configured refresh in seconds, 0 for none
     * @return the page
     */
    public static DevicesPage of(DevicesReads reads, int refreshSeconds) {
        Catalogue sonosNames = namesOf(reads.sonosCatalogue());
        Catalogue hueNames = namesOf(reads.hueCatalogue());
        List<SonosRoom> sonosRooms = reads.sonosState() instanceof Read.Got<SonosState> got
            ? got.value().rooms() : List.of();
        List<HueGroup> hueGroups = reads.hueState() instanceof Read.Got<HueState> got
            ? got.value().groups() : List.of();
        List<RoomCard> rooms = sonosRooms.stream().map(room -> RoomCards.card(room, sonosNames))
            .sorted(Comparator.comparing((RoomCard card) -> card.roomName().toLowerCase(Locale.ROOT))
                .thenComparing(RoomCard::roomPath))
            .toList();
        List<HueCard> groups = hueGroups.stream().map(group -> HueCards.card(group, hueNames))
            .sorted(Comparator.comparing((HueCard card) -> card.hueName().toLowerCase(Locale.ROOT))
                .thenComparing(HueCard::huePath))
            .toList();
        return new DevicesPage(Frame.of("Devices", refreshSeconds, dots(reads)), banners(reads),
            stats(reads, sonosRooms, hueGroups), rooms, groups);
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
        model.put("stats", stats);
        model.put("rooms", rooms);
        model.put("groups", groups);
        return model;
    }

    private static Catalogue namesOf(Read<Catalogue> read) {
        return read instanceof Read.Got<Catalogue> got ? got.value() : Catalogue.EMPTY;
    }

    private static List<Dot> dots(DevicesReads reads) {
        List<Dot> dots = new ArrayList<>();
        dots.add(reads.sonosState() instanceof Read.Got<SonosState> got
            ? dot(SONOS, got.value().home().online()) : unreachable(SONOS));
        dots.add(reads.hueState() instanceof Read.Got<HueState> got
            ? dot(HUE, got.value().home().online()) : unreachable(HUE));
        if (reads.deckConfigured()) {
            dots.add(deckDot(reads.deck()));
        }
        return dots;
    }

    private static Dot unreachable(String name) {
        return Dot.of(name, Tone.BAD, "Unreachable");
    }

    private static Dot dot(String name, Boolean online) {
        if (online == null) {
            return Dot.of(name, Tone.WARN, "Unknown");
        }
        return online ? Dot.of(name, Tone.GOOD, "Online") : Dot.of(name, Tone.BAD, "Offline");
    }

    private static Dot deckDot(Read<Health> read) {
        if (read instanceof Read.Got<Health> got) {
            return got.value().up() ? Dot.of("Deck", Tone.GOOD, "Up") : Dot.of("Deck", Tone.BAD, "Down");
        }
        return unreachable("Deck");
    }

    private static List<Banner> banners(DevicesReads reads) {
        List<Banner> banners = new ArrayList<>();
        banner(banners, SONOS + " state", reads.sonosState());
        banner(banners, SONOS + " names", reads.sonosCatalogue());
        banner(banners, HUE + " state", reads.hueState());
        banner(banners, HUE + " names", reads.hueCatalogue());
        if (reads.deckConfigured()) {
            banner(banners, "Deck health", reads.deck());
        }
        return banners;
    }

    private static void banner(List<Banner> banners, String what, Read<?> read) {
        if (read instanceof Read.Missing<?> missing) {
            banners.add(new Banner(what + " could not be read (" + missing.why() + ")."));
        }
    }

    private static List<Stat> stats(DevicesReads reads, List<SonosRoom> rooms, List<HueGroup> groups) {
        boolean sonosUp = reads.sonosState() instanceof Read.Got<SonosState>;
        boolean hueUp = reads.hueState() instanceof Read.Got<HueState>;
        long playing = rooms.stream().filter(RoomCards::playing).count();
        long lit = groups.stream().filter(HueCards::on).count();
        long groupsShown = groups.stream().filter(group -> !group.gone()).count();
        long inFlight = rooms.stream().filter(room -> room.pendingCommandId() != null).count()
            + groups.stream().filter(group -> group.pendingCommandId() != null).count()
            + homeInFlight(reads);
        long offline = rooms.stream().filter(room -> !room.gone() && Boolean.FALSE.equals(room.online())).count()
            + groups.stream().filter(group -> !group.gone() && Boolean.FALSE.equals(group.online())).count()
            + homesOffline(reads);
        boolean either = sonosUp || hueUp;
        return List.of(
            new Stat("Rooms playing", sonosUp ? Long.toString(playing) : NONE),
            new Stat("Light groups on", hueUp ? lit + " of " + groupsShown : NONE),
            new Stat("Commands in flight", either ? Long.toString(inFlight) : NONE),
            new Stat("Offline", either ? Long.toString(offline) : NONE));
    }

    private static long homesOffline(DevicesReads reads) {
        long count = 0;
        if (reads.sonosState() instanceof Read.Got<SonosState> got
                && Boolean.FALSE.equals(got.value().home().online())) {
            count++;
        }
        if (reads.hueState() instanceof Read.Got<HueState> got
                && Boolean.FALSE.equals(got.value().home().online())) {
            count++;
        }
        return count;
    }

    private static long homeInFlight(DevicesReads reads) {
        long count = 0;
        if (reads.sonosState() instanceof Read.Got<SonosState> got && got.value().home().pendingCommandId() != null) {
            count++;
        }
        if (reads.hueState() instanceof Read.Got<HueState> got && got.value().home().pendingCommandId() != null) {
            count++;
        }
        return count;
    }
}
