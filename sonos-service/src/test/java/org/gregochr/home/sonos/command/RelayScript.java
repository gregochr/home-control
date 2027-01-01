package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;

/**
 * The relay's parts around a queue that runs nothing: it keeps each reload asked for, and a test says what became of
 * it, so that what the relay decides can be stated on its own and at once.
 */
final class RelayScript implements ReloadQueue, AutoCloseable {

    final RelayRig relay;
    final List<ReloadSpec> sent = new ArrayList<>();
    final Set<PlayerId> rampAsked = new HashSet<>();
    /** What happens to a reload as soon as it is queued. */
    Consumer<ReloadSpec> then = spec -> { };
    boolean accepts = true;
    boolean ramp;
    final RelayReloads reloads;
    final RelayFallbacks fallbacks;
    final RelayHandBack handBack;
    final RelayLearning learning;

    RelayScript(int... players) {
        relay = new RelayRig(SonosRig.of(players));
        reloads = new RelayReloads(this, relay.rig.states, relay.directory, relay.plays,
            relay.rig.relayHook.windows);
        RecoveryGate gate = new RecoveryGate(relay.counts, relay.plays, reloads::unfinished,
            relay.rig.time.ticker());
        fallbacks = new RelayFallbacks(relay.directory, relay.plays, reloads, gate, relay.rig.sonos,
            Runnable::run, relay.rig.time.ticker());
        handBack = new RelayHandBack(reloads, relay.plays, gate, relay.rig.sonos);
        learning = new RelayLearning(relay.directory, relay.plays, reloads, relay.counts, relay.rig.states,
            relay.rig.sonos, Runnable::run, relay.rig.time.ticker());
    }

    /** Every reload queued is at once found to have ended so. */
    void answer(ReloadSpec.Result result) {
        then = spec -> spec.done().accept(result);
    }

    static PlayerId player(int number) {
        return FakeIds.player(number);
    }

    RelayRoom room(int number) {
        return relay.plays.rooms().of(player(number));
    }

    @Override
    public Optional<CommandId> enqueue(ResourceId resource, ReloadSpec spec) {
        if (!accepts) {
            return Optional.empty();
        }
        sent.add(spec);
        then.accept(spec);
        return Optional.of(new CommandId(UUID.randomUUID()));
    }

    @Override
    public boolean unfinished(CommandId command) {
        return false;
    }

    @Override
    public boolean rampCovers(Catalogue catalogue, Collection<PlayerId> players) {
        rampAsked.addAll(players);
        return ramp;
    }

    @Override
    public void close() {
        relay.close();
    }
}
