package org.gregochr.home.sonos.relay;

import java.util.ArrayList;
import java.util.List;

/** Where to carry on in a new connection's audio when the join was not found. Pure. */
final class Splice {

    private record Start(int at, long played) {
    }

    private Splice() {
    }

    /**
     * Chooses the frame boundary that leaves closest to the missing playing time after it.
     *
     * @return the offset, or -1 if the data holds no frames
     */
    static int position(byte[] data, int end, long missingNanos) {
        List<Start> starts = new ArrayList<>();
        long played = 0;
        int at = FrameScanner.firstFrame(data, 0, end);
        while (at >= 0 && at + FrameScanner.HEADER_BYTES <= end) {
            FrameScanner.Frame frame = FrameScanner.header(data, at);
            if (frame == null || at + frame.length() > end) {
                break;
            }
            starts.add(new Start(at, played));
            played += frame.nanos();
            at += frame.length();
        }
        if (starts.isEmpty()) {
            return -1;
        }
        starts.add(new Start(at, played));
        long wanted = played - missingNanos;
        Start best = starts.getFirst();
        for (Start start : starts) {
            if (Math.abs(start.played() - wanted) < Math.abs(best.played() - wanted)) {
                best = start;
            }
        }
        return best.at();
    }
}
