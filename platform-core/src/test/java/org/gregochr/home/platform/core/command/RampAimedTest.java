package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** What a point tells its ramp through the ledger before its call is sent. */
class RampAimedTest {

    private RampRig rig;
    private ResourceId lounge;

    @BeforeEach
    void setUp() {
        rig = new RampRig("lounge", "kitchen");
        lounge = QueueHarness.room("lounge");
    }

    @Test
    void theInstalledRampTakesTheAimAtOnce() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));

        rig.h.queues.ledger().pointAimed(lounge, id, 55.0);

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.prevAim()).as("the band's low end").isEqualTo(55.0);
        assertThat(view.aim()).as("and its high end, the level before the ramp").isEqualTo(view.beforeUnits());
    }

    @Test
    void aRampThatIsNotTheInstalledOneIsIgnored() {
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        double before = rig.ramp("lounge").orElseThrow().aim();

        rig.h.queues.ledger().pointAimed(lounge, new CommandId(UUID.randomUUID()), 55.0);

        assertThat(rig.ramp("lounge").orElseThrow().aim()).isEqualTo(before);
    }

    @Test
    void aLedgerThatDoesNotOverrideItDoesNothing() {
        CommandLedger plain = Mockito.mock(CommandLedger.class, Mockito.CALLS_REAL_METHODS);

        CommandId ramp = new CommandId(UUID.randomUUID());

        plain.pointAimed(lounge, ramp, 1.0);

        Mockito.verify(plain).pointAimed(lounge, ramp, 1.0);
        Mockito.verifyNoMoreInteractions(plain);
    }

    @Test
    void aCallThatWasCertainlyNotAppliedTakesItsAimBackOutOfTheBand() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.h.queues.ledger().pointAimed(lounge, id, 55.0);

        rig.h.queues.ledger().pointRefused(lounge, id);

        RampView view = rig.ramp("lounge").orElseThrow();
        assertThat(view.prevAim()).as("back to the level before the ramp").isEqualTo(view.beforeUnits());
        assertThat(view.aim()).isEqualTo(view.beforeUnits());
    }

    @Test
    void aRefusalOfARampThatIsNotTheInstalledOneIsIgnored() {
        CommandId id = rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        rig.h.queues.ledger().pointAimed(lounge, id, 55.0);

        rig.h.queues.ledger().pointRefused(lounge, new CommandId(UUID.randomUUID()));

        assertThat(rig.ramp("lounge").orElseThrow().prevAim()).isEqualTo(55.0);
    }

    @Test
    void aLedgerThatDoesNotOverrideRefusalDoesNothing() {
        CommandLedger plain = Mockito.mock(CommandLedger.class, Mockito.CALLS_REAL_METHODS);
        CommandId ramp = new CommandId(UUID.randomUUID());

        plain.pointRefused(lounge, ramp);

        Mockito.verify(plain).pointRefused(lounge, ramp);
        Mockito.verifyNoMoreInteractions(plain);
    }

    @Test
    void aLedgerThatQueuesNothingAcceptsOnlyTheRampItHasInstalled() {
        CommandLedger plain = Mockito.mock(CommandLedger.class, Mockito.CALLS_REAL_METHODS);
        rig.install("lounge", rig.spec("dusk", RampRig.plan(RampRig.GLIDING, 80, 20, 60_000)));
        Mockito.doReturn(rig.ramp("lounge")).when(plain).ramp(lounge);

        assertThat(plain.rampAccepted(lounge)).isTrue();
        Mockito.doReturn(Optional.empty()).when(plain).ramp(lounge);
        assertThat(plain.rampAccepted(lounge)).isFalse();
    }
}
