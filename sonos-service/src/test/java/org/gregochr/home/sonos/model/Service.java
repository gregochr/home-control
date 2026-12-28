package org.gregochr.home.sonos.model;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.QueueSteps;
import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.core.command.ReportedOnlineAvailability;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.sonos.command.CommandCounts;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.command.RampIntake;
import org.gregochr.home.sonos.command.RelayPlays;
import org.gregochr.home.sonos.command.RelaySupervisor;
import org.gregochr.home.sonos.command.ReloadSpec;
import org.gregochr.home.sonos.command.ReloadWindows;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.sonos.config.QueuedReloads;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.room.RoomLookup;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosFamilyProjection;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.TestSettings;

/** One run of the real service over the modelled speakers, with no thread of its own: every step is the world's. */
final class Service {

    final SonosCommands commands;
    final RoomStates states;
    final RoomLookup rooms;
    final CommandQueues queues;
    private final World world;
    private final RelaySupervisor supervisor;
    private final Map<String, ModelStation> stations = new ConcurrentHashMap<>();
    private boolean dead;
    private boolean pumping;
    private boolean ticking;
    /** No queued command runs until then. */
    long stalledUntil;

    Service(Household household, ModelTransport transport, List<Favourite> favourites) {
        this.world = household.world;
        this.stalledUntil = world.now();
        household.listeners.clear();
        HouseholdLocks locks = new HouseholdLocks();
        this.states = new RoomStates(transport, DeviceReports.of(this::queues), TestSettings.defaults(),
            locks.stateLock());
        this.rooms = new RoomLookup(states);
        CommandCounts counts = new CommandCounts(transport, world.ticker);
        RelayDirectory directory = new RelayDirectory(world.ticker, address -> {
            ModelStation made = new ModelStation(world.ticker);
            stations.put(address.url() + "#" + stations.size(), made);
            return made;
        }, () -> Optional.of(InetAddress.getLoopbackAddress()), 8791);
        household.served = uri -> RelayUris.key(uri).flatMap(directory::served)
            .filter(ModelStation.class::isInstance).map(ModelStation.class::cast).orElse(null);
        RelayPlays plays = new RelayPlays(directory, counts, world.ticker);
        SonosExecutor executor = new SonosExecutor(transport, states, locks, () -> { },
            new AdvancingWaiter(world.clock), new SonosExecutor.Timing(Duration.ofSeconds(5), Duration.ofSeconds(2)),
            SonosRampSettings.DEFAULT, plays, counts);
        this.queues = new CommandQueues(dependencies(marking(transport, executor)));
        this.commands = new SonosCommands(rooms, transport, queues, TestSettings.defaults(), () -> { },
            new RampIntake(new RampWindow(world.clock, Duration.ofHours(1), Duration.ofHours(4))), counts);
        this.supervisor = new RelaySupervisor(new RelaySupervisor.Parts(directory, plays, counts,
            new QueuedReloads(queues), transport, states, new ReloadWindows(world.ticker)), this::aside,
            world.ticker);
        transport.addListener(states);
        transport.addListener(supervisor.listener());
        directory.switchOn();
        states.start();
        states.topologyChanged(household.groups.topology());
        states.favouritesLoaded(favourites);
        supervisor.listener().topologyChanged(household.groups.topology());
        household.speakers().forEach(household::report);
        world.in(1_000, this::tick);
    }

    private CommandQueues queues() {
        return queues;
    }

    private QueueDependencies dependencies(CommandExecutor executor) {
        AtomicLong ids = new AtomicLong();
        return new QueueDependencies(
            new StateStore(SonosKinds.SERVICE, world.clock, world.ticker, world.scheduler, new UUID(1, 1)),
            world.clock, world.scheduler, executor, new SonosFamilyProjection(), new ReportedOnlineAvailability(),
            new LivenessRegistry(), Thread.ofVirtual().factory(), () -> new UUID(2, ids.incrementAndGet()),
            world.ticker);
    }

    private static CommandExecutor marking(ModelTransport transport, SonosExecutor executor) {
        return (command, context) -> {
            transport.reloading = ReloadSpec.CLIENT.equals(command.clientId());
            transport.running = command.id();
            try {
                return executor.execute(command, context);
            } finally {
                transport.reloading = false;
            }
        };
    }

    /** The relay's own threads: a read or a wait, a little later, unless the service is gone by then. */
    private void aside(Runnable task) {
        world.in(20 + world.random.nextInt(200), () -> {
            if (!dead) {
                task.run();
            }
        });
    }

    private void tick() {
        if (dead) {
            return;
        }
        world.in(1_000, this::tick);
        if (!ticking) {
            ticking = true;
            try {
                supervisor.tick();
            } finally {
                ticking = false;
            }
        }
    }

    /** Runs every queued command that may run, unless a slow one is holding them up. */
    void pump() {
        if (pumping || dead || stalledUntil - world.now() > 0) {
            return;
        }
        pumping = true;
        try {
            boolean ran = true;
            while (ran) {
                ran = false;
                for (Catalogue.RoomEntry room : states.catalogue().rooms()) {
                    ran |= QueueSteps.runNext(queues, SonosKinds.room(room.key()));
                }
            }
        } finally {
            pumping = false;
        }
    }

    boolean showsPlaying(int number) {
        return rooms.showsPlaying(FakeIds.player(number));
    }

    String roomKey(int number) {
        return states.catalogue().roomOf(FakeIds.player(number)).map(room -> room.key().value())
            .orElse("room_" + number);
    }

    /** The service is shut down as on a deploy: it hands the rooms back, and its queues drain. */
    void shutDown() throws InterruptedException {
        stalledUntil = world.now();
        supervisor.giveBack(Duration.ofSeconds(2));
        pump();
        dead = true;
    }

    /** The service dies where it stands. */
    void crash() {
        dead = true;
    }
}
