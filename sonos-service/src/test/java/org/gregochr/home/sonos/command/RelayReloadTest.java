package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The reload's own checks, each made with the coordinator's lock held (docs/STEP-11.md 3.3). */
class RelayReloadTest {

    private static final String RELAY = "x-rincon-mp3radio://127.0.0.1:8791/radio/";

    private final List<ReloadSpec.Result> results = new CopyOnWriteArrayList<>();

    private ReloadSpec spec(RelayRig relay, String targetUri, TransportState from, boolean unchanged) {
        return new ReloadSpec(FakeIds.player(1), new ReloadSpec.Target(RelayRig.id(), RelayRig.ALIAS, targetUri),
            RELAY + RelayRig.id(), Set.of(from), Set.of(from), () -> unchanged, relay.rig.relayHook.windows,
            results::add);
    }

    private void run(RelayRig relay, ReloadSpec spec) throws Exception {
        CommandId id = new QueuedReloads(relay.rig.queues).enqueue(relay.rig.room(1), spec).orElseThrow();
        relay.rig.await(id);
    }

    @ParameterizedTest
    @CsvSource({
        "sent, SENT",
        "otherUri, SKIPPED",
        "otherState, SKIPPED",
        "changed, SKIPPED",
        "otherMedia, SKIPPED",
        "shortcut, SKIPPED",
        "gone, SKIPPED",
        "notCoordinating, SKIPPED"
    })
    void aReloadSendsOnlyWhenEveryCheckHolds(String what, ReloadSpec.Result expected) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2), false)) {
            relay.playsDirectly(1);
            String uri = RelayRig.URI;
            TransportState from = TransportState.PLAYING;
            boolean unchanged = true;
            switch (what) {
                case "otherUri" -> uri = RelayRig.OTHER_URI;
                case "otherState" -> from = TransportState.PAUSED;
                case "changed" -> unchanged = false;
                case "otherMedia" -> relay.rig.sonos.loadedOf(1, "x-rincon-queue:1", null);
                case "shortcut" -> relay.rig.sonos.favouritesAre(new CallResult.Ok<>(List.of(new Favourite(
                    RelayRig.FAVOURITE, "Radio One", FavouriteType.SHORTCUT, RelayRig.URI, null, null))));
                case "gone" -> relay.rig.sonos.favouritesAre(new CallResult.Ok<>(List.of()));
                case "notCoordinating" -> relay.rig.sonos.publish(Topologies.grouped(2, 2, 1));
                default -> {
                    // Everything holds.
                }
            }

            run(relay, spec(relay, uri, from, unchanged));

            assertThat(results).containsExactly(expected);
            assertThat(relay.loads()).hasSize(expected == ReloadSpec.Result.SENT ? 1 : 0);
        }
    }

    @Test
    void aRegroupBetweenTheReadAndTheSendStopsIt() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2), false)) {
            relay.playsDirectly(1);
            Gate gate = relay.rig.sonos.hold(Step.TRANSPORT_INFO, 1);
            CommandId id = new QueuedReloads(relay.rig.queues)
                .enqueue(relay.rig.room(1), spec(relay, RelayRig.URI, TransportState.PLAYING, true)).orElseThrow();
            gate.awaitEntered();
            relay.rig.sonos.publish(Topologies.grouped(2, 2, 1));
            gate.release();
            relay.rig.await(id);

            assertThat(results).containsExactly(ReloadSpec.Result.SKIPPED);
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aRampOverTheGroupHoldsAReloadToTheRelayBack() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2), false)) {
            relay.playsDirectly(1);
            relay.rig.sonos.volumeOf(2, 40);
            relay.rig.sonos.report(2, Bodies.volume(40));
            String key = relay.rig.room(2).path().substring("rooms/".length());
            relay.commands.ramp(key, Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":40,"to":20,"durationMs":5000}"""), "test");
            Eventually.await("the ramp", () -> relay.rig.queues.ledger().ramp(relay.rig.room(2)).isPresent());

            run(relay, spec(relay, RelayRig.URI, TransportState.PLAYING, true));

            assertThat(results).containsExactly(ReloadSpec.Result.RAMP);
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aRefusedQueueGivesNoCommand() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.rig.queues.shutdown(Duration.ofMillis(100));

            assertThat(new QueuedReloads(relay.rig.queues)
                .enqueue(relay.rig.room(1), spec(relay, RelayRig.URI, TransportState.PLAYING, true))).isEmpty();
        }
    }

    @Test
    void aReloadThatOutlastsThePatienceIsLeftRunning() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.playsDirectly(1);
            Gate gate = relay.rig.sonos.hold(Step.BROWSE, 1);
            QueuedReloads reloads = new QueuedReloads(relay.rig.queues);
            CommandId id = reloads
                .enqueue(relay.rig.room(1), spec(relay, RelayRig.URI, TransportState.PLAYING, true)).orElseThrow();
            gate.awaitEntered();

            reloads.await(id, Duration.ofMillis(20));

            assertThat(results).isEmpty();
            gate.release();
            relay.rig.await(id);
            assertThat(results).containsExactly(ReloadSpec.Result.SENT);
        }
    }
}
