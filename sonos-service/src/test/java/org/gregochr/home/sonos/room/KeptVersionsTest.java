package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

/** How many versions of a favourite are remembered, and which goes. */
class KeptVersionsTest {

    private static final String ID = "0123456789abcdef";

    private final KeptVersions<Integer> kept = new KeptVersions<>();

    private static RelayKey version(int number) {
        return RelayKey.of(ID, "x-sonosapi-stream:s" + number);
    }

    @Test
    void theOldestGoesOnceThereAreTooMany() {
        IntStream.rangeClosed(0, KeptVersions.MOST).forEach(number -> kept.keep(version(number), number));

        assertThat(kept.get(version(0))).isEmpty();
        assertThat(IntStream.rangeClosed(1, KeptVersions.MOST))
            .allSatisfy(number -> assertThat(kept.get(version(number))).contains(number));
    }

    @Test
    void theOneJustKeptStaysEvenWhenEveryOlderOneIsWanted() {
        IntStream.range(0, KeptVersions.MOST).forEach(number -> kept.keep(version(number), number));
        RelayKey newest = version(KeptVersions.MOST);

        kept.keep(newest, KeptVersions.MOST, key -> !key.equals(newest));

        assertThat(kept.get(newest)).contains(KeptVersions.MOST);
        assertThat(kept.get(version(0))).contains(0);
    }
}
