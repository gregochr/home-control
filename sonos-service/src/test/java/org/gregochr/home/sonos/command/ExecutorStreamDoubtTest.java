package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** A stream that was sent and did not answer Ok may be loaded, so nobody can say it has no title (ADR-0045). */
class ExecutorStreamDoubtTest {

    /** A stream play that was sent and did not answer Ok may have loaded it: nobody can say it has no title. */
    @ParameterizedTest
    @MethodSource("unanswered")
    void aStreamSentAndNotAnsweredOkHasNoKnownTitle(CallResult.Failure<Void> failure) throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.failNext(Step.PLAY, 1, failure);

            assertThat(rig.run(1, radio("one"))).isInstanceOf(Outcome.Failed.class);
            rig.sonos.report(2, playing("x-test:elsewhere"));
            rig.sonos.report(1, playing(radio("one").stream().uri()));

            assertThat(reported(rig, 1).unknown().names()).contains("streamTitle");
            assertThat(reported(rig, 1).streamTitle()).isNull();
        }
    }

    private static Stream<CallResult.Failure<Void>> unanswered() {
        return Stream.of(new CallResult.TimedOut<>(Step.PLAY), new CallResult.TimedOut<>(Step.SET_URI),
            new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.SET_URI));
    }

    @Test
    void anEventInTheMiddleOfAStreamPlayNeverSaysItHasNoTitle() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, playing("x-test:before"));
            AtomicReference<RoomState> between = new AtomicReference<>();
            rig.sonos.onCall(call -> {
                if (call.startsWith("playStream(")) {
                    rig.sonos.report(1, playing(radio("one").stream().uri()));
                    between.set(reported(rig, 1));
                }
            });

            assertThat(rig.run(1, radio("one"))).isEqualTo(new Outcome.Succeeded(false, null));

            assertThat(between.get().unknown().names()).contains("streamTitle");
            assertThat(reported(rig, 1).streamTitle()).isEqualTo("one");
            assertThat(reported(rig, 1).unknown().names()).doesNotContain("streamTitle");
        }
    }

    /** Heard with it and then with something else, it has been replaced: its next start is one this run sees. */
    @Test
    void theDoubtOfAStreamEndsOnceThePlayerHasBeenHeardToLeaveIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            rig.run(1, radio("one"));
            rig.sonos.report(1, playing(radio("one").stream().uri()));

            rig.sonos.report(1, playing("x-test:other"));
            rig.sonos.report(1, playing(radio("one").stream().uri()));

            assertThat(reported(rig, 1).unknown().names()).doesNotContain("streamTitle");
        }
    }

    /** A later play that is not taken leaves the earlier stream where it is. */
    @Test
    void aLaterStreamThatIsRefusedLeavesTheEarlierOnesDoubt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            rig.run(1, radio("one"));
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.SET_URI));
            rig.run(1, radio("two"));

            rig.sonos.report(1, playing(radio("one").stream().uri()));

            assertThat(reported(rig, 1).unknown().names()).contains("streamTitle");
        }
    }

    /** Sent again while loaded: the doubt is said at once, and it ends when the player is heard to leave it. */
    @Test
    void aStreamAlreadyLoadedAndSentAgainIsInDoubtAtOnceUntilThePlayerLeavesIt() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            String uri = radio("one").stream().uri();
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.report(1, playing(uri));
            assertThat(reported(rig, 1).unknown().names()).doesNotContain("streamTitle");
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));

            rig.run(1, radio("one"));
            assertThat(reported(rig, 1).unknown().names()).contains("streamTitle");

            rig.sonos.report(1, playing("x-test:other"));
            rig.sonos.report(1, playing(uri));
            assertThat(reported(rig, 1).unknown().names()).doesNotContain("streamTitle");
        }
    }

    @Test
    void aLaterPlayThatAnswersOkEndsTheDoubtOfWhatWasSentBefore() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.report(1, playing("x-test:before"));
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
            rig.run(1, radio("one"));

            assertThat(rig.run(1, radio("two"))).isEqualTo(new Outcome.Succeeded(false, null));
            rig.sonos.report(1, playing(radio("one").stream().uri()));

            assertThat(reported(rig, 1).unknown().names()).doesNotContain("streamTitle");
        }
    }

    private static PlayerReport playing(String uri) {
        return new PlayerReport(null, uri, SourceKind.RADIO, null, null, null, TrackState.ABSENT, null, null, null);
    }

    private static RoomState reported(SonosRig rig, int number) {
        return (RoomState) rig.store.get(rig.room(number)).reported();
    }

    private static StreamSpec radio(String title) {
        return new StreamSpec(StreamUrls.target("http://h.example.com/" + title, title), null, null);
    }
}
