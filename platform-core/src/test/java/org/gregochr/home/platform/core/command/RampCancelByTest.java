package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.OptionalLong;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.CancelReason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A cancel of the installed ramp can name the command that made it; a refusal of a ramp that is gone is ignored. */
class RampCancelByTest {

    private RampRig rig;
    private ResourceId lounge;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
    }

    @Test
    void theCancelledOutcomeNamesTheNewerCommandThatCancelledTheRamp() {
        CommandId ramp = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        CommandId by = new CommandId(UUID.randomUUID());

        rig.h.queues.ledger().cancelInstalledRamp(lounge, ramp, CancelReason.OVERRIDDEN, by,
            OptionalLong.of(sequenceOf(ramp) + 1));

        assertThat(rig.h.outcome(ramp)).isEqualTo(new Outcome.Cancelled(CancelReason.OVERRIDDEN, by));
    }

    @Test
    void anOlderCommandThatRunsAfterTheRampStartedNeitherCancelsItNorNamesItself() {
        CommandId ramp = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        CommandId by = new CommandId(UUID.randomUUID());

        rig.h.queues.ledger().cancelInstalledRamp(lounge, ramp, CancelReason.OVERRIDDEN, by,
            OptionalLong.of(sequenceOf(ramp)));
        rig.h.queues.ledger().cancelInstalledRamp(lounge, ramp, CancelReason.OVERRIDDEN, by,
            OptionalLong.of(sequenceOf(ramp) - 1));

        assertThat(rig.ramp("lounge")).as("the newer ramp stays installed").isPresent();
        assertThat(rig.h.outcome(ramp)).isNull();
    }

    @Test
    void aCancelThatNoCommandMadeLeavesByNullAndIsNotOrdered() {
        CommandId ramp = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));

        rig.h.queues.ledger().cancelInstalledRamp(lounge, ramp, CancelReason.EXTERNAL_CHANGE, null,
            OptionalLong.empty());

        assertThat(rig.h.outcome(ramp)).isEqualTo(new Outcome.Cancelled(CancelReason.EXTERNAL_CHANGE, null));
    }

    @Test
    void aCancelNamingARampThatIsNotTheInstalledOneChangesNothing() {
        CommandId ramp = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));

        rig.h.queues.ledger().cancelInstalledRamp(lounge, new CommandId(UUID.randomUUID()), CancelReason.OVERRIDDEN,
            new CommandId(UUID.randomUUID()), OptionalLong.empty());

        assertThat(rig.ramp("lounge")).isPresent();
        assertThat(rig.h.outcome(ramp)).isNull();
    }

    @Test
    void anOlderCommandsSweepOfARampLeavesTheNewerRampAndItsHoldsAlone() {
        CommandId ramp = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));

        rig.h.queues.ledger().cancelRamp(lounge, CancelReason.OVERRIDDEN, new CommandId(UUID.randomUUID()),
            OptionalLong.of(sequenceOf(ramp)));

        assertThat(rig.ramp("lounge")).isPresent();
        assertThat(rig.h.outcome(ramp)).isNull();
    }

    private long sequenceOf(CommandId command) {
        return rig.h.queues.ledger().sequenceOf(command).orElseThrow();
    }

    @Test
    void aRefusalWhenNoRampIsInstalledChangesNothing() {
        rig.h.queues.ledger().pointRefused(lounge, new CommandId(UUID.randomUUID()));

        assertThat(rig.ramp("lounge")).isEmpty();
    }
}
