package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** With eventing on: every speaker goes, and the household is known again as soon as one is back (ADR-0045). */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class EveryoneBackWithEventsTest {

    private static final List<String> ALL = List.of("playersFound", "unresolved", "lounge coordinator",
        "lounge members", "kitchen coordinator", "kitchen members", "office coordinator", "office members");

    private NobodyLeftRig rig;

    @BeforeEach
    @Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void start() {
        rig = NobodyLeftRig.withEvents();
    }

    @AfterEach
    @Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void stop() {
        rig.close();
    }

    /** The one the link took for its anchor at first, or another: either is the anchor when it is the only one. */
    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void theGroupingAndTheFavouritesAreReadFromTheFirstSpeakerBackWithoutASweep(int place) {
        rig.numbers.forEach(rig::goes);
        assertThat(rig.named()).containsExactlyElementsOf(ALL);
        int back = rig.numbers.get(place);
        long grouping = rig.groupingAsks(back);
        long favourites = rig.asks(back, "Browse");

        // two minutes and a half have passed in all, and the sweep is every five
        rig.comesBack(back);

        assertThat(rig.named()).isEmpty();
        assertThat(rig.groupingAsks(back)).isGreaterThan(grouping);
        assertThat(rig.asks(back, "Browse")).isGreaterThan(favourites);
    }
}
