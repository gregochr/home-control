package org.gregochr.home.sonos.room;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.naming.KeyDerivation;
import org.gregochr.home.platform.core.text.DeviceText;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;

/** Builds the catalogue from what the devices reported and what the owner configured. Pure. */
public final class CatalogueBuilder {

    static final int NAME_LENGTH = 64;
    static final String NO_ROOM = "no-room";

    /**
     * What the catalogue is built from.
     *
     * @param topology the last topology, or null before the first
     * @param favourites the favourites last read
     * @param models each player's model, for the players that have been read
     * @param household what discovery knows
     * @param previous the catalogue before, which keeps a sleeping portable's key
     * @param artIds makes the ids of the favourites' art
     */
    public record Inputs(Topology topology, List<Favourite> favourites, Map<PlayerId, String> models,
                         HouseholdStatus household, Catalogue previous, ArtIds artIds) {

        /**
         * Inputs whose art ids are made with a new random key, for a build that nobody compares ids of.
         *
         * @param topology the last topology, or null before the first
         * @param favourites the favourites last read
         * @param models each player's model
         * @param household what discovery knows
         * @param previous the catalogue before
         */
        public Inputs(Topology topology, List<Favourite> favourites, Map<PlayerId, String> models,
                      HouseholdStatus household, Catalogue previous) {
            this(topology, favourites, models, household, previous, ArtIds.random());
        }
    }

    private CatalogueBuilder() {
    }

    /**
     * Builds the catalogue.
     *
     * @param inputs what is known
     * @param settings the owner's configuration
     * @return the catalogue
     */
    public static Catalogue build(Inputs inputs, SonosSettings settings) {
        List<Catalogue.Unresolved> unresolved = new ArrayList<>();
        List<Catalogue.RoomEntry> rooms = rooms(inputs, settings, unresolved);
        List<Catalogue.FavouriteEntry> favourites = favourites(inputs.favourites(), settings.pins().favourites(),
            unresolved, inputs.artIds());
        unresolved.addAll(configuration(rooms, settings, inputs.household()));
        unresolved.sort(Comparator.comparing(Catalogue.Unresolved::kind)
            .thenComparing(Catalogue.Unresolved::id, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(Catalogue.Unresolved::reason)
            .thenComparing(Catalogue.Unresolved::key, Comparator.nullsFirst(Comparator.naturalOrder())));
        return new Catalogue(rooms, favourites, households(inputs.household()), unresolved);
    }

    private static List<Catalogue.RoomEntry> rooms(Inputs inputs, SonosSettings settings,
                                                   List<Catalogue.Unresolved> unresolved) {
        Topology topology = inputs.topology();
        List<Player> visible = topology == null ? List.of() : topology.players();
        List<Catalogue.RoomEntry> sleeping = sleeping(inputs, settings.pins().rooms());
        List<KeyResolver.Candidate> candidates = new ArrayList<>();
        visible.forEach(player -> candidates.add(new KeyResolver.Candidate(player.id().hashed(),
            KeyDerivation.derive(player.roomName()))));
        sleeping.forEach(room -> candidates.add(new KeyResolver.Candidate(room.id(),
            Optional.of(room.key().value()))));
        KeyResolver.Result result = KeyResolver.resolve("rooms", settings.pins().rooms(), candidates);
        unresolved.addAll(result.unresolved());
        List<Catalogue.RoomEntry> rooms = new ArrayList<>();
        for (Player player : visible) {
            String key = result.keys().get(player.id().hashed());
            if (key != null) {
                rooms.add(new Catalogue.RoomEntry(ResourceKey.of(key), player.id().hashed(), player.id(),
                    DeviceText.sanitize(player.roomName(), NAME_LENGTH), inputs.models().get(player.id()),
                    settings.capOf(key), false, result.pinned().contains(player.id().hashed())));
            }
        }
        for (Catalogue.RoomEntry room : sleeping) {
            String key = result.keys().get(room.id());
            if (key != null) {
                rooms.add(new Catalogue.RoomEntry(ResourceKey.of(key), room.id(), room.player(), room.name(),
                    room.model(), settings.capOf(key), true, result.pinned().contains(room.id())));
            }
        }
        rooms.sort(Comparator.comparing(room -> room.key().value()));
        return List.copyOf(rooms);
    }

    /**
     * The portables that are asleep and stay registered: those the catalogue before already had, and, after a
     * restart when there is no catalogue before, those the owner pinned, whose key is the pinned one and whose name
     * is taken from it. An unpinned portable that is asleep at startup has no known name, so it is not registered
     * until it wakes.
     */
    private static List<Catalogue.RoomEntry> sleeping(Inputs inputs, Map<String, String> roomPins) {
        Topology topology = inputs.topology();
        if (topology == null) {
            return List.of();
        }
        Map<PlayerId, VanishedDevice> asleep = new HashMap<>();
        topology.vanished().stream().filter(VanishedDevice::sleeping).forEach(device -> asleep.put(device.id(),
            device));
        List<Catalogue.RoomEntry> sleeping = new ArrayList<>(inputs.previous().rooms().stream()
            .filter(room -> asleep.containsKey(room.player()) && topology.player(room.player()).isEmpty()).toList());
        Set<String> known = new HashSet<>();
        sleeping.forEach(room -> known.add(room.id()));
        for (Map.Entry<String, String> pin : roomPins.entrySet()) {
            String id = pin.getValue();
            if (known.contains(id)) {
                continue;
            }
            for (PlayerId player : asleep.keySet()) {
                if (player.hashed().equals(id) && topology.player(player).isEmpty()) {
                    sleeping.add(new Catalogue.RoomEntry(ResourceKey.of(pin.getKey()), id, player,
                        DeviceText.sanitize(pin.getKey(), NAME_LENGTH), inputs.models().get(player), 0, true, true));
                    known.add(id);
                    break;
                }
            }
        }
        return sleeping;
    }

    private static List<Catalogue.FavouriteEntry> favourites(List<Favourite> found, Map<String, String> pins,
                                                             List<Catalogue.Unresolved> unresolved, ArtIds artIds) {
        List<KeyResolver.Candidate> candidates = found.stream().map(favourite -> new KeyResolver.Candidate(
            favouriteId(favourite), KeyDerivation.derive(favourite.title()))).toList();
        KeyResolver.Result result = KeyResolver.resolve("favourites", pins, candidates);
        unresolved.addAll(result.unresolved());
        List<Catalogue.FavouriteEntry> favourites = new ArrayList<>();
        for (Favourite favourite : found) {
            String key = result.keys().get(favouriteId(favourite));
            if (key != null) {
                ArtRef art = fetchableArt(favourite);
                favourites.add(new Catalogue.FavouriteEntry(ResourceKey.of(key), favouriteId(favourite),
                    DeviceText.sanitize(favourite.title(), NAME_LENGTH),
                    FavouriteTypes.of(favourite.metadataClass()), favourite.playable(), favourite.uri(),
                    result.pinned().contains(favouriteId(favourite)), art, StateProjector.idOf(art, artIds)));
            }
        }
        favourites.sort(Comparator.comparing(favourite -> favourite.key().value()));
        return List.copyOf(favourites);
    }

    /** The favourite's art reference, or null when it has none or breaks the shape rules. */
    private static ArtRef fetchableArt(Favourite favourite) {
        return favourite.artUri() != null && ArtShape.parse(favourite.artUri()).isPresent()
            ? new ArtRef(favourite.artUri()) : null;
    }

    private static String favouriteId(Favourite favourite) {
        return FavouriteIds.of(favourite.id());
    }

    private static List<Catalogue.Unresolved> configuration(List<Catalogue.RoomEntry> rooms, SonosSettings settings,
                                                            HouseholdStatus household) {
        Set<String> keys = new HashSet<>();
        rooms.forEach(room -> keys.add(room.key().value()));
        List<Catalogue.Unresolved> unresolved = new ArrayList<>();
        settings.maxVolumePerRoom().keySet().stream().filter(key -> !keys.contains(key))
            .forEach(key -> unresolved.add(new Catalogue.Unresolved("max-volume-per-room", null, NO_ROOM, key)));
        if (settings.defaultCoordinator() != null && !keys.contains(settings.defaultCoordinator().value())) {
            unresolved.add(new Catalogue.Unresolved("default-coordinator", null, NO_ROOM, null));
        }
        HouseholdChoice choice = household.choice();
        if (choice == HouseholdChoice.PIN_UNMATCHED || choice == HouseholdChoice.AMBIGUOUS) {
            unresolved.add(new Catalogue.Unresolved("household", null, choice.name().toLowerCase(
                Locale.ROOT).replace('_', '-'), null));
        }
        return unresolved;
    }

    private static List<Catalogue.HouseholdEntry> households(HouseholdStatus household) {
        return household.households().stream().map(id -> {
            boolean chosen = id.equals(household.chosen());
            return new Catalogue.HouseholdEntry(id, chosen ? household.playersFound() : null, chosen);
        }).toList();
    }
}
