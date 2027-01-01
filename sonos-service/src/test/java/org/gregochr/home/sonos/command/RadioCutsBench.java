package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.Cut;
import org.gregochr.home.sonos.relay.RelayCuts;
import org.gregochr.home.sonos.room.ItemValue;

/** A {@link RadioCuts} over a relay, groups and clock that a test moves by hand. */
abstract class RadioCutsBench {

    static final Instant BEGAN = Instant.parse("2026-12-28T12:00:00Z");
    static final InetAddress LOUNGE = address(1);
    static final InetAddress KITCHEN = address(2);
    static final InetAddress STRANGER = address(9);
    static final PlayerId FIRST = new PlayerId("RINCON_00000000000101400");
    static final PlayerId SECOND = new PlayerId("RINCON_00000000000201400");
    static final ItemValue ITEM = new ItemValue("global-player", "station", "heart");
    static final RadioCuts.Group LOUNGE_GROUP =
        new RadioCuts.Group(FIRST, List.of("lounge", "study"), ITEM, "heart");
    static final RadioCuts.Group KITCHEN_GROUP =
        new RadioCuts.Group(SECOND, List.of("kitchen"), null, null);

    final ManualTicker ticker = new ManualTicker();
    final RadioEvidence evidence = new RadioEvidence(ticker);
    final List<Cut> open = new ArrayList<>();
    final List<Cut> ended = new ArrayList<>();
    final Map<Object, RelayCuts.Dropped> dropped = new HashMap<>();
    final Map<InetAddress, RadioCuts.Group> groups =
        new HashMap<>(Map.of(LOUNGE, LOUNGE_GROUP, KITCHEN, KITCHEN_GROUP));
    final List<RadioCuts.Occurrence> cuts = new ArrayList<>();
    final List<RadioCuts.Stopped> stopped = new ArrayList<>();
    final List<RadioCuts.Totals> totals = new ArrayList<>();
    int ids;
    final long start = ticker.getAsLong();
    final RadioCuts radio = new RadioCuts(source(), speaker -> Optional.ofNullable(groups.get(speaker)),
        tell(), evidence, ticker, () -> BEGAN.plusNanos(ticker.getAsLong() - start), () -> "id-" + ++ids);

    static InetAddress address(int last) {
        try {
            return InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, (byte) last});
        } catch (UnknownHostException e) {
            throw new AssertionError(e);
        }
    }

    RelayCuts source() {
        return new RelayCuts() {
            @Override
            public List<Cut> openCuts() {
                return List.copyOf(open);
            }

            @Override
            public Taken takeCuts() {
                Taken taken = new Taken(ended, dropped);
                ended.clear();
                dropped.clear();
                return taken;
            }
        };
    }

    RadioCuts.Tell tell() {
        return new RadioCuts.Tell() {
            @Override
            public void cut(RadioCuts.Occurrence occurrence) {
                cuts.add(occurrence);
            }

            @Override
            public void stopped(RadioCuts.Stopped word) {
                stopped.add(word);
            }

            @Override
            public void totals(RadioCuts.Totals now) {
                totals.add(now);
            }
        };
    }

    /** Moves to a number of seconds after the start and ticks. */
    void at(double seconds) {
        ticker.advance(Duration.ofNanos(tickAt(seconds) - ticker.getAsLong()));
        radio.tick();
    }

    long tickAt(double seconds) {
        return start + Duration.ofMillis((long) (seconds * 1_000)).toNanos();
    }

    Cut cut(long station, long number, double from, InetAddress... speakers) {
        // A cut's number is its own among all stations.
        return new Cut(station, station * 100 + number, tickAt(from), OptionalLong.empty(), true, Set.of(speakers));
    }

    void opens(Cut cut) {
        open.add(cut);
    }

    void ends(Cut cut, double when, boolean joined) {
        open.removeIf(one -> one.number() == cut.number());
        ended.add(new Cut(cut.station(), cut.number(), cut.startedAt(), OptionalLong.of(tickAt(when)), joined,
            cut.speakers()));
    }

    void playing(PlayerId... players) {
        for (PlayerId player : players) {
            evidence.transport(player, TransportState.PLAYING);
        }
    }
}
