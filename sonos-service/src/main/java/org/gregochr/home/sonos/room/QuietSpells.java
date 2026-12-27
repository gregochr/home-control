package org.gregochr.home.sonos.room;

import java.time.Duration;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.relay.StationAddress;

/**
 * How long a station with no good audio is left alone: 5 minutes, doubling each time to 24 hours. A station that has
 * been well for 24 hours after its last spell starts again. Not thread-safe: {@link RelayDirectory} guards it.
 */
final class QuietSpells {

    private static final Duration FIRST = Duration.ofMinutes(5);
    private static final Duration MOST = Duration.ofHours(24);

    /** How often a station has had no good audio, and until when that is remembered. */
    private record Strikes(int count, Deadline forgetAt) {
    }

    /** The address a station last gave a play no audio at, and until when that is remembered. */
    private record Failure(StationAddress address, Deadline forgetAt) {
    }

    private final LongSupplier ticker;
    private final KeptVersions<Strikes> strikes = new KeptVersions<>();
    private final KeptVersions<Failure> failures = new KeptVersions<>();

    QuietSpells(LongSupplier ticker) {
        this.ticker = ticker;
    }

    /** Notes that a station gave a play no audio, and says whether it did so at this address within a day before. */
    boolean failedAgain(NoteKey station, StationAddress address) {
        boolean again = failures.get(station)
            .filter(before -> !before.forgetAt().hasPassed() && before.address().equals(address)).isPresent();
        failures.keep(station, new Failure(address, Deadline.after(ticker, MOST)));
        return again;
    }

    /** Counts a spell of silence against a station, and says until when it is to be left alone. */
    Deadline next(NoteKey station) {
        Strikes before = strikes.get(station).orElse(null);
        int count = before == null || before.forgetAt().hasPassed() ? 0 : before.count();
        Duration quiet = FIRST.multipliedBy(1L << Math.min(count, 16));
        Duration bounded = quiet.compareTo(MOST) > 0 ? MOST : quiet;
        strikes.keep(station, new Strikes(count + 1, Deadline.after(ticker, bounded.plus(MOST))));
        return Deadline.after(ticker, bounded);
    }
}
