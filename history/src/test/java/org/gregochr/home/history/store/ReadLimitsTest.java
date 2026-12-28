package org.gregochr.home.history.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.core.TokenStreamFactory;

/** What cutting a snapshot into its resources costs, and where it stops. */
class ReadLimitsTest {

    private static final String LOUNGE = "rooms/lounge";
    private static final String ODD = "rooms/odd";
    private static final String STUDY = "rooms/study";
    private static final int PAIRS = 10;

    @TempDir
    Path folder;

    private static String volume() {
        return Fixture.state("{\"volume\":5}", "null");
    }

    private static void snapshot(HistoryStore store, Fixture fixture, String odd) throws StoreException {
        fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 3, LOUNGE, volume(), ODD, odd, STUDY, volume());
    }

    /** An object that takes a snapshot {@code depth} deep: two levels are the snapshot's own. */
    private static String reaching(int depth) {
        int arrays = depth - 3;
        return "{\"a\":" + "[".repeat(arrays) + "]".repeat(arrays) + "}";
    }

    /** 1,024 different names that all hash alike, as "Ab" and "BA" do. */
    private static String collidingNames() {
        return IntStream.range(0, 1 << PAIRS)
            .mapToObj(number -> IntStream.range(0, PAIRS)
                .mapToObj(pair -> (number & 1 << pair) == 0 ? "Ab" : "BA")
                .collect(Collectors.joining("", "\"", "\":1")))
            .collect(Collectors.joining(",", "{", "}"));
    }

    /** A table of names would refuse names that hash alike, and keep every name read between events. */
    @Test
    void neitherReaderKeepsATableOfNames() {
        assertThat(List.of(StateJson.SPLITTER, StateJson.MAPPER.tokenStreamFactory()))
            .noneMatch(factory -> factory.isEnabled(TokenStreamFactory.Feature.CANONICALIZE_PROPERTY_NAMES));
    }

    @Test
    void aResourceOfNamesThatHashAlikeIsStoredLikeAnyOther() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            snapshot(store, fixture, collidingNames());

            assertThat(Fixture.lines(store)).containsExactlyInAnyOrder(LOUNGE + " snapshot 3 0", ODD + " snapshot 3 0",
                STUDY + " snapshot 3 0");
        }
    }

    @Test
    void aResourceNestedToTheDepthLimitCostsOnlyItself() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            snapshot(store, fixture, reaching(StateJson.MAX_SPLIT_DEPTH));

            assertThat(Fixture.lines(store)).containsExactly(LOUNGE + " snapshot 3 0", STUDY + " snapshot 3 0");
        }
    }

    @Test
    void aSnapshotNestedBeyondTheDepthLimitIsRefusedAsUnreadable() throws Exception {
        Fixture fixture = new Fixture(folder);
        try (HistoryStore store = fixture.opened()) {
            snapshot(store, fixture, volume());

            assertThatThrownBy(() -> snapshot(store, fixture, reaching(StateJson.MAX_SPLIT_DEPTH + 1)))
                .isInstanceOf(IllegalArgumentException.class);

            fixture.snapshot(store, Fixture.SONOS, Fixture.EPOCH, 4, LOUNGE, volume());
            assertThat(store.gaps()).last().extracting(Gap::reason).isEqualTo("unreadable-event");
        }
    }
}
