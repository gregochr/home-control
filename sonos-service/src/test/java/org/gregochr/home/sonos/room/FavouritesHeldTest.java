package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Step;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** When the list of favourites held is the one that counts (ADR-0045): shown once read, current only if unbroken. */
class FavouritesHeldTest {

    private static final List<Favourite> ONE = list("One");
    private static final List<Favourite> TWO = list("Two");

    private final AtomicInteger refreshed = new AtomicInteger();
    private final AtomicInteger published = new AtomicInteger();
    private final AtomicBoolean live = new AtomicBoolean(true);
    /** How often the favourites have been counted lost by whoever tells of it, told here or not. */
    private final AtomicInteger counted = new AtomicInteger();
    private final FavouritesHeld held = new FavouritesHeld(StateLock.plain(), refreshed::incrementAndGet,
        published::incrementAndGet);

    private static List<Favourite> list(String title) {
        return List.of(new Favourite("FV:2/1", title, FavouriteType.INSTANT_PLAY, "x-uri:" + title, "", "", "", null));
    }

    private Consumer<CallResult<List<Favourite>>> reading() {
        return held.reading(live::get, counted::get, since -> counted.get() == since);
    }

    private static CallResult<List<Favourite>> ok(List<Favourite> list) {
        return new CallResult.Ok<>(list);
    }

    /** A container with no {@code res} plays from a synthesised address, which is what is sent and shared. */
    @Test
    void theAddressOfAContainerWithoutOneIsTheOneItIsQueuedThrough() {
        var container = new Favourite("FV:2/1", "Album", FavouriteType.INSTANT_PLAY, null, "<DIDL/>",
            "object.container.album.musicAlbum", "1004206cinvented", null);
        reading().accept(ok(List.of(container)));
        String address = "x-rincon-cpcontainer:1004206cinvented";

        assertThat(held.uriOf(FavouriteIds.of("FV:2/1"))).contains(address);
        assertThat(held.sharing(address)).isEqualTo(1);
        assertThat(held.sharing("x-uri:other")).isZero();
    }

    @Test
    void nothingIsHeldOrCurrentBeforeAListIsRead() {
        assertThat(held.known()).isFalse();
        assertThat(held.current()).isFalse();
        assertThat(held.list()).isEmpty();
    }

    @Test
    void aListReadWithNothingLostIsKeptAndCurrent() {
        reading().accept(ok(ONE));

        assertThat(held.list()).isEqualTo(ONE);
        assertThat(held.current()).isTrue();
        assertThat(refreshed).hasValue(1);
    }

    @Test
    void aListReadAcrossALossThatIsCountedAndNotToldIsShownAndNotStoodBy() {
        reading().accept(ok(ONE));
        Consumer<CallResult<List<Favourite>>> into = reading();
        counted.incrementAndGet();

        into.accept(ok(TWO));

        assertThat(held.list()).isEqualTo(TWO);
        assertThat(held.current()).isFalse();
        reading().accept(ok(TWO));
        assertThat(held.current()).isTrue();
    }

    @Test
    void aLossAfterAReadKeepsTheListAndSaysItIsNoLongerCurrent() {
        reading().accept(ok(ONE));

        held.lost();

        assertThat(held.list()).isEqualTo(ONE);
        assertThat(held.known()).isTrue();
        assertThat(held.current()).isFalse();
        assertThat(published).hasValue(1);
    }

    @Test
    void aReadBegunAfterALossMakesUpForIt() {
        held.lost();
        held.lost();

        reading().accept(ok(ONE));

        assertThat(held.current()).isTrue();
    }

    @Test
    void aLossDuringAReadLeavesItsListShownAndNotCurrent() {
        Consumer<CallResult<List<Favourite>>> read = reading();

        held.lost();
        read.accept(ok(ONE));

        assertThat(held.list()).isEqualTo(ONE);
        assertThat(held.current()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false", "false, false"})
    void aReadNotCertainAllTheWayThroughGivesItsListAndRestoresNothing(boolean before, boolean after) {
        live.set(before);
        Consumer<CallResult<List<Favourite>>> read = reading();
        live.set(after);

        read.accept(ok(ONE));

        assertThat(held.list()).isEqualTo(ONE);
        assertThat(held.current()).isFalse();
    }

    @Test
    void aReadThatIsNotCertainOverACurrentListIsShownAndNotStoodByEvenAfterAnotherLoss() {
        held.lost();
        reading().accept(ok(ONE));
        live.set(false);

        reading().accept(ok(TWO));

        assertThat(held.list()).isEqualTo(TWO);
        assertThat(held.current()).isFalse();
        held.lost();
        assertThat(held.current()).isFalse();
    }

    @Test
    void anUncertainListThatOvertakesACertainReadDoesNotStopItRestoring() {
        held.lost();
        Consumer<CallResult<List<Favourite>>> certain = reading();
        held.reading(() -> false, () -> 0L, since -> true).accept(ok(TWO));

        certain.accept(ok(ONE));

        assertThat(held.list()).isEqualTo(ONE);
        assertThat(held.current()).isTrue();
    }

    @Test
    void aFailedReadIsALossAndKeepsWhatWasHeld() {
        reading().accept(ok(ONE));

        reading().accept(new CallResult.TimedOut<>(Step.BROWSE));

        assertThat(held.list()).isEqualTo(ONE);
        assertThat(held.current()).isFalse();
        assertThat(published).hasValue(1);
    }

    @Test
    void aListLoadedByHandIsCurrent() {
        held.lost();

        held.loaded(TWO);

        assertThat(held.current()).isTrue();
        assertThat(held.listed(FavouriteIds.of("FV:2/1"), "x-uri:Two"))
            .contains(TWO.getFirst());
    }

    @Test
    void anOlderReadThatEndsAfterANewerOneHasRestoredLeavesTheListCurrent() {
        Consumer<CallResult<List<Favourite>>> older = reading();
        held.lost();
        reading().accept(ok(TWO));

        older.accept(ok(ONE));

        assertThat(held.current()).isTrue();
    }

    @Test
    void theAddressIsThatOfTheFavouriteAskedForWhereverItStandsInTheList() {
        held.loaded(List.of(at("FV:2/1", "x-uri:One"), at("FV:2/2", "x-uri:Two")));

        assertThat(held.uriOf(FavouriteIds.of("FV:2/2"))).contains("x-uri:Two");
        assertThat(held.uriOf(FavouriteIds.of("FV:2/3"))).isEmpty();
    }

    private static Favourite at(String id, String uri) {
        return new Favourite(id, "Invented", FavouriteType.INSTANT_PLAY, uri, "", "", "", null);
    }
}
