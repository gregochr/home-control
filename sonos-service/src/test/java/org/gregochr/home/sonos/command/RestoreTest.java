package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Decision;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Intent;
import org.gregochr.home.sonos.command.Restore.Last;
import org.gregochr.home.sonos.command.Restore.Leave;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Owed;
import org.gregochr.home.sonos.command.Restore.Send;
import org.gregochr.home.sonos.command.Restore.Shown;
import org.gregochr.home.sonos.command.Restore.Sureness;
import org.gregochr.home.sonos.command.Restore.Wait;
import org.gregochr.home.sonos.command.Restore.Why;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The decision table of docs/STEP-11.md 3.5: a test per row, one per pair of neighbours, and a whole walk. */
class RestoreTest {

    private static final long MADE = 1_000;
    private static final long DUE = MADE + Duration.ofSeconds(10).toNanos();
    private static final long NOW = DUE;
    private static final long EXPIRY = MADE + Restore.OWED_FOR;

    private static final Intent NOTHING_ASKED = new Intent(Last.NONE, false, false, false, false, false, false);
    private static final Intent SILENCE_REACHED = new Intent(Last.SILENCE, true, false, false, false, false, false);
    private static final Intent SILENCE_UNREACHED =
        new Intent(Last.SILENCE, false, false, false, false, false, false);
    private static final Intent QUICK_STOP = new Intent(Last.SILENCE, true, true, false, false, false, true);
    private static final Intent COMMAND_WAITS = new Intent(Last.MUSIC, false, false, true, false, false, false);
    private static final Intent STOP_JUDGED = new Intent(Last.MUSIC, false, false, false, true, false, false);
    private static final Intent JUST_ASKED = new Intent(Last.MUSIC, false, false, false, false, true, false);

    private static final Evidence NOBODY = new Evidence(false, false, false, Ended.NONE);
    private static final Evidence SENT_AUDIO = new Evidence(true, true, true, Ended.NONE);
    private static final Evidence CONNECTED = new Evidence(true, false, true, Ended.NONE);
    private static final Evidence HUNG_UP = new Evidence(false, false, false, Ended.BY_SPEAKER);

    private static final Observation SILENT = new Observation(Shown.NO_ANSWER, Doing.STOPPED, false, false);

    private static Owed owed() {
        return owed(Cause.LOADED, Loaded.RELAY, Sureness.SURE, 0);
    }

    private static Owed owed(Cause cause, Loaded loaded, Sureness answer, int tries) {
        return new Owed("key", cause, MADE, DUE, tries, loaded, answer, true);
    }

    private static Observation saw(Shown shown, Doing doing) {
        return new Observation(shown, doing, false, false);
    }

    private static final Observation STOPPED_ON_OURS = saw(Shown.OWED_RELAY, Doing.STOPPED);

    private static Decision decide(Intent intent, Owed owed, Observation seen, Evidence heard, long now) {
        return Restore.decide(intent, owed, seen, heard, now);
    }

    private static Decision leave(Why why) {
        return new Leave(why);
    }

    @Test
    void row1NothingOwed() {
        assertThat(decide(NOTHING_ASKED, null, STOPPED_ON_OURS, NOBODY, NOW)).isEqualTo(leave(Why.NOTHING_OWED));
        // Before row 3: silence asked of a room owed nothing ends nothing.
        assertThat(decide(SILENCE_REACHED, null, SILENT, NOBODY, EXPIRY)).isEqualTo(leave(Why.NOTHING_OWED));
    }

    @Test
    void row2TenMinutesOld() {
        assertThat(decide(NOTHING_ASKED, owed(), STOPPED_ON_OURS, NOBODY, EXPIRY)).isEqualTo(leave(Why.EXPIRED));
        assertThat(decide(NOTHING_ASKED, owed(), STOPPED_ON_OURS, NOBODY, EXPIRY - 1)).isEqualTo(new Send());
        // Before row 3, and before row 5's wait.
        assertThat(decide(SILENCE_REACHED, owed(), STOPPED_ON_OURS, NOBODY, EXPIRY)).isEqualTo(leave(Why.EXPIRED));
        assertThat(decide(SILENCE_UNREACHED, owed(), SILENT, NOBODY, EXPIRY)).isEqualTo(leave(Why.EXPIRED));
    }

    @Test
    void row3SilenceThatReachedTheSpeaker() {
        assertThat(decide(SILENCE_REACHED, owed(), STOPPED_ON_OURS, NOBODY, NOW)).isEqualTo(leave(Why.SILENCED));
        // Though nothing answers: before rows 5 and 7.
        assertThat(decide(SILENCE_REACHED, owed(), SILENT, NOBODY, NOW)).isEqualTo(leave(Why.SILENCED));
        // A quick stop is not that silence.
        assertThat(decide(QUICK_STOP, owed(), STOPPED_ON_OURS, NOBODY, NOW)).isEqualTo(new Send());
    }

    @Test
    void row4SilenceNotReachedOfASpeakerThatAnswers() {
        assertThat(decide(SILENCE_UNREACHED, owed(), STOPPED_ON_OURS, NOBODY, NOW))
            .isEqualTo(leave(Why.SILENCED));
        assertThat(decide(SILENCE_UNREACHED, owed(), saw(Shown.UNREADABLE, Doing.STOPPED), NOBODY, NOW))
            .isEqualTo(leave(Why.SILENCED));
    }

    @Test
    void row5SilenceNotReachedOfASpeakerThatDoesNot() {
        assertThat(decide(SILENCE_UNREACHED, owed(), SILENT, NOBODY, NOW)).isEqualTo(new Wait(EXPIRY));
    }

    @Test
    void row6SomethingStillToRun() {
        for (Intent intent : List.of(COMMAND_WAITS, STOP_JUDGED, JUST_ASKED)) {
            assertThat(decide(intent, owed(), STOPPED_ON_OURS, NOBODY, NOW)).isEqualTo(new Wait(NOW));
            // Before row 8: what is chosen now may be the command's doing.
            assertThat(decide(intent, owed(), saw(Shown.OTHER, Doing.PLAYING), NOBODY, NOW))
                .isEqualTo(new Wait(NOW));
        }
    }

    @Test
    void row7NoAnswerOrUnreadable() {
        assertThat(decide(NOTHING_ASKED, owed(), SILENT, NOBODY, NOW)).isEqualTo(new Wait(NOW));
        assertThat(decide(NOTHING_ASKED, owed(), saw(Shown.UNREADABLE, Doing.PAUSED), NOBODY, NOW))
            .isEqualTo(new Wait(NOW));
    }

    @ParameterizedTest
    @EnumSource(Doing.class)
    void row8SomethingElseChosen(Doing doing) {
        assertThat(decide(NOTHING_ASKED, owed(), saw(Shown.OTHER, doing), NOBODY, NOW))
            .isEqualTo(leave(Why.CHOSEN_ELSE));
    }

    @ParameterizedTest
    @EnumSource(Doing.class)
    void row9TheStationsOwnAddressAfterASureLoadOfTheRelays(Doing doing) {
        assertThat(decide(NOTHING_ASKED, owed(), saw(Shown.OWN_DIRECT, doing), NOBODY, NOW))
            .isEqualTo(leave(Why.CHOSEN_ELSE));
    }

    @Test
    void row10TheReplacedAddressAtRestAfterAnUnsureLoad() {
        Owed unsure = owed(Cause.LOADED, Loaded.RELAY, Sureness.UNSURE, 0);
        for (Shown shown : List.of(Shown.REPLACED, Shown.OWN_DIRECT)) {
            for (Doing doing : List.of(Doing.PLAYING, Doing.PAUSED)) {
                assertThat(decide(NOTHING_ASKED, unsure, saw(shown, doing), SENT_AUDIO, DUE - 1))
                    .isEqualTo(new Wait(DUE));
                assertThat(decide(NOTHING_ASKED, unsure, saw(shown, doing), SENT_AUDIO, DUE))
                    .isEqualTo(leave(Why.CHOSEN_ELSE));
            }
            // At rest only: a speaker stopped or opening there is as before the load.
            assertThat(decide(NOTHING_ASKED, unsure, saw(shown, Doing.STOPPED), NOBODY, NOW)).isEqualTo(new Send());
            assertThat(decide(NOTHING_ASKED, unsure, saw(shown, Doing.TRANSITIONING), NOBODY, NOW))
                .isEqualTo(new Send());
        }
        // Where the load replaced something else, the station's own address is not that.
        Owed overAlbum = new Owed("key", Cause.LOADED, MADE, DUE, 0, Loaded.RELAY, Sureness.UNSURE, false);
        assertThat(decide(NOTHING_ASKED, overAlbum, saw(Shown.OWN_DIRECT, Doing.PLAYING), NOBODY, DUE))
            .isEqualTo(new Send());
        // A sure load of the station's own address shows it: that is the load, not what was before.
        assertThat(decide(NOTHING_ASKED, owed(Cause.LOADED, Loaded.DIRECT, Sureness.UNSURE, 0),
            saw(Shown.OWN_DIRECT, Doing.PAUSED), NOBODY, NOW)).isEqualTo(leave(Why.PAUSED));
    }

    @Test
    void row11Paused() {
        assertThat(decide(NOTHING_ASKED, owed(), saw(Shown.OWED_RELAY, Doing.PAUSED), NOBODY, DUE - 1))
            .isEqualTo(leave(Why.PAUSED));
        assertThat(Why.PAUSED.silences()).isTrue();
        assertThat(Why.STOPPED_BY_PERSON.silences()).isTrue();
        assertThat(Why.PAID.silences()).isFalse();
    }

    @Test
    void row12PlayingTheStationsOwnAddressAsLoaded() {
        Owed direct = owed(Cause.LOADED, Loaded.DIRECT, Sureness.SURE, 0);
        assertThat(decide(NOTHING_ASKED, direct, saw(Shown.OWN_DIRECT, Doing.PLAYING), NOBODY, DUE - 1))
            .isEqualTo(leave(Why.PAID));
    }

    @Test
    void row13PlayingTheRelayWithAudioSent() {
        Observation playing = saw(Shown.OWED_RELAY, Doing.PLAYING);
        assertThat(decide(NOTHING_ASKED, owed(), playing, SENT_AUDIO, DUE - 1)).isEqualTo(leave(Why.PAID));
        assertThat(decide(NOTHING_ASKED, owed(), playing, CONNECTED, DUE - 1)).isEqualTo(new Wait(DUE));
        assertThat(decide(NOTHING_ASKED, owed(), playing, NOBODY, DUE)).isEqualTo(new Send());
        // Audio of the relay pays nothing on an address that is not the one owed.
        assertThat(decide(NOTHING_ASKED, owed(Cause.LOADED, Loaded.DIRECT, Sureness.SURE, 0),
            saw(Shown.REPLACED, Doing.PLAYING), SENT_AUDIO, DUE)).isEqualTo(new Send());
    }

    @Test
    void row14StoppedAfterTheMusicWasSeen() {
        Observation seenBefore = new Observation(Shown.OWED_RELAY, Doing.STOPPED, false, true);
        assertThat(decide(NOTHING_ASKED, owed(), seenBefore, CONNECTED, DUE - 1))
            .isEqualTo(leave(Why.STOPPED_BY_PERSON));
        assertThat(decide(NOTHING_ASKED, owed(), seenBefore, NOBODY, NOW)).isEqualTo(new Send());
        assertThat(decide(NOTHING_ASKED, owed(), STOPPED_ON_OURS, CONNECTED, NOW)).isEqualTo(new Send());
        assertThat(decide(QUICK_STOP, owed(), seenBefore, CONNECTED, NOW)).isEqualTo(new Send());
        Observation firstWord = new Observation(Shown.OWED_RELAY, Doing.STOPPED, true, true);
        assertThat(decide(NOTHING_ASKED, owed(), firstWord, CONNECTED, NOW)).isEqualTo(new Send());
        // Only a stop: one still opening is not anyone's doing.
        assertThat(decide(NOTHING_ASKED, owed(),
            new Observation(Shown.OWED_RELAY, Doing.TRANSITIONING, false, true), CONNECTED, NOW))
            .isEqualTo(new Send());
    }

    @Test
    void row15ASpeakerThatHungUpByItself() {
        Owed lost = owed(Cause.LISTENER_LOST, Loaded.RELAY, Sureness.SURE, 0);
        assertThat(decide(NOTHING_ASKED, lost, STOPPED_ON_OURS, HUNG_UP, DUE - 1))
            .isEqualTo(leave(Why.STOPPED_BY_PERSON));
        for (Ended ending : List.of(Ended.STUCK, Ended.STATION, Ended.NONE)) {
            assertThat(decide(NOTHING_ASKED, lost, STOPPED_ON_OURS, new Evidence(false, false, false, ending), NOW))
                .isEqualTo(new Send());
        }
        assertThat(decide(NOTHING_ASKED, lost, new Observation(Shown.OWED_RELAY, Doing.STOPPED, true, false),
            HUNG_UP, NOW)).isEqualTo(new Send());
        assertThat(decide(NOTHING_ASKED, owed(Cause.OUT_OF_REACH, Loaded.RELAY, Sureness.SURE, 0), STOPPED_ON_OURS,
            HUNG_UP, NOW)).isEqualTo(new Send());
    }

    @Test
    void row16BeforeItIsDue() {
        assertThat(decide(NOTHING_ASKED, owed(), STOPPED_ON_OURS, NOBODY, DUE - 1)).isEqualTo(new Wait(DUE));
        // Before row 17: the last load has its time too.
        assertThat(decide(NOTHING_ASKED, owed(Cause.LOADED, Loaded.RELAY, Sureness.SURE, Restore.TRIES),
            STOPPED_ON_OURS, NOBODY, DUE - 1)).isEqualTo(new Wait(DUE));
    }

    @Test
    void row17FiveTriesMade() {
        assertThat(decide(NOTHING_ASKED, owed(Cause.LOADED, Loaded.RELAY, Sureness.SURE, Restore.TRIES),
            STOPPED_ON_OURS, NOBODY, DUE)).isEqualTo(leave(Why.GAVE_UP));
        assertThat(decide(NOTHING_ASKED, owed(Cause.LOADED, Loaded.RELAY, Sureness.SURE, Restore.TRIES - 1),
            STOPPED_ON_OURS, NOBODY, DUE)).isEqualTo(new Send());
    }

    @ParameterizedTest
    @EnumSource(value = Doing.class, names = {"STOPPED", "TRANSITIONING", "PLAYING"})
    void row18AnythingElseIsRestored(Doing doing) {
        assertThat(decide(NOTHING_ASKED, owed(), saw(Shown.OWED_RELAY, doing), NOBODY, NOW)).isEqualTo(new Send());
    }

    @Test
    void eachLoadIsGivenLongerThanTheOneBefore() {
        List<Long> waits = new ArrayList<>();
        for (int tries = 0; tries <= Restore.TRIES + 1; tries++) {
            waits.add(Restore.waitAfter(tries).toSeconds());
        }
        assertThat(waits).containsExactly(10L, 20L, 40L, 80L, 160L, 200L, 200L);
    }

    /** Every input of the finite ones, at the times that matter. */
    @Test
    void theInvariantsHoldOverEveryInput() {
        int restored = 0;
        List<Owed> debts = debts();
        for (Intent intent : intents()) {
            for (Owed owed : debts) {
                for (Observation seen : observations()) {
                    for (Evidence heard : evidence()) {
                        for (long now : List.of(DUE - 1, DUE, EXPIRY)) {
                            Decision decision = decide(intent, owed, seen, heard, now);
                            assertThat(decision).isNotNull();
                            if (decision instanceof Send) {
                                restored++;
                                restorable(intent, owed, seen, heard, now);
                            }
                        }
                    }
                }
            }
        }
        assertThat(restored).isPositive();
    }

    private static void restorable(Intent intent, Owed owed, Observation seen, Evidence heard, long now) {
        String input = intent + " " + owed + " " + seen + " " + heard;
        assertThat(intent.last() != Last.SILENCE || intent.quickStop() && intent.reachedSpeaker())
            .as("silence %s", input).isTrue();
        assertThat(intent.commandWaiting() || intent.stopBeingJudged() || intent.musicJustAsked()).as(input)
            .isFalse();
        assertThat(seen.shown()).as(input).isNotIn(Shown.NO_ANSWER, Shown.UNREADABLE, Shown.OTHER);
        assertThat(seen.doing()).as(input).isNotEqualTo(Doing.PAUSED);
        assertThat(seen.doing() == Doing.PLAYING && seen.shown() == Shown.OWED_RELAY && heard.audioSent()).as(input)
            .isFalse();
        assertThat(now - owed.due()).as(input).isNotNegative();
        assertThat(now - owed.madeAt()).as(input).isLessThan(Restore.OWED_FOR);
        assertThat(owed.tries()).as(input).isLessThan(Restore.TRIES);
    }

    private static List<Intent> intents() {
        List<Intent> all = new ArrayList<>();
        for (Last last : Last.values()) {
            for (int bits = 0; bits < 64; bits++) {
                all.add(new Intent(last, (bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0,
                    (bits & 16) != 0, (bits & 32) != 0));
            }
        }
        return all;
    }

    private static List<Owed> debts() {
        List<Owed> all = new ArrayList<>();
        for (Cause cause : Cause.values()) {
            for (Loaded loaded : Loaded.values()) {
                for (Sureness answer : Sureness.values()) {
                    all.add(owed(cause, loaded, answer, 0));
                    all.add(owed(cause, loaded, answer, Restore.TRIES));
                }
            }
        }
        return all;
    }

    private static List<Observation> observations() {
        List<Observation> all = new ArrayList<>();
        for (Shown shown : Shown.values()) {
            for (Doing doing : Doing.values()) {
                for (int bits = 0; bits < 4; bits++) {
                    all.add(new Observation(shown, doing, (bits & 1) != 0, (bits & 2) != 0));
                }
            }
        }
        return all;
    }

    private static List<Evidence> evidence() {
        List<Evidence> all = new ArrayList<>();
        for (Ended ending : Ended.values()) {
            for (int bits = 0; bits < 8; bits++) {
                all.add(new Evidence((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, ending));
            }
        }
        return all;
    }
}
