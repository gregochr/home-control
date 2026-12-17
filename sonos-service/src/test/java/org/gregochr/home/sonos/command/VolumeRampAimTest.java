package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * What a volume ramp tells the platform about the call it is sending (docs/STEP-9.md 2.4, and the step 9c lessons): the
 * aim is in the watch's band from the moment the call is sent, a report equal to it is the ramp's own, and a call the
 * speaker may have applied keeps its aim there until a call lands, while one it certainly did not apply takes it back.
 */
class VolumeRampAimTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    private SonosRig rig;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        rig.sonos.volumeOf(1, 40);
        rig.sonos.volumeOf(2, 40);
        rig.sonos.report(1, Bodies.volume(40));
        rig.sonos.report(2, Bodies.volume(40));
        String lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        rig.commands.ramp(lounge, Bodies.json(LINEAR), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> view().isPresent());
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private java.util.Optional<RampView> view() {
        return rig.queues.ledger().ramp(rig.room(1));
    }

    private RampView ramp() {
        return view().orElseThrow();
    }

    @Test
    void theAimOfACallIsInTheBandWhileTheCallIsStillBeingSentAndAReportOfItIsTheRampsOwn() throws Exception {
        RampPump.advance(rig, 1, 2);
        assertThat(ramp().observed()).as("no report has been judged yet").isFalse();
        Gate gate = rig.sonos.hold(Step.SET_VOLUME, 1);
        rig.scheduler.advance(Duration.ofSeconds(2));
        gate.awaitEntered();

        assertThat(ramp().prevAim()).as("the band's low end is the aim of the call being sent").isEqualTo(36.0);
        assertThat(ramp().aim()).as("and its high end the level before the ramp").isEqualTo(40.0);
        rig.sonos.report(1, Bodies.volume(36));

        gate.release();
        RampPump.settle(rig, 1);
        assertThat(ramp().observed()).as("the report was the ramp's own").isTrue();
        assertThat(ramp().plan().fromUnits()).as("and was not taken for a change from outside").isEqualTo(40.0);
    }

    @Test
    void aReportEqualToTheNewAimOfALaterCallIsObservedTooAndNotAnExternalChange() {
        RampPump.advance(rig, 1, 2);
        assertThat(ramp().aim()).isEqualTo(38.0);

        RampPump.advance(rig, 1, 2);
        rig.sonos.report(1, Bodies.volume(36));

        assertThat(ramp().plan().fromUnits()).as("no rebase").isEqualTo(40.0);
        assertThat(ramp().observed()).isTrue();
    }

    @Test
    void aCallThatTimedOutMayHaveBeenAppliedSoItsAimStaysInTheBandAcrossRetries() {
        rig.sonos.failAlways(Step.SET_VOLUME, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

        RampPump.advance(rig, 1, 2);
        assertThat(ramp().prevAim()).isEqualTo(38.0);
        RampPump.advance(rig, 1, 2);

        assertThat(ramp().prevAim()).as("the band is anchored on the level before and reaches every aim sent")
            .isEqualTo(36.0);
        assertThat(ramp().aim()).isEqualTo(40.0);
        rig.sonos.report(1, Bodies.volume(38));
        assertThat(ramp().plan().fromUnits()).as("a report of a call that may have landed is not external")
            .isEqualTo(40.0);
    }

    @Test
    void aCallThatLandsEndsTheDoubtAboutTheEarlierOnes() {
        rig.sonos.failAlways(Step.SET_VOLUME, new CallResult.TimedOut<>(Step.SET_VOLUME, true));
        RampPump.advance(rig, 1, 2);
        rig.sonos.healAll();

        RampPump.advance(rig, 1, 2);

        assertThat(ramp().aim()).isEqualTo(36.0);
        assertThat(ramp().prevAim()).as("the doubt is over: the last two aims that landed").isEqualTo(40.0);
    }

    @ParameterizedTest
    @MethodSource("failures")
    void aFailedCallKeepsItsAimInTheBandOnlyIfTheSpeakerMayHaveApplied(CallResult.Failure<Void> failure,
                                                                        boolean mayHaveApplied) {
        rig.sonos.failAlways(Step.SET_VOLUME, failure);

        RampPump.advance(rig, 1, 2);

        assertThat(ramp().prevAim()).isEqualTo(mayHaveApplied ? 38.0 : 40.0);
        assertThat(ramp().aim()).isEqualTo(40.0);
    }

    static Stream<Arguments> failures() {
        return Stream.of(
            Arguments.of(new CallResult.Refused<Void>(Refusal.INVALID_ARGS, 402, Step.SET_VOLUME), false),
            Arguments.of(new CallResult.ApiDisabled<Void>(Step.SET_VOLUME), false),
            Arguments.of(new CallResult.Unreachable<Void>(Reason.CONNECT_REFUSED, Step.SET_VOLUME), false),
            Arguments.of(new CallResult.Unreachable<Void>(Reason.NO_ROUTE, Step.SET_VOLUME), false),
            Arguments.of(new CallResult.Unreachable<Void>(Reason.RESET, Step.SET_VOLUME), true),
            Arguments.of(new CallResult.TimedOut<Void>(Step.SET_VOLUME, true), true),
            Arguments.of(new CallResult.TimedOut<Void>(Step.SET_VOLUME, false), true),
            Arguments.of(new CallResult.BadAnswer<Void>(Step.SET_VOLUME,
                org.gregochr.home.sonos.device.BadReason.CONNECTION_RESET), true),
            Arguments.of(new CallResult.BadAnswer<Void>(Step.SET_VOLUME,
                org.gregochr.home.sonos.device.BadReason.UNPARSEABLE), true));
    }

    @Test
    void aPointWhereOneRoomWasRefusedAndAnotherMayHaveBeenWrittenKeepsItsAim() {
        rig.sonos.failAlways(Step.SET_VOLUME, 1, new CallResult.Refused<>(Refusal.INVALID_ARGS, 402,
            Step.SET_VOLUME));
        rig.sonos.failAlways(Step.SET_VOLUME, 2, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

        RampPump.advance(rig, 1, 2);

        assertThat(ramp().prevAim()).as("a call to the other room may have been applied").isEqualTo(38.0);
    }
}
