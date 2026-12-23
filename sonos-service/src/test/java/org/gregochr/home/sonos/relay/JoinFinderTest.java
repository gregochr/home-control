package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.gregochr.home.sonos.relay.Frames.Codec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JoinFinderTest {

    private static final byte[] LOUD = Frames.audio(Codec.AAC, 1, 100);
    private static final byte[] MORE = Frames.audio(Codec.AAC, 2, 50);

    private static int find(byte[] history, byte[] data) {
        return new JoinFinder(history).find(data, data.length);
    }

    @Test
    void theJoinIsAfterTheTailInTheReplay() {
        byte[] stream = Frames.join(LOUD, MORE);
        byte[] history = Frames.slice(stream, 0, 15_000);
        assertThat(find(history, Frames.slice(stream, 5_000, stream.length))).isEqualTo(10_000);
    }

    @Test
    void theDataIsSearchedAsItArrives() {
        byte[] stream = Frames.join(LOUD, MORE);
        JoinFinder finder = new JoinFinder(Frames.slice(stream, 0, 15_000));
        for (int end = 100; end < 15_000; end += 100) {
            assertThat(finder.find(stream, end)).as("with %d bytes", end).isEqualTo(-1);
        }
        assertThat(finder.find(stream, 15_100)).isEqualTo(15_000);
    }

    @Test
    void silenceLongerThanTheTailExtendsTheTailBackUntilItIsUnique() {
        // 30 kB of silence: the last 8 kB of the history match all over it.
        byte[] stream = Frames.join(LOUD, Frames.silence(Codec.AAC, 150), MORE);
        int cut = LOUD.length + 25_000;
        byte[] history = Frames.slice(stream, 0, cut);
        assertThat(find(history, Frames.slice(stream, 2_000, stream.length))).isEqualTo(cut - 2_000);
    }

    @Test
    void aTailFoundTwiceInTheNewDataIsExtendedUntilItIsFoundOnce() {
        byte[] jingle = Frames.audio(Codec.AAC, 7, 60);
        byte[] history = Frames.join(LOUD, jingle);
        byte[] data = Frames.join(Frames.slice(LOUD, 0, LOUD.length), jingle, MORE, jingle, MORE);
        assertThat(find(history, data)).isEqualTo(history.length);
    }

    @Test
    void aTailAlsoEarlierInTheHistoryIsNotEnough() {
        byte[] jingle = Frames.audio(Codec.AAC, 7, 60);
        byte[] history = Frames.join(jingle, LOUD, jingle);
        // Only the first playing of the jingle is in the data: it is not the place to join.
        assertThat(find(history, Frames.join(jingle, MORE))).isEqualTo(-1);
    }

    @Test
    void whatCannotBeMadeUniqueIsNoMatch() {
        byte[] quiet = Frames.silence(Codec.AAC, 60);
        assertThat(find(quiet, Frames.silence(Codec.AAC, 100))).isEqualTo(-1);
        assertThat(find(LOUD, MORE)).isEqualTo(-1);
        assertThat(find(new byte[0], MORE)).isEqualTo(-1);
    }

    @Test
    void aShortHistoryIsMatchedWhole() {
        byte[] history = Frames.slice(LOUD, 0, 1_000);
        assertThat(find(history, LOUD)).isEqualTo(1_000);
    }

    @ParameterizedTest(name = "in parts of {0}")
    @ValueSource(ints = {1_500, 1_000_000})
    void anEarlierSilenceInTheReplayIsNotTheJoinHoweverTheDataIsSplit(int part) {
        // About 3 s of history, ending in just over 8 kB of digital silence.
        byte[] quiet = Frames.silence(Codec.AAC, 41);
        byte[] history = Frames.join(Frames.slice(LOUD, 0, 1_200), quiet);
        byte[] before = Frames.join(Frames.audio(Codec.AAC, 8, 40), quiet);
        byte[] data = Frames.join(before, history, MORE);
        JoinFinder finder = new JoinFinder(history);
        int found = -1;
        for (int end = Math.min(part, data.length); found < 0; end = Math.min(end + part, data.length)) {
            found = finder.find(data, end);
            if (end == data.length) {
                break;
            }
        }
        assertThat(found).isEqualTo(before.length + history.length);
    }

    /** The first place where the data holds the whole history, or -1; what a history that does not repeat gives. */
    private static int firstWhole(String history, String data) {
        int at = data.indexOf(history);
        return at < 0 ? -1 : at + history.length();
    }

    /** Whether the history is a shorter piece over and over, so that no place in it is the only one. */
    private static boolean onlyRepeats(String history) {
        for (int period = 1; period <= history.length() / 2; period++) {
            if (history.substring(period).equals(history.substring(0, history.length() - period))) {
                return true;
            }
        }
        return false;
    }

    private static String letters(Random random, int length) {
        StringBuilder text = new StringBuilder();
        for (int at = 0; at < length; at++) {
            text.append((char) ('a' + random.nextInt(2)));
        }
        return text.toString();
    }

    @Test
    void shortHistoriesOfTwoLettersAreFoundExactlyWhereASlowSearchFindsThem() {
        Random random = new Random(1);
        List<String> wrong = new ArrayList<>();
        for (int round = 0; round < 20_000; round++) {
            String history = letters(random, 1 + random.nextInt(12));
            String data = letters(random, random.nextInt(12)) + history.substring(0, random.nextInt(history.length()))
                + history + letters(random, 6);
            int expected = onlyRepeats(history) ? -1 : firstWhole(history, data);
            int found = find(history.getBytes(StandardCharsets.US_ASCII), data.getBytes(StandardCharsets.US_ASCII));
            if (found != expected) {
                wrong.add(history + " in " + data + ": " + found + " for " + expected);
            }
        }
        assertThat(wrong).isEmpty();
    }

    @Test
    void aLongSilenceCostsTimeInProportionToItsLength() {
        // 4 MB, nearly all silence: searching the history again for every longer tail takes seconds.
        byte[] history = Frames.join(LOUD, Frames.silence(Codec.AAC, 20_000));
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadCpuTime();
        new JoinFinder(history);
        assertThat(Duration.ofNanos(threads.getCurrentThreadCpuTime() - before)).isLessThan(Duration.ofSeconds(3));
    }
}
