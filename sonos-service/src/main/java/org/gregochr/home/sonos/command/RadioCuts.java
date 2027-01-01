package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.relay.Cut;
import org.gregochr.home.sonos.relay.RelayCuts;
import org.gregochr.home.sonos.room.ItemValue;

/**
 * Tells of the radio's cuts (docs/STEP-13.md section 6): at most one occurrence a minute for each station, a count
 * and a time that change only with one, and a word of each room that stopped during a cut or soon after. It only
 * reads what the relay and the speakers have noted, on a tick; {@link #tick} is for one thread.
 */
final class RadioCuts {

    /** How long after the audio is back the speakers are still given to say that they ran dry. */
    static final Duration SETTLE = Duration.ofSeconds(5);
    /** The least time between two occurrences of one station. */
    static final Duration EVERY = Duration.ofSeconds(60);
    /** How long after a cut a room that stops is still told of. */
    static final Duration STOP_AFTER = Duration.ofSeconds(30);

    /** The group a speaker is in, as the rooms' state has it. */
    record Group(PlayerId coordinator, List<String> rooms, ItemValue item, String favourite) {
    }

    /** Where the groups are read. */
    @FunctionalInterface
    interface Rooms {

        Optional<Group> groupOf(InetAddress speaker);
    }

    /** Where what is told goes. */
    interface Tell {

        void cut(Occurrence occurrence);

        void stopped(Stopped stopped);

        void totals(Totals totals);
    }

    /**
     * The {@code radio-cut} occurrence. {@code hidden} is true if no room heard the cut and absent if that cannot be
     * told; {@code durationMs} is absent if audio never came back.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Occurrence(String name, String cutId, List<String> rooms, Boolean hidden, int count, Instant startedAt,
                      Long durationMs, ItemValue item, String favourite) {
    }

    /** The {@code radio-stopped} occurrence: the room stopped during a cut or within 30 s of one. */
    record Stopped(String name, String room, String cutId) {
    }

    /** The {@code radioCuts} of state: the cuts told of since the service started, and when the latest began. */
    record Totals(long count, Instant lastAt) {
    }

    private static final class Tracked {

        private final long startedAt;
        private final Instant startedWall;
        private final Map<InetAddress, Optional<Group>> speakers = new LinkedHashMap<>();
        private RadioBatch batch;
        private Cut cut;
        private boolean closed;
        private long closedAt;
        private boolean told;

        private Tracked(Cut cut, Instant startedWall) {
            this.startedAt = cut.startedAt();
            this.startedWall = startedWall;
            this.cut = cut;
        }

        private Map<PlayerId, Group> groups() {
            Map<PlayerId, Group> groups = new LinkedHashMap<>();
            speakers.values().forEach(group -> group.ifPresent(found -> groups.put(found.coordinator(), found)));
            return groups;
        }
    }

    private static final class Line {

        private RadioBatch batch;
        private Long sentAt;
    }

    private final RelayCuts source;
    private final Rooms rooms;
    private final Tell tell;
    private final RadioEvidence evidence;
    private final LongSupplier ticker;
    private final Supplier<Instant> wall;
    private final Supplier<String> ids;
    /** By the cut's number. */
    private final Map<Long, Tracked> tracked = new LinkedHashMap<>();
    /** By {@link Cut#station()}, while it has something to tell or its minute runs. */
    private final Map<Object, Line> lines = new HashMap<>();
    /** The latest stop of each group that has been told of. */
    private final Map<PlayerId, Long> stops = new HashMap<>();
    private long total;
    private long lastTick;
    private Instant lastAt;

    RadioCuts(RelayCuts source, Rooms rooms, Tell tell, RadioEvidence evidence, LongSupplier ticker,
              Supplier<Instant> wall, Supplier<String> ids) {
        this.source = source;
        this.rooms = rooms;
        this.tell = tell;
        this.evidence = evidence;
        this.ticker = ticker;
        this.wall = wall;
        this.ids = ids;
    }

    /** Takes what the relay has noted and tells what has come due. */
    void tick() {
        long now = ticker.getAsLong();
        take(now);
        tracked.values().forEach(cut -> tellStops(cut, now));
        tracked.values().forEach(cut -> settle(cut, now));
        lines.values().forEach(line -> send(line, now));
        forget(now);
    }

    /** Lets go of what can tell nothing more, so that stations and players that go leave nothing behind. */
    private void forget(long now) {
        tracked.values().removeIf(cut -> cut.told && now - cut.closedAt >= STOP_AFTER.toNanos());
        lines.values().removeIf(line -> line.batch == null && now - line.sentAt >= EVERY.toNanos());
        stops.keySet().removeIf(group -> tracked.values().stream().noneMatch(cut -> cut.groups().containsKey(group)));
    }

    /** How many stations, cuts and stops are held: what a test asks to see that they are let go. */
    int held() {
        return lines.size() + tracked.size() + stops.size();
    }

    private void take(long now) {
        List<Cut> open = source.openCuts();
        RelayCuts.Taken taken = source.takeCuts();
        open.forEach(cut -> track(cut, now));
        taken.cuts().forEach(cut -> {
            Tracked found = track(cut, now);
            // One that ended without new audio is over from when it is heard of.
            found.closed = true;
            found.closedAt = cut.endedAt().orElse(now);
        });
        taken.dropped().forEach((station, lost) -> drop(station, lost, open, now));
    }

    /**
     * Counts a station's cuts that ended unkept in its own occurrence, and forgets those seen open whose end was
     * among them: they are in the count, and that occurrence is sent, so no id told of them points at nothing.
     */
    private void drop(Object station, RelayCuts.Dropped lost, List<Cut> open, long now) {
        batchOf(lineOf(station)).drop(lost.count(), lost.first(), wallAt(lost.first(), now), lost.latest(),
            wallAt(lost.latest(), now));
        tracked.values().removeIf(cut -> !cut.closed && cut.cut.station().equals(station)
            && open.stream().noneMatch(one -> one.number() == cut.cut.number()));
    }

    private Line lineOf(Object station) {
        return lines.computeIfAbsent(station, any -> new Line());
    }

    private RadioBatch batchOf(Line line) {
        if (line.batch == null) {
            line.batch = new RadioBatch(ids.get());
        }
        return line.batch;
    }

    private Instant wallAt(long tick, long now) {
        return wall.get().minusNanos(now - tick);
    }

    private Tracked track(Cut cut, long now) {
        Tracked found = tracked.computeIfAbsent(cut.number(), number -> {
            Tracked made = new Tracked(cut, wallAt(cut.startedAt(), now));
            made.batch = batchOf(lineOf(cut.station()));
            return made;
        });
        found.cut = cut;
        cut.speakers().forEach(speaker -> found.speakers.computeIfAbsent(speaker, rooms::groupOf));
        return found;
    }

    private void tellStops(Tracked cut, long now) {
        long until = cut.closed ? cut.closedAt + STOP_AFTER.toNanos() : now;
        cut.groups().forEach((coordinator, group) -> {
            OptionalLong stop = evidence.stopped(coordinator, cut.startedAt, until);
            if (stop.isPresent() && !Long.valueOf(stop.getAsLong()).equals(stops.get(coordinator))) {
                stops.put(coordinator, stop.getAsLong());
                group.rooms().forEach(room ->
                    tell.stopped(new Stopped("radio-stopped", room, cut.batch.id())));
            }
        });
    }

    /** Adds a cut to its occurrence once the speakers have had their time to say what they made of it. */
    private void settle(Tracked cut, long now) {
        long due = cut.closedAt + SETTLE.toNanos();
        if (cut.told || !cut.closed || now - due < 0) {
            return;
        }
        Duration lasted = cut.cut.endedAt().isPresent()
            ? Duration.ofNanos(cut.cut.endedAt().getAsLong() - cut.startedAt) : null;
        cut.batch.add(cut.startedAt, cut.startedWall, lasted, heard(cut, due), cut.groups().values());
        cut.told = true;
    }

    /** Whether any room heard the cut; null if that cannot be told. Audio that was skipped was heard. */
    private Boolean heard(Tracked cut, long to) {
        boolean ended = cut.cut.endedAt().isPresent();
        if (ended && !cut.cut.joined()) {
            return Boolean.TRUE;
        }
        boolean unknown = !ended || cut.speakers.isEmpty()
            || cut.speakers.values().stream().anyMatch(Optional::isEmpty);
        for (PlayerId group : cut.groups().keySet()) {
            RadioEvidence.Heard heard = evidence.heard(group, cut.startedAt, to);
            if (heard == RadioEvidence.Heard.YES) {
                return Boolean.TRUE;
            }
            unknown |= heard == RadioEvidence.Heard.CANNOT_TELL;
        }
        return unknown ? null : Boolean.FALSE;
    }

    private void send(Line line, long now) {
        RadioBatch batch = line.batch;
        if (batch == null || batch.count() == 0
                || line.sentAt != null && now - line.sentAt < EVERY.toNanos()
                || batch.kept() == 0 && settling(batch)) {
            return;
        }
        tell.cut(batch.occurrence());
        total += batch.count();
        if (lastAt == null || batch.latestTick() - lastTick > 0) {
            lastTick = batch.latestTick();
            lastAt = batch.latest();
        }
        tell.totals(new Totals(total, lastAt));
        line.sentAt = now;
        line.batch = null;
        // A cut still open, or not yet settled, goes in the next one.
        tracked.values().stream().filter(cut -> !cut.told && cut.batch == batch)
            .forEach(cut -> cut.batch = batchOf(line));
    }

    /** Whether a cut of a batch with none added yet has ended and is only waiting for the speakers' say. */
    private boolean settling(RadioBatch batch) {
        return tracked.values().stream().anyMatch(cut -> cut.batch == batch && cut.closed);
    }
}
