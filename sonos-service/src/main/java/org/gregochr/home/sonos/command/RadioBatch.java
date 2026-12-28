package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Set;
import java.util.TreeSet;

import org.gregochr.home.sonos.room.ItemValue;

/** The cuts of one station that are to be told in one occurrence, gathered as each is settled. */
final class RadioBatch {

    private final String id;
    private final Set<String> rooms = new TreeSet<>();
    private int count;
    private boolean heard;
    private boolean unknown;
    private Duration length = Duration.ZERO;
    private boolean unmeasured;
    /** The ticker readings that order the cuts: wall times are only told, never compared. */
    private long firstTick;
    private long latestTick;
    private Instant first;
    private Instant latest;
    private ItemValue item;
    private String favourite;

    RadioBatch(String id) {
        this.id = id;
    }

    String id() {
        return id;
    }

    int count() {
        return count;
    }

    /** The ticker reading at which the latest of its cuts began. */
    long latestTick() {
        return latestTick;
    }

    /** When that was. */
    Instant latest() {
        return latest;
    }

    /**
     * Adds a settled cut.
     *
     * @param tick the ticker reading at which it began
     * @param startedAt the wall time then
     * @param lasted how long it was; null if audio never came back
     * @param heardIt whether a room heard it; null if that cannot be told
     * @param groups the groups that listened
     */
    void add(long tick, Instant startedAt, Duration lasted, Boolean heardIt, Iterable<RadioCuts.Group> groups) {
        if (count == 0 || tick - firstTick < 0) {
            firstTick = tick;
            first = startedAt;
        }
        if (count == 0 || tick - latestTick > 0) {
            latestTick = tick;
            latest = startedAt;
        }
        count++;
        heard |= Boolean.TRUE.equals(heardIt);
        unknown |= heardIt == null;
        unmeasured |= lasted == null;
        length = lasted == null ? length : length.plus(lasted);
        for (RadioCuts.Group group : groups) {
            rooms.addAll(group.rooms());
            item = item == null ? group.item() : item;
            favourite = favourite == null ? group.favourite() : favourite;
        }
    }

    /**
     * The occurrence that tells of them. With cuts that were dropped, nothing can be said of whether they were heard
     * or how long they lasted.
     */
    RadioCuts.Occurrence occurrence(int dropped) {
        Boolean hidden = null;
        if (dropped == 0 && (heard || !unknown)) {
            hidden = !heard;
        }
        Long durationMs = dropped == 0 && !unmeasured ? length.toMillis() : null;
        return new RadioCuts.Occurrence("radio-cut", id, new ArrayList<>(rooms), hidden, count + dropped, first,
            durationMs, item, favourite);
    }
}
