package org.gregochr.home.sonos.command;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * What this run has sent an address as is only ever added to, so no order of events, plays and moves can make it name
 * a title or one of two favourites that it cannot stand by (ADR-0045). Every address and title here is made up.
 */
class ExecutorStreamDoubtTest {

    private static final String SHARED = "x-test:fv";
    private static final String FIRST = FavouriteIds.of("FV:2/1");

    /** Another thread publishes each time the rooms' lock is let go: the title is the stream's or unknown. */
    @Test
    void noReportBetweenTheStepsOfAPlaySaysTheStreamHasNoTitle() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            String uri = radio("one").stream().uri();
            rig.sonos.report(1, playing("x-test:before"));
            List<RoomState> between = new CopyOnWriteArrayList<>();
            AtomicBoolean publishing = new AtomicBoolean();
            rig.sonos.onCall(call -> {
                if (call.startsWith("playStream(")) {
                    rig.sonos.report(1, playing(uri));
                    rig.afterRooms = () -> {
                        if (publishing.compareAndSet(false, true)) {
                            rig.sonos.report(2, playing("x-test:elsewhere"));
                            between.add(reported(rig, 1));
                            publishing.set(false);
                        }
                    };
                }
            });

            rig.run(1, radio("one"));

            assertThat(between).isNotEmpty().allSatisfy(state -> assertThat(
                state.unknown().names().contains("streamTitle") || "one".equals(state.streamTitle())).isTrue());
        }
    }

    /** One address under two titles: whichever play was answered, neither is stood by. */
    @ParameterizedTest
    @MethodSource("answers")
    void anAddressSentUnderTwoTitlesHasNoKnownTitle(CallResult.Failure<Void> second) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            var again = retitled("one", "two");
            rig.sonos.report(1, playing("x-test:before"));
            rig.run(1, radio("one"));
            if (second != null) {
                rig.sonos.failNext(Step.PLAY, 1, second);
            }
            rig.run(1, again);

            rig.sonos.report(1, playing(again.stream().uri()));

            assertThat(reported(rig, 1).unknown().names()).contains("streamTitle");
        }
    }

    private static Stream<CallResult.Failure<Void>> answers() {
        return Stream.of(null, new CallResult.TimedOut<>(Step.PLAY),
            new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.SET_URI));
    }

    /** Sent while a player is loaded with it: the doubt is said at once, with no word from any speaker. */
    @Test
    void anAddressAPlayerIsLoadedWithIsInDoubtAsSoonAsItIsSent() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.report(1, playing(radio("one").stream().uri()));
            assertThat(reported(rig, 1).unknown().names()).doesNotContain("streamTitle");
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));

            rig.run(1, radio("one"));

            assertThat(reported(rig, 1).unknown().names()).contains("streamTitle");
        }
    }

    /** Found loaded from an earlier run: what this run then calls it is not what every player with it plays. */
    @Test
    void aStreamFoundLoadedHasNoKnownTitleEvenWhenThisRunHasSinceSentIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            String uri = radio("one").stream().uri();
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.report(2, playing(uri));

            rig.run(1, radio("one"));
            rig.sonos.report(1, playing(uri));

            assertThat(reported(rig, 1).unknown().names()).contains("streamTitle");
            assertThat(reported(rig, 1).streamTitle()).isEqualTo("one");
        }
    }

    /** A member says what it is loaded with only once it leads: what this run sent before is not found there. */
    @Test
    void aMemberThatTakesOverAStreamThisRunSentHasNotFoundIt() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            String uri = radio("one").stream().uri();
            rig.sonos.report(2, playing("x-rincon:" + FakeIds.PLAYER_1));
            rig.run(1, radio("one"));
            rig.sonos.publish(Topologies.of(2, 1, 2));
            rig.sonos.report(2, playing(uri));
            assertThat(reported(rig, 2).unknown().names()).contains("streamTitle");

            rig.run(2, radio("one"));

            assertThat(reported(rig, 2).unknown().names()).doesNotContain("streamTitle");
            assertThat(reported(rig, 2).streamTitle()).isEqualTo("one");
        }
    }

    /** Taken out of its group and played in one command, its first word is the stream of that command. */
    @Test
    void aMemberPlayedOutOfItsGroupKnowsTheTitleItWasGiven() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            StreamSpec alone = new StreamSpec(radio("one").stream(), List.of(), null);
            rig.sonos.report(2, playing("x-rincon:" + FakeIds.PLAYER_1));

            assertThat(rig.run(2, alone)).isEqualTo(new Outcome.Succeeded(false, null));
            rig.sonos.report(2, playing(alone.stream().uri()));

            assertThat(reported(rig, 2).unknown().names()).doesNotContain("streamTitle");
            assertThat(reported(rig, 2).streamTitle()).isEqualTo("one");
        }
    }

    /** A late word of what was loaded before takes nothing back of what has been sent. */
    @Test
    void aLateWordOfTheThingBeforeDoesNotEndTheDoubtOfAStreamJustSent() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            String uri = radio("one").stream().uri();
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.report(1, playing(uri));
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            rig.run(1, radio("one"));

            rig.sonos.report(1, playing("x-test:late"));
            rig.sonos.report(1, playing(uri));

            assertThat(reported(rig, 1).unknown().names()).contains("streamTitle");
        }
    }

    /** The room moves as the play notes what it sends: the last check comes after, so nothing goes to the old one. */
    @Test
    void aRoomThatMovesAsTheAddressIsNotedIsNotSentToItsOldCoordinator() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            AtomicBoolean moved = new AtomicBoolean();
            rig.afterRooms = () -> {
                if (moved.compareAndSet(false, true)) {
                    rig.sonos.publish(Topologies.grouped(2, 2, 1));
                }
            };

            rig.run(1, radio("one"));

            assertThat(rig.sonos.calls()).contains("playStream(2,one)").doesNotContain("playStream(1,one)");
        }
    }

    /** The new coordinator's own earlier mark at the address does not speak for what the old one was sent. */
    @Test
    void theNewCoordinatorsOwnOldMarkDoesNotNameTheStreamThatMovedToIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            String uri = radio("one").stream().uri();
            rig.run(2, retitled("one", "two"));
            rig.run(1, radio("one"));

            rig.sonos.publish(Topologies.grouped(2, 2, 1));
            rig.sonos.report(2, playing(uri));

            assertThat(reported(rig, 2).unknown().names()).contains("streamTitle");
        }
    }

    /** Found at the start on one player and heard on another later: in either order of the two events. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aStreamFoundLoadedStaysUntoldWhicheverEventOfItsMoveComesFirst(boolean oldFirst) {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.report(2, playing("x-test:before"));
            rig.sonos.report(1, playing(SHARED));
            Runnable old = () -> rig.sonos.report(1, playing("x-test:gone"));
            Runnable next = () -> rig.sonos.report(2, playing(SHARED));

            (oldFirst ? old : next).run();
            (oldFirst ? next : old).run();

            assertThat(reported(rig, 2).unknown().names()).contains("streamTitle");
        }
    }

    /** A later play ends nothing: the address may be loaded by anybody, on any player. */
    @Test
    void aStreamStaysInDoubtAfterALaterPlay() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, playing("x-test:before"));
            rig.run(1, radio("one"));
            rig.run(1, radio("two"));

            rig.sonos.report(1, playing("x-test:other"));
            rig.sonos.report(1, playing(radio("one").stream().uri()));

            assertThat(reported(rig, 1).unknown().names()).contains("streamTitle");
            assertThat(reported(rig, 1).streamTitle()).isNull();
        }
    }

    /** The coordinator leaves and the music stays: the new one is loaded with a stream this run played or sent. */
    @ParameterizedTest
    @MethodSource("answers")
    void aStreamThatMovesToAnotherCoordinatorHasNoKnownTitle(CallResult.Failure<Void> answer) throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            String uri = radio("one").stream().uri();
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.report(2, playing("x-rincon:" + FakeIds.PLAYER_1));
            if (answer != null) {
                rig.sonos.failNext(Step.PLAY, 1, answer);
            }
            rig.run(1, radio("one"));
            rig.sonos.report(1, playing(uri));

            rig.sonos.publish(Topologies.of(2, 1, 2));
            rig.sonos.report(1, playing("x-test:gone"));
            rig.sonos.report(2, playing(uri));

            assertThat(reported(rig, 2).unknown().names()).contains("streamTitle");
            assertThat(reported(rig, 2).streamTitle()).isNull();
        }
    }

    /** Two favourites at one address are never told apart, whoever played one; the value is still the mark's. */
    @Test
    void aFavouriteSharingItsAddressIsNotKnownEvenAfterThisServicesOwnPlay() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            twins(rig);
            rig.sonos.report(2, playing("x-rincon:" + FakeIds.PLAYER_1));
            rig.run(1, new FavouriteSpec("fav_a", FIRST, null, null));
            rig.sonos.report(1, playing(SHARED));
            assertThat(reported(rig, 1).favourite()).isEqualTo("fav_a");
            assertThat(reported(rig, 1).unknown().names()).contains("favourite");

            rig.sonos.publish(Topologies.of(2, 1, 2));
            rig.sonos.report(2, playing(SHARED));

            assertThat(reported(rig, 2).unknown().names()).contains("favourite");
        }
    }

    /** The play was never answered, so only the note made before the send says this run sent the address. */
    @Test
    void aPlayerWhoseFirstWordIsAFavouriteSentButNeverAnsweredHasNotFoundIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            twins(rig);
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            rig.run(1, new FavouriteSpec("fav_a", FIRST, null, null));

            rig.sonos.report(1, playing(SHARED));

            assertThat(reported(rig, 1).unknown().names()).doesNotContain("streamTitle");
        }
    }

    private static void twins(SonosRig rig) {
        rig.states.favouritesLoaded(List.of(shared("FV:2/1", "Fav A"), shared("FV:2/2", "Fav B")));
    }

    private static Favourite shared(String id, String title) {
        return new Favourite(id, title, FavouriteType.INSTANT_PLAY, SHARED, "<DIDL/>",
            "object.item.audioItem.audioBroadcast");
    }

    private static PlayerReport playing(String uri) {
        return new PlayerReport(null, uri, SourceKind.RADIO, null, null, null, TrackState.ABSENT, null, null, null);
    }

    private static RoomState reported(SonosRig rig, int number) {
        return (RoomState) rig.store.get(rig.room(number)).reported();
    }

    /** The address of one stream under another title. */
    private static StreamSpec retitled(String stream, String title) {
        return new StreamSpec(StreamUrls.target("http://h.example.com/" + stream, title), null, null);
    }

    private static StreamSpec radio(String title) {
        return new StreamSpec(StreamUrls.target("http://h.example.com/" + title, title), null, null);
    }

    /** An item is sent too, so a player whose first word is its address has not found it there. */
    @Test
    void aPlayerWhoseFirstWordIsAnItemThisRunSentHasNotFoundIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            ItemSpec item = new ItemSpec(new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC,
                MusicItem.Type.PLAYLIST, "pl.00000000000000000000000000000000"), "Dinner"), null, null);
            assertThat(rig.run(1, item)).isEqualTo(new Outcome.Succeeded(false, null));

            rig.sonos.report(1, playing(item.uri()));

            assertThat(reported(rig, 1).unknown().names()).doesNotContain("streamTitle");
        }
    }
}
