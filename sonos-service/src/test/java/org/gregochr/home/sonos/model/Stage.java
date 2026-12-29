package org.gregochr.home.sonos.model;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.relay.EndReason;

/**
 * The model's household as an evening drives it: what each speaker holds, says and is heard to play, the one station,
 * and what {@link Truth} is told of it. Nothing is drawn: a speaker does only what a step or a load says.
 */
final class Stage {

    static final String RELAY_URI = "x-rincon-mp3radio://192.0.2.1:8791/relay/radio_one/1.mp3";
    private static final String ALBUM_URI = "x-sonos-http:album:0.mp4?sid=204";
    private static final String LINE_IN_URI = "x-rincon-stream:line";
    private static final String TV_URI = "x-sonos-htastream:tv:spdif";
    static final String SECOND_RELAY_URI = "x-rincon-mp3radio://192.0.2.1:8791/relay/radio_two/1.mp3";
    static final String SECOND_DIRECT_URI = "x-sonosapi-stream:s3?sid=254";
    /** Seconds a speaker needs to open an address, when the station is not slow. */
    private static final int OPENS = 3;

    /** What the evening knows of a speaker beyond the model speaker. */
    static final class Extra {
        /** Audio has reached it since it was last stopped, loaded or cut off. */
        boolean fed;
        /** The second it opens the station's own address it was given, or -1. */
        int opensAt = -1;
        /** What an unsure load of ours was to replace. */
        /** The address of a load that timed out and may yet land. */
        String inFlight;
        /**
         * Version 3, section 1: the address of a call without an answer is "used up when seen PLAYING there, when it
         * lands, or by a later answered load of it".
         */
        boolean usedUp;
        /** The station's own address of the favourite last wanted there. */
        String direct = Household.FAVOURITE_URI;
    }

    final World world = new World(0, 3);
    final Household household = new Household(world);
    private final ModelStation station = new ModelStation(world.ticker);
    private final Map<Integer, Extra> extras = new HashMap<>();
    /** The second now. */
    int second;
    boolean stationAlive = true;
    /** Seconds the station takes to open, 0 if it opens at once. */
    int slow;
    boolean relayUnreachable;

    Stage(Evening evening) {
        household.stations = uri -> Household.isRelayAddress(uri) || Stage.direct(uri);
        household.scripted = true;
        world.quiet = true;
        for (Evening.Start start : evening.start()) {
            if (start.leader() != start.room()) {
                household.groups.join(start.room(), start.leader());
            }
        }
        evening.start().forEach(this::begin);
    }

    private void begin(Evening.Start start) {
        Speaker speaker = speaker(start.room());
        if (start.leader() != start.room()) {
            return;
        }
        speaker.uri = uri(start.address());
        if (second(speaker.uri)) {
            extra(start.room()).direct = SECOND_DIRECT_URI;
        }
        speaker.state = TransportState.valueOf(start.state().name());
        if (speaker.state != TransportState.PLAYING) {
            return;
        }
        List<Integer> group = household.groups.of(start.room());
        if (ours(speaker.uri)) {
            // Heard for an hour, so played here an hour ago.
            world.truth.pressedMusic(group, world.now() - Duration.ofHours(1).toNanos(), true);
            if (speaker.onRelay()) {
                connect(speaker);
            }
            heard(speaker);
        } else {
            extra(start.room()).fed = true;
            household.shown(start.room(), speaker.state, speaker.sounding);
        }
    }

    Speaker speaker(int number) {
        return world.speaker(number);
    }

    Extra extra(int number) {
        return extras.computeIfAbsent(number, key -> new Extra());
    }

    static String uri(Address address) {
        return switch (address) {
            case ALBUM -> ALBUM_URI;
            case RADIO_RELAY -> RELAY_URI;
            case RADIO_DIRECT -> Household.FAVOURITE_URI;
            case OTHER_DIRECT -> Household.OTHER_URI;
            case LINE_IN -> LINE_IN_URI;
            case TV -> TV_URI;
            case EMPTY -> "";
            case SECOND_RELAY -> SECOND_RELAY_URI;
            case SECOND_DIRECT -> SECOND_DIRECT_URI;
        };
    }

    /** Whether an address is the favourite's station, by the relay or directly. */
    static boolean ours(String uri) {
        return uri.equals(RELAY_URI) || uri.equals(SECOND_RELAY_URI) || direct(uri);
    }

    /** Whether an address is a favourite station's own. */
    static boolean direct(String uri) {
        return uri.equals(Household.FAVOURITE_URI) || uri.equals(SECOND_DIRECT_URI);
    }

    static boolean second(String uri) {
        return uri.equals(SECOND_RELAY_URI) || uri.equals(SECOND_DIRECT_URI);
    }

    /** What the leader of a room's group is heard to play. */
    Sound sound(int number) {
        Speaker speaker = household.groups.head(number);
        boolean fed = extra(speaker.number).fed && speaker.moving();
        if (!fed || ours(speaker.uri) && !stationAlive) {
            return Sound.SILENT;
        }
        if (ours(speaker.uri)) {
            return second(speaker.uri) ? Sound.SECOND_STATION : Sound.RADIO;
        }
        return switch (speaker.uri) {
            case ALBUM_URI -> Sound.ALBUM;
            case Household.OTHER_URI -> Sound.OTHER_STATION;
            case LINE_IN_URI -> Sound.LINE_IN;
            case TV_URI -> Sound.TV;
            default -> Sound.SILENT;
        };
    }

    void connect(Speaker speaker) {
        station.connect(speaker.address);
        speaker.station = station;
        extra(speaker.number).fed = true;
        world.truth.connected(household.groups.of(speaker.number));
    }

    /** The speaker says PLAYING and audio reaches it. */
    void heard(Speaker speaker) {
        if (speaker.onRelay() && speaker.station == null) {
            connect(speaker);
        }
        speaker.state = TransportState.PLAYING;
        speaker.loading = false;
        extra(speaker.number).fed = true;
        extra(speaker.number).opensAt = -1;
        speaker.sounding = world.truth.room(speaker.number).play;
        if (ours(speaker.uri) && !speaker.holdsReplaced()) {
            household.groups.of(speaker.number).forEach(world.truth::playing);
        }
        household.shown(speaker.number, speaker.state, speaker.sounding);
    }

    /** A speaker takes an address and stands as said; whatever it was fed is over. */
    void take(Speaker speaker, String uri, TransportState state) {
        household.stop(speaker, state);
        // A scripted load is answered at once, unless it timed out.
        speaker.playAnsweredAt = state == TransportState.TRANSITIONING ? world.now() : Long.MIN_VALUE;
        speaker.uri = uri;
        // What it holds now replaced what an earlier unsure load was to replace.
        speaker.replacedByUs = false;
        speaker.loading = state == TransportState.TRANSITIONING;
        extra(speaker.number).fed = false;
        extra(speaker.number).opensAt = -1;
        world.truth.loaded(household.groups.of(speaker.number));
    }

    /** The speaker will open the station's own address once the station lets it. */
    void opening(Speaker speaker) {
        extra(speaker.number).opensAt = second + Math.max(OPENS, slow);
    }

    /** The station opens at once again: what waited for it opens in 3 s. */
    void stationOpens() {
        slow = 0;
        extras.values().stream().filter(each -> each.opensAt >= 0).forEach(each -> each.opensAt = second + OPENS);
    }

    /** Opens what is due to open. A speaker out of reach is off the network and fetches nothing. */
    void openDue() {
        for (Speaker speaker : world.speakers) {
            Extra extra = extra(speaker.number);
            if (extra.opensAt >= 0 && extra.opensAt <= second && stationAlive && speaker.moving()
                    && speaker.reachable) {
                heard(speaker);
            }
        }
    }

    void stop(Speaker speaker, TransportState state) {
        household.stop(speaker, state);
        extra(speaker.number).fed = false;
        extra(speaker.number).opensAt = -1;
    }

    /** The relay lets a speaker go; it goes on saying what it said. */
    /** A load of {@code uri} is answered, or the room is heard playing it. */
    void answered(int number, String uri) {
        if (uri.equals(extra(number).inFlight)) {
            extra(number).usedUp = true;
        }
    }

    void cutOff(Speaker speaker, EndReason reason) {
        speaker.disconnect(reason);
        extra(speaker.number).fed = false;
    }

    void away(int number) {
        Speaker speaker = speaker(number);
        speaker.reachable = false;
    }
}
