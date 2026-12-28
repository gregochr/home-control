package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.QUEUE;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.after;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.moved;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.owed;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.ramp;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.report;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reports;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.reportsAndTicks;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A pause through our own API is never undone, at any moment of a recovery (docs/STEP-11.md 3.5). */
class RelayPauseRulesTest {

    /** The stages of a recovery at which someone pauses the room, in the order they come. */
    @ParameterizedTest
    @ValueSource(strings = {"before the check is due", "with the check due", "while the way back is sent",
        "between two tries of a debt", "on another room of the group", "a fade that ends in a pause",
        "while its command waits"})
    void aPauseFromTheDeckIsNeverUndone(String stage) throws Exception {
        boolean debt = stage.startsWith("between");
        boolean grouped = stage.startsWith("on another");
        try (RelayRig relay = debt ? owed(false) : moved(!stage.equals("while its command waits"), grouped)) {
            int pressed = grouped ? 2 : 1;
            Runnable pause = () -> relay.commands.transport(key(relay, pressed), TransportSpec.Action.PAUSE, "test");
            AtomicBoolean done = new AtomicBoolean();
            if ("while the way back is sent".equals(stage)) {
                relay.rig.sonos.onCall(call -> {
                    if (call.startsWith("load(1,own") && done.compareAndSet(false, true)) {
                        pause.run();
                    }
                });
                reports(relay, TransportState.STOPPED);
                after(relay, 5);
                assertThat(done).isTrue();
            } else if ("with the check due".equals(stage)) {
                reports(relay, TransportState.STOPPED);
                relay.advance(Duration.ofSeconds(5));
                pause.run();
            } else if ("a fade that ends in a pause".equals(stage)) {
                ramp(relay, 1, true);
                relay.settle();
                // It counts once it has ended and its own pause has gone out.
                relay.advance(Duration.ofSeconds(2));
                relay.settle();
                reports(relay, TransportState.STOPPED);
            } else {
                pause.run();
                reports(relay, TransportState.STOPPED);
            }
            relay.settle();
            relay.rig.sonos.clearCalls();

            // Stopped reports only: a PAUSED one would close everything by itself.
            for (int report = 0; report < 3; report++) {
                reports(relay, TransportState.STOPPED);
                after(relay, 60);
            }
            after(relay, 600);

            assertThat(relay.loads()).noneMatch(load -> load.endsWith(",play)"));
        }
    }

    @Test
    void aPauseAfterTheHeirTookOverIsNeverUndone() throws Exception {
        try (RelayRig relay = owed(true)) {
            String held = relay.rig.sonos.mediaNow(1);
            relay.rig.sonos.publish(Topologies.groups(60, new int[] {2}, new int[] {1}));
            relay.rig.sonos.loadedOf(2, held, null);
            relay.rig.sonos.transportOf(2, TransportState.STOPPED);
            relay.shows(1, TransportState.STOPPED, QUEUE);
            report(relay, 2, TransportState.STOPPED, held);
            relay.supervisor.tick();
            relay.commands.transport(key(relay, 2), TransportSpec.Action.PAUSE, "test");
            relay.settle();
            relay.rig.sonos.clearCalls();

            reportsAndTicks(relay, 2);

            assertThat(relay.loads()).noneMatch(load -> load.endsWith(",play)"));
        }
    }
}
