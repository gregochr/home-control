package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;

/** The stops nobody can yet put to anyone's doing: each is settled by one read of the speaker (docs/STEP-11.md 3.5). */
final class RelayDoubts {

    private static final Duration READ_WITHIN = Duration.ofSeconds(3);
    private static final Set<TransportState> HEARD = Set.of(TransportState.PLAYING, TransportState.TRANSITIONING);

    private final RelayRooms rooms;
    private final SonosTransport transport;
    private final Executor judges;
    private final LongSupplier ticker;

    RelayDoubts(RelayRooms rooms, SonosTransport transport, Executor judges, LongSupplier ticker) {
        this.rooms = rooms;
        this.transport = transport;
        this.judges = judges;
        this.ticker = ticker;
    }

    /**
     * Judges each stop that may have been our own load's, arriving late: the speaker is read once, away from the
     * tick. One found playing or opening was that; one found stopped, or not read, is someone's stop, of when it was
     * reported.
     */
    void judgeStops() {
        rooms.all().forEach((player, room) -> room.speaker.doubt()
            .filter(stop -> room.judging != stop.seq())
            .ifPresent(stop -> {
                room.judging = stop.seq();
                judges.execute(() -> judge(player, room, stop));
            }));
    }

    private void judge(PlayerId player, RelayRoom room, Mark stop) {
        boolean moving = false;
        try {
            // A read only: nothing is sent to the coordinator here.
            if (transport.playing(player, () -> Deadline.after(ticker, READ_WITHIN))
                    instanceof CallResult.Ok<Playing> ok && HEARD.contains(ok.value().transport())) {
                moving = true;
                if (ok.value().transport() == TransportState.PLAYING) {
                    rooms.notes.readPlaying(player, ok.value().mediaUri());
                }
            }
        } finally {
            // A read that fails, or throws, leaves the stop someone's. The silence is written before the doubt is
            // cleared, so that nothing asking in between finds neither.
            if (room.speaker.doubt().filter(stop::equals).isPresent()) {
                if (!moving) {
                    rooms.notes.heard(player, TransportState.STOPPED, SpeakerHistory.Change.STOPPED, stop);
                }
                room.speaker.judged(stop);
            }
        }
    }
}
