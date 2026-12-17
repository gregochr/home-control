package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The last check of a ramp's pause, and the check a command's member makes, judged on their own. */
class RampOverridesTest {

    private static final String SLEEP = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""";
    private static final long MARK_LIFE = SonosRampSettings.DEFAULT.markLifeNanos();

    private SonosRig rig;
    private RampView view;
    private BooleanSupplier check;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        String lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        rig.commands.ramp(lounge, Bodies.json(SLEEP), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(rig.room(1)).isPresent());
        view = rig.queues.ledger().ramp(rig.room(1)).orElseThrow();
        check = RampOverrides.of(HookedLedger.runFor(rig, rig.queues.ledger()), view, MARK_LIFE);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void noMemberWrittenSinceTheBaseIsNoOverride() {
        assertThat(check.getAsBoolean()).isFalse();
    }

    @Test
    void aMemberWrittenSinceTheBaseIsAnOverride() {
        rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, Long.MAX_VALUE / 2);

        assertThat(check.getAsBoolean()).isTrue();
    }

    @Test
    void aMemberWrittenByANudgeThatMarkedItsRebaseIsLeftToTheNudge() {
        rig.queues.ledger().markRebase(rig.room(1), view.id(), rig.room(2), new CommandId(UUID.randomUUID()));
        rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, Long.MAX_VALUE / 2);

        assertThat(check.getAsBoolean()).isFalse();
    }

    @Test
    void aRampThatIsNoLongerInstalledIsJudgedByTheViewTheEndTook() {
        rig.queues.ledger().cancelInstalledRamp(rig.room(1), view.id(), CancelReason.OVERRIDDEN, null,
            OptionalLong.empty());
        assertThat(rig.queues.ledger().ramp(rig.room(1))).isEmpty();
        rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, Long.MAX_VALUE / 2);

        assertThat(check.getAsBoolean()).isTrue();
    }

    @Test
    void aCommandsMemberIsStaleOnlyWhenAKnownCommandHasBeenOvertaken() {
        Catalogue.RoomEntry room = rig.states.catalogue().roomOf(FakeIds.player(2)).orElseThrow();
        GroupTarget keyed = GroupTarget.keyed(room);
        GroupTarget keyless = new GroupTarget(room.player(), null, "no-key", 50);
        rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, 5L);

        assertThat(stale(HookedLedger.of(rig.queues.ledger(), "sequenceOf", () -> { }, OptionalLong.of(4)), keyed))
            .as("a command accepted before the write is overtaken").isTrue();
        assertThat(stale(HookedLedger.of(rig.queues.ledger(), "sequenceOf", () -> { }, OptionalLong.of(5)), keyed))
            .as("the write is not newer than its own sequence").isFalse();
        assertThat(stale(rig.queues.ledger(), keyed)).as("a command the queues do not know is never stale").isFalse();
        assertThat(stale(HookedLedger.of(rig.queues.ledger(), "sequenceOf", () -> { }, OptionalLong.of(4)), keyless))
            .as("a member with no key has no ledger entry").isFalse();
    }

    private boolean stale(CommandLedger ledger, GroupTarget target) {
        MemberWrite.Member member = MemberWrite.ofCommand(HookedLedger.runFor(rig, ledger), target, 30);
        member.prepare();
        return member.stale();
    }
}
