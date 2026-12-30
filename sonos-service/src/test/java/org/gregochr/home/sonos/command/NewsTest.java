package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.OTHER;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.look;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.plainPlay;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.room;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.RoomFacts.Last;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/** Version 3, section 3's last item: which reports may be from before our last load, and what becomes of them. */
class NewsTest {

    private static News loaded(boolean wasPlaying) {
        return News.none().sent(RELAY, ALBUM, DIRECT, wasPlaying, seconds(100), RoomFacts.NEVER, RoomFacts.NEVER);
    }

    private static News.Word word(News news, String address, Doing doing, long second) {
        return news.of(seen(address, doing), false, RoomFacts.NEVER, seconds(second));
    }

    private static Observation unnamed(String address, Doing doing) {
        Observation named = seen(address, doing);
        return new Observation(named.address(), named.relayed(), named.direct(), named.anyRelay(), doing, false);
    }

    private static RoomEvent told(Observation seen) {
        return new RoomEvent.Seen(seen, nobody(), RoomEvent.From.REPORT, RoomFacts.NEVER);
    }

    @Test
    void withNothingLoadedEveryReportCounts() {
        assertThat(word(News.none(), RELAY, Doing.STOPPED, 1)).isEqualTo(News.Word.COUNTS);
    }

    @Test
    void theReplacedAddressAndOneHeldBeforeAreOldMusicHoweverLate() {
        for (long second : new long[] {101, 130, 131, 4000}) {
            assertThat(word(loaded(false), ALBUM, Doing.PLAYING, second)).isEqualTo(News.Word.OLD);
            assertThat(word(loaded(false), DIRECT, Doing.STOPPED, second)).isEqualTo(News.Word.OLD);
        }
    }

    @Test
    void anAddressTheRoomNeverHeldCountsAtOnce() {
        assertThat(word(loaded(false), OTHER, Doing.PLAYING, 101)).isEqualTo(News.Word.COUNTS);
        assertThat(word(loaded(false), OTHER, Doing.STOPPED, 101)).isEqualTo(News.Word.COUNTS);
    }

    @Test
    void theLoadsOwnAddressCountsAtOnceWhereItFits() {
        assertThat(word(loaded(false), RELAY, Doing.TRANSITIONING, 101)).isEqualTo(News.Word.COUNTS);
        assertThat(word(loaded(false), RELAY, Doing.PLAYING, 101)).isEqualTo(News.Word.COUNTS);
        assertThat(word(loaded(true), RELAY, Doing.TRANSITIONING, 101)).isEqualTo(News.Word.COUNTS);
    }

    @Test
    void whatMayStillBeFromBeforeIsDoubtedForThirtySeconds() {
        for (long second : new long[] {100, 130}) {
            assertThat(word(loaded(false), RELAY, Doing.STOPPED, second)).isEqualTo(News.Word.DOUBTED);
            assertThat(word(loaded(false), RELAY, Doing.PAUSED, second)).isEqualTo(News.Word.DOUBTED);
            assertThat(word(loaded(true), RELAY, Doing.PLAYING, second)).isEqualTo(News.Word.DOUBTED);
        }
        assertThat(word(loaded(false), RELAY, Doing.STOPPED, 131)).isEqualTo(News.Word.COUNTS);
        assertThat(word(loaded(true), RELAY, Doing.PLAYING, 131)).isEqualTo(News.Word.COUNTS);
    }

    @Test
    void aReportThatNamesNoAddressIsDoubtedForThirtySecondsWhateverItSays() {
        assertThat(loaded(false).of(unnamed(ALBUM, Doing.TRANSITIONING), false,
            RoomFacts.NEVER, seconds(130))).isEqualTo(News.Word.DOUBTED);
        assertThat(loaded(false).of(unnamed(ALBUM, Doing.TRANSITIONING), false,
            RoomFacts.NEVER, seconds(131))).isEqualTo(News.Word.COUNTS);
    }

    @Test
    void theLoadsOwnAddressIsNotOldThoughHeldBeforeAndOneAReadFindsIsNoLonger() {
        News onto = News.none().sent(RELAY, RELAY, RELAY, false, seconds(100), RoomFacts.NEVER, RoomFacts.NEVER);
        assertThat(word(onto, RELAY, Doing.PLAYING, 101)).isEqualTo(News.Word.COUNTS);
        assertThat(word(loaded(false).found(ALBUM), ALBUM, Doing.PLAYING, 101)).isEqualTo(News.Word.COUNTS);
        assertThat(word(loaded(false).found(OTHER), ALBUM, Doing.PLAYING, 101)).isEqualTo(News.Word.OLD);
        News next = loaded(false).sent(OTHER, null, null, false, seconds(110), RoomFacts.NEVER, RoomFacts.NEVER);
        assertThat(word(next, ALBUM, Doing.PLAYING, 111)).isEqualTo(News.Word.OLD);
    }

    @Test
    void theSameStateToldAgainKeepsTheTimeItWasFirstTold() {
        News.Report first = new News.Report(seen(RELAY, Doing.STOPPED), nobody(), 1, RoomFacts.NEVER);
        News.Report again = new News.Report(seen(RELAY, Doing.STOPPED), nobody(), 2, RoomFacts.NEVER);
        News.Report other = new News.Report(seen(RELAY, Doing.PAUSED), nobody(), 3, RoomFacts.NEVER);
        News.Report elsewhere = new News.Report(seen(ALBUM, Doing.PAUSED), nobody(), 4, RoomFacts.NEVER);

        News held = loaded(false).doubting(first);
        assertThat(held.doubting(again).doubted()).isEqualTo(first);
        assertThat(held.doubting(other).doubted()).isEqualTo(other);
        assertThat(held.doubting(other).doubting(elsewhere).doubted()).isEqualTo(elsewhere);
        assertThat(held.settled().doubted()).isNull();
    }

    /** A favourite pressed at 0, loaded on the relay over an album, its call still out. */
    private static Room sent() {
        return room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, RELAY, false));
    }

    private static Room answered() {
        return sent().answered(1, Delivery.ANSWERED, false);
    }

    /** As {@link #answered}, and seen opening, so that a stop after it is a change. */
    private static Room opening() {
        return answered().at(2, report(RELAY, Doing.TRANSITIONING));
    }

    @Test
    void aDoubtedReportChangesNothingAndTheDecisionWaitsForTheRead() {
        Room before = answered();
        Room after = answered().at(3, report(RELAY, Doing.STOPPED));

        assertThat(after.facts().wish()).isEqualTo(before.facts().wish());
        assertThat(after.facts().said()).isEqualTo(before.facts().said());
        assertThat(after.facts().asksARead()).isTrue();
        assertThat(after.decide(4, seen(RELAY, Doing.STOPPED), nobody()))
            .isEqualTo(new Restore.Wait(seconds(4) + Restore.COMMAND));
    }

    @Test
    void theReadIsAskedOnlyOnceTheCallHasEndedAndAnEarlierOneSettlesNothing() {
        Room out = sent().at(2, report(RELAY, Doing.STOPPED));
        assertThat(out.facts().asksARead()).isFalse();
        out.at(3, read(RELAY, Doing.TRANSITIONING));
        assertThat(out.facts().news().doubted()).isNotNull();

        out.answered(4, Delivery.UNSURE, false);
        assertThat(out.facts().asksARead()).isTrue();
        out.at(5, read(RELAY, Doing.TRANSITIONING));
        assertThat(out.facts().asksARead()).isFalse();
        assertThat(out.facts().news().doubted()).isNull();
    }

    @Test
    void aReadThatAgreesDatesTheStopByTheReport() {
        Room room = opening().at(3, report(RELAY, Doing.STOPPED)).at(9, read(RELAY, Doing.STOPPED));

        assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
        assertThat(room.facts().silencedAt()).isEqualTo(seconds(3));
    }

    @Test
    void aReadThatDisagreesSaysWhatIsSoAndTheReportSaysNothing() {
        Room room = answered().at(3, report(RELAY, Doing.STOPPED)).at(9, read(RELAY, Doing.PLAYING));

        assertThat(room.facts().last()).isEqualTo(Last.MUSIC);
        assertThat(room.facts().said()).isEqualTo(Doing.PLAYING);
    }

    @Test
    void whereTheReadFailsAStopOrPauseReportedIsSomeonesAndAPlayingSaidNothing() {
        for (Doing quiet : new Doing[] {Doing.STOPPED, Doing.PAUSED}) {
            Room room = opening().at(3, report(RELAY, quiet)).at(9, look(Observation.none()));
            assertThat(room.facts().last()).isEqualTo(Last.SILENCE);
            assertThat(room.facts().silencedAt()).isEqualTo(seconds(3));
            assertThat(room.facts().asksARead()).isFalse();
        }
        // The room played there when the plain play went out, so its PLAYING is doubted.
        Room heard = answered().at(2, report(RELAY, Doing.PLAYING)).at(3, plainPlay(RELAY))
            .at(4, report(RELAY, Doing.PLAYING));
        assertThat(heard.facts().asksARead()).isFalse();
        heard.answered(5, Delivery.ANSWERED, false);
        assertThat(heard.facts().asksARead()).isTrue();
        heard.at(9, look(Observation.none()));
        assertThat(heard.facts().asksARead()).isFalse();
        assertThat(heard.facts().owed()).isNotNull();    }

    @Test
    void aLaterReportThatFitsSaysWhatIsSoAndNoReadIsAsked() {
        Room room = answered().at(3, report(RELAY, Doing.STOPPED)).at(4, report(RELAY, Doing.TRANSITIONING));

        assertThat(room.facts().news().doubted()).isNull();
        assertThat(room.facts().last()).isEqualTo(Last.MUSIC);
    }

    @Test
    void aReportOfTheReplacedAddressPaysNothingEvenOnTheStationsOwn() {
        Room room = room().pressed(0, true)
            .at(0, new RoomEvent.LoadSent(RoomEvent.By.MOVE, Rooms.KEY, RELAY, Restore.Loaded.RELAY, DIRECT, true,
                RoomFacts.NEVER))
            .answered(1, Delivery.ANSWERED, false).at(2, told(seen(DIRECT, Doing.PLAYING)));

        assertThat(room.facts().owed()).isNotNull();
        assertThat(room.facts().asksARead()).isFalse();
    }

    @Test
    void anUnnamedReportAsksForAReadWhateverItSays() {
        Room room = answered().at(3, told(unnamed(RELAY, Doing.TRANSITIONING)));

        assertThat(room.facts().asksARead()).isTrue();
        assertThat(room.facts().said()).isNull();
    }

    @Test
    void aSwapOrAPlayWithNoAddressLeavesNothingToTellOldReportsBy() {
        for (RoomEvent unknown : new RoomEvent[] {new RoomEvent.QuietSwap(), new RoomEvent.OtherPlayed()}) {
            Room room = answered().at(2, unknown);
            assertThat(room.facts().news()).isEqualTo(News.none());
        }
    }

    /**
     * A load is answered, the speaker is reported stopped just after, and a read finds it moving: the read's doing,
     * address and delay as given.
     */
    private static Last afterAStopJustAfterTheAnswer(long stopped, RoomEvent then) {
        return room().pressed(0, true).at(0, load(RoomEvent.By.PRESS, RELAY, true))
            .answered(1, Delivery.ANSWERED, false)
            .at(2, report(RELAY, Doing.TRANSITIONING)).at(stopped, report(RELAY, Doing.STOPPED))
            .at(stopped + 1, then).facts().last();
    }

    @Test
    void aStopReportedJustAfterOurLoadIsNotTakenUntilSomethingSaysSo() {
        assertThat(afterAStopJustAfterTheAnswer(30, read(RELAY, Doing.TRANSITIONING))).isEqualTo(Last.MUSIC);
        assertThat(afterAStopJustAfterTheAnswer(3, read(RELAY, Doing.PLAYING))).isEqualTo(Last.MUSIC);
        assertThat(afterAStopJustAfterTheAnswer(3, read(ALBUM, Doing.TRANSITIONING))).isEqualTo(Last.MUSIC);
        assertThat(afterAStopJustAfterTheAnswer(3, report(RELAY, Doing.TRANSITIONING))).isEqualTo(Last.MUSIC);
        // A read that finds it stopped, or one that fails: someone's. Later than 30 s it counts at once.
        assertThat(afterAStopJustAfterTheAnswer(3, read(RELAY, Doing.STOPPED))).isEqualTo(Last.SILENCE);
        assertThat(afterAStopJustAfterTheAnswer(3, look(Observation.none()))).isEqualTo(Last.SILENCE);
        assertThat(afterAStopJustAfterTheAnswer(31, read(RELAY, Doing.TRANSITIONING))).isEqualTo(Last.SILENCE);
    }

    @Test
    void soundOnTheRelaySaysAPlayingThatMightBeOldIsNot() {
        News held = News.none().sent(RELAY, null, RELAY, true, seconds(100), RoomFacts.NEVER, RoomFacts.NEVER);

        assertThat(held.of(seen(RELAY, Doing.PLAYING), true, RoomFacts.NEVER, seconds(101)))
            .isEqualTo(News.Word.COUNTS);
        assertThat(held.of(seen(RELAY, Doing.PLAYING), false, RoomFacts.NEVER, seconds(101)))
            .isEqualTo(News.Word.DOUBTED);
        assertThat(held.of(seen(RELAY, Doing.STOPPED), true, RoomFacts.NEVER, seconds(101)))
            .isEqualTo(News.Word.DOUBTED);
    }

    @Test
    void aSubscriptionMadeAfterTheSendTellsNothingOlder() {
        for (String address : new String[] {ALBUM, RELAY, OTHER}) {
            assertThat(loaded(true).of(seen(address, Doing.STOPPED), false, seconds(101), seconds(102)))
                .isEqualTo(News.Word.COUNTS);
        }
        // Made before the send, or at its very instant, its first report may tell of before.
        assertThat(loaded(false).of(seen(ALBUM, Doing.PLAYING), false, seconds(99), seconds(102)))
            .isEqualTo(News.Word.OLD);
        assertThat(loaded(false).of(seen(RELAY, Doing.STOPPED), false, seconds(100), seconds(102)))
            .isEqualTo(News.Word.DOUBTED);
    }

    @Test
    void theDoubtEndsWithAReportOfAnAddressTheRoomDidNotHold() {
        News fresh = News.none().sent(RELAY, ALBUM, ALBUM, false, seconds(100), RoomFacts.NEVER, RoomFacts.NEVER);

        News ended = fresh.counted(seen(RELAY, Doing.PLAYING));
        assertThat(ended.load()).isNull();
        assertThat(ended.former()).isEmpty();
        assertThat(ended.doubted()).isNull();
        // What our loads named is not forgotten: a read may yet speak against a report of one (section 24).
        assertThat(ended.named().addresses()).containsExactly(RELAY);
        assertThat(fresh.counted(seen(OTHER, Doing.PLAYING))).isSameAs(fresh);
        assertThat(fresh.counted(unnamed(RELAY, Doing.PLAYING))).isSameAs(fresh);
    }

    @Test
    void theDoubtStandsWhereTheRoomHeldTheAddressOrNobodyKnowsWhatItHeld() {
        for (String had : new String[] {RELAY, null}) {
            News held = News.none().sent(RELAY, ALBUM, had, false, seconds(100), RoomFacts.NEVER, RoomFacts.NEVER);

            assertThat(held.counted(seen(RELAY, Doing.PLAYING))).isSameAs(held);
        }
    }
}
