package org.gregochr.home.sonos.relay;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/**
 * The last stretch of a station's audio, read by absolute position, with where its frames and titles start. It is
 * bounded by bytes and by the playing time of its frames. Readers only ever see whole frames. Not thread safe: the
 * station's lock guards it.
 */
final class AudioRing {

    private static final int FIRST_CAPACITY = 65_536;
    /** More than two of the longest frame. */
    private static final int UNSYNCED_KEPT = 32_768;

    /** A frame's position and the playing time of all frames before it. */
    private record Mark(long position, long nanos) {
    }

    /** A title and the position it applies from. */
    private record Title(long position, String text) {
    }

    private final int maxBytes;
    private final long maxNanos;
    private final Deque<Mark> frames = new ArrayDeque<>();
    private final Deque<Title> titles = new ArrayDeque<>();
    private byte[] store = new byte[0];
    private int offset;
    private long base;
    private long end;
    private long ready;
    private long scanned;
    private boolean synced;
    private long nanos;

    AudioRing(int maxBytes, Duration maxAge) {
        this.maxBytes = maxBytes;
        this.maxNanos = maxAge.toNanos();
    }

    long base() {
        return base;
    }

    /** The end of the last whole frame: nothing beyond it is read. */
    long ready() {
        return ready;
    }

    long end() {
        return end;
    }

    /** The playing time of every frame ever added since the last {@link #clear()}. */
    long audioNanos() {
        return nanos;
    }

    /** Forgets the audio. Positions carry on, so an old position reads as fallen out. */
    void clear() {
        frames.clear();
        titles.clear();
        store = new byte[0];
        offset = 0;
        base = end;
        ready = end;
        scanned = end;
        synced = false;
        nanos = 0;
    }

    void append(byte[] data, int from, int length) {
        int skip = Math.max(0, length - maxBytes);
        int count = length - skip;
        makeRoom(count);
        if (skip > 0) {
            // More than the ring holds at once: only the newest of it is kept, and making room has emptied it.
            end += skip;
            base = end;
            ready = end;
            scanned = end;
            synced = false;
        }
        System.arraycopy(data, from + skip, store, offset + (int) (end - base), count);
        end += count;
        scan();
        expire();
    }

    /** Drops the bytes after the last whole frame, so another connection's frame can follow it. */
    void dropPartialFrame() {
        end = Math.max(ready, base);
        scanned = end;
        // A title from the dropped bytes is still the newest one: it moves back to the new end.
        String moved = null;
        while (!titles.isEmpty() && titles.peekLast().position() > end) {
            Title dropped = titles.pollLast();
            moved = moved == null ? dropped.text() : moved;
        }
        if (moved != null) {
            title(moved);
        }
    }

    void title(String text) {
        Title latest = titles.peekLast();
        if (latest == null || !latest.text().equals(text)) {
            titles.addLast(new Title(end, text));
        }
    }

    /** The bytes of storage in use, never more than the bound. */
    int capacity() {
        return store.length;
    }

    /**
     * The titles that were in force within the last {@code overlap} bytes and have since been replaced, so that a
     * replay of those bytes must not tell of them again.
     */
    Set<String> titlesReplaced(long overlap) {
        Set<String> replaced = new HashSet<>();
        Title previous = null;
        for (Title title : titles) {
            if (previous != null && title.position() >= end - overlap) {
                replaced.add(previous.text());
            }
            previous = title;
        }
        if (previous != null) {
            replaced.remove(previous.text());
        }
        return replaced;
    }

    /** Everything held, the unfinished frame included. */
    byte[] held() {
        return copy(base, end);
    }

    /** Where a new listener starts: the first frame within {@code behind} of the newest audio. */
    long startPosition(Duration behind) {
        long from = nanos - behind.toNanos();
        long position = ready;
        for (Iterator<Mark> newest = frames.descendingIterator(); newest.hasNext();) {
            Mark mark = newest.next();
            if (mark.nanos() < from) {
                break;
            }
            position = mark.position();
        }
        return position;
    }

    /** Audio from a position up to the next title change, or null if there is none yet. */
    Chunk read(long position, int most) {
        long from = Math.max(position, base);
        long to = Math.min(ready, from + most);
        String text = "";
        for (Title title : titles) {
            if (title.position() <= from) {
                text = title.text();
            } else {
                to = Math.min(to, title.position());
                break;
            }
        }
        return from < to ? new Chunk(copy(from, to), text) : null;
    }

    private byte[] copy(long from, long to) {
        int start = offset + (int) (from - base);
        return Arrays.copyOfRange(store, start, start + (int) (to - from));
    }

    private void makeRoom(int count) {
        while (end + count - base > maxBytes) {
            // Without frames, or with one, just enough bytes go.
            frames.pollFirst();
            Mark next = frames.peekFirst();
            long to = next != null ? next.position() : end + count - maxBytes;
            discardTo(Math.min(to, end));
        }
        int held = (int) (end - base);
        if (offset + held + count <= store.length) {
            return;
        }
        int needed = held + count;
        int capacity = store.length;
        if (needed > capacity / 2) {
            capacity = (int) Math.min(maxBytes, Math.max(FIRST_CAPACITY, 2L * needed));
        }
        byte[] next = capacity == store.length ? store : new byte[capacity];
        System.arraycopy(store, offset, next, 0, held);
        store = next;
        offset = 0;
    }

    private void discardTo(long position) {
        offset += (int) (position - base);
        base = position;
        while (!frames.isEmpty() && frames.peekFirst().position() < base) {
            frames.pollFirst();
        }
        ready = Math.max(ready, base);
        scanned = Math.max(scanned, base);
        // The title in force at the new start is kept.
        while (titles.size() > 1 && secondTitle() <= base) {
            titles.pollFirst();
        }
    }

    private long secondTitle() {
        Iterator<Title> from = titles.iterator();
        from.next();
        return from.next().position();
    }

    private void expire() {
        while (frames.size() > 1) {
            Iterator<Mark> oldest = frames.iterator();
            oldest.next();
            Mark second = oldest.next();
            if (nanos - second.nanos() < maxNanos) {
                return;
            }
            discardTo(second.position());
        }
    }

    private void scan() {
        while (synced ? nextFrame() : findSync()) {
            // Each step moves on.
        }
    }

    /** Records the frame at {@code scanned}; false when it is not all there yet. */
    private boolean nextFrame() {
        if (end - scanned < FrameScanner.HEADER_BYTES) {
            return false;
        }
        FrameScanner.Frame frame = FrameScanner.header(store, offset + (int) (scanned - base));
        if (frame == null) {
            synced = false;
            return true;
        }
        if (scanned + frame.length() > end) {
            return false;
        }
        frames.addLast(new Mark(scanned, nanos));
        nanos += frame.nanos();
        scanned += frame.length();
        ready = scanned;
        return true;
    }

    /** Looks for two frames in a row; false when there are none yet. */
    private boolean findSync() {
        int from = offset + (int) (scanned - base);
        int limit = offset + (int) (end - base);
        int found = FrameScanner.firstFrame(store, from, limit);
        if (found < 0) {
            // What is too old to start a whole frame is not searched again.
            scanned = Math.max(scanned, end - UNSYNCED_KEPT);
            return false;
        }
        scanned += found - from;
        synced = true;
        return true;
    }
}
