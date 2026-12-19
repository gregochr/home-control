package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.SonosSettings;

/**
 * The whole command side with fake speakers and manual time: the fake, the locks, the assembler, the executor and the
 * platform's real queues, whose workers run on virtual threads. A test runs one command straight through the
 * executor with {@link #run}, or enqueues through {@link SonosCommands} and waits for the outcome, which is a future
 * and never a sleep.
 */
public final class SonosRig implements AutoCloseable {

    /** The client every command comes from. */
    public static final String CLIENT = "rig";

    public final FakeSonos sonos = new FakeSonos();
    public final ManualClock clock;
    /** The one ticker every deadline of the rig is measured on, and the clock it belongs to. */
    public final RigTime time;
    public final ManualScheduler scheduler;
    public final StateStore store;
    public final HouseholdLocks locks = new HouseholdLocks();
    public final RoomStates states;
    public final SonosExecutor executor;
    public final CommandQueues queues;
    /** The ramp runner of a rig made by {@link #ramping}, else null. */
    public RampRunner ramps;
    public final SonosCommands commands;
    public final SonosSettings settings;
    /** Watches every command a queue worker finishes, and can park one before it takes a lock. */
    public final CheckedExecutor checks;
    private final RigWiring wiring = new RigWiring();

    private SonosRig(SonosSettings settings, boolean working, Duration relativeLockWait) {
        this(settings, working, relativeLockWait, new ManualClock());
    }

    private SonosRig(SonosSettings settings, boolean working, Duration relativeLockWait, ManualClock clock) {
        this(settings, working, relativeLockWait, clock, RigTime.following(clock));
    }

    private SonosRig(SonosSettings settings, boolean working, Duration relativeLockWait, ManualClock clock,
                     RigTime time) {
        this(settings, working, relativeLockWait, clock, time, 0);
    }

    private SonosRig(SonosSettings settings, boolean working, Duration relativeLockWait, ManualClock clock,
                     RigTime time, int maxRamps) {
        this.clock = clock;
        this.time = time;
        this.scheduler = new ManualScheduler(clock);
        this.store = new StateStore(SonosKinds.SERVICE, clock, time.ticker(), scheduler, UUID.randomUUID());
        this.settings = settings;
        this.states = new RoomStates(sonos, wiring.sink(), settings, locks.stateLock());
        this.executor = wiring.executor(sonos, states, locks, clock, relativeLockWait, maxRamps);
        this.checks = new CheckedExecutor(executor, locks);
        var deps = RigQueues.dependencies(store, clock, time.ticker(), scheduler, checks);
        wiring.remember(deps);
        this.queues = new CommandQueues(deps);
        wiring.bind(queues);
        this.commands = wiring.commands(states, sonos, queues, settings, clock);
        sonos.addListener(states);
        if (working) {
            queues.start();
        }
        states.start();
    }

    /** For {@link RigTime#stepping}: a rig on the given clock and time, the numbered players each alone. */
    static SonosRig withTime(ManualClock clock, RigTime time, int... players) {
        SonosRig rig = new SonosRig(TestSettings.defaults(), true, Duration.ofSeconds(5), clock, time);
        rig.sonos.publish(Topologies.of(1, players));
        return rig;
    }

    /**
     * A rig whose queues run ramps, the numbered players in one group, the first coordinating. Time is manual: a test
     * moves the clock with {@code scheduler.advance}, which wakes the ramp runner.
     */
    public static SonosRig ramping(int... players) {
        return ramping(TestSettings.defaults(), players);
    }

    /** As {@link #ramping(int...)}, with the given settings. */
    public static SonosRig ramping(SonosSettings settings, int... players) {
        SonosRig rig = new SonosRig(settings, false, Duration.ofSeconds(5));
        rig.sonos.publish(Topologies.grouped(1, players));
        rig.ramps = rig.wiring.keep(RigRamps.of(rig.queues, rig.wiring.dependencies(), rig.states, rig.time.ticker()))
            .runner();
        rig.queues.start();
        return rig;
    }

    /**
     * A rig whose queues run ramps, the numbered players each alone in its own group, and a service that allows
     * {@code maxActive} ramps at once. The ramp runner's mark life is the default's.
     */
    public static SonosRig rampingApart(int maxActive, int... players) {
        ManualClock manual = new ManualClock();
        SonosRig rig = new SonosRig(TestSettings.defaults(), false, Duration.ofSeconds(5), manual,
            RigTime.following(manual), maxActive);
        rig.sonos.publish(Topologies.of(1, players));
        rig.ramps = rig.wiring.keep(RigRamps.of(rig.queues, rig.wiring.dependencies(), rig.states, rig.time.ticker()))
            .runner();
        rig.queues.start();
        return rig;
    }

    /**
     * As {@link #rampingApart}, with the numbered players in one group, the first coordinating.
     */
    public static SonosRig rampingGrouped(int maxActive, int... players) {
        ManualClock manual = new ManualClock();
        SonosRig rig = new SonosRig(TestSettings.defaults(), false, Duration.ofSeconds(5), manual,
            RigTime.following(manual), maxActive);
        rig.sonos.publish(Topologies.grouped(1, players));
        rig.ramps = rig.wiring.keep(RigRamps.of(rig.queues, rig.wiring.dependencies(), rig.states, rig.time.ticker()))
            .runner();
        rig.queues.start();
        return rig;
    }

    /** A rig with the default settings and no topology yet. */
    public static SonosRig empty() {
        return new SonosRig(TestSettings.defaults(), true, Duration.ofSeconds(5));
    }

    /** A rig with the given settings and no topology yet. */
    public static SonosRig empty(SonosSettings settings) {
        return new SonosRig(settings, true, Duration.ofSeconds(5));
    }

    /** A rig whose queues have no workers, so every command stays queued and can be looked at. */
    public static SonosRig planning(int... players) {
        SonosRig rig = new SonosRig(TestSettings.defaults(), false, Duration.ofSeconds(5));
        rig.sonos.publish(Topologies.of(1, players));
        return rig;
    }

    /** A rig with no workers and the given settings, the numbered players each alone. */
    public static SonosRig planning(SonosSettings settings, int... players) {
        SonosRig rig = new SonosRig(settings, false, Duration.ofSeconds(5));
        rig.sonos.publish(Topologies.of(1, players));
        return rig;
    }

    /** What a queued command's status says, or null while it is not final. */
    public Outcome outcomeOf(CommandId id) {
        return queues.status(id).orElseThrow().outcome();
    }

    /** A rig whose relative commands wait at most {@code relativeLockWait} for locks, the players in one group. */
    public static SonosRig grouped(Duration relativeLockWait, int... players) {
        SonosRig rig = new SonosRig(TestSettings.defaults(), true, relativeLockWait);
        rig.sonos.publish(Topologies.grouped(1, players));
        return rig;
    }

    /** A rig with the default settings and the numbered players, each alone in its group. */
    public static SonosRig of(int... players) {
        SonosRig rig = empty();
        rig.sonos.publish(Topologies.of(1, players));
        return rig;
    }

    /** A rig with the default settings and the numbered players in one group, the first coordinating. */
    public static SonosRig grouped(int... players) {
        SonosRig rig = empty();
        rig.sonos.publish(Topologies.grouped(1, players));
        return rig;
    }

    /** A rig with the given settings and the numbered players, each alone. */
    public static SonosRig of(SonosSettings settings, int... players) {
        SonosRig rig = empty(settings);
        rig.sonos.publish(Topologies.of(1, players));
        return rig;
    }

    /** A rig with the given settings and the numbered players in one group. */
    public static SonosRig grouped(SonosSettings settings, int... players) {
        SonosRig rig = empty(settings);
        rig.sonos.publish(Topologies.grouped(1, players));
        return rig;
    }

    /** How many times a favourites refresh was asked for. */
    public int refreshCount() {
        return wiring.refreshCount();
    }

    /** Runs an action on the publishing thread for every state report, so a test can see what that thread holds. */
    public void onReport(Runnable action) {
        wiring.onReport(action);
    }

    /** The resource of a numbered player's room. */
    public ResourceId room(int number) {
        return SonosKinds.room(states.catalogue().roomOf(FakeIds.player(number)).orElseThrow().key());
    }

    /** Runs a command through the executor on the calling thread, with a 30 s deadline on manual time. */
    public Outcome.Executed run(int number, CommandSpec spec) throws InterruptedException {
        return runAt(number, spec, clock.instant());
    }

    /** Runs a command that was accepted at {@code enqueuedAt}. */
    public Outcome.Executed runAt(int number, CommandSpec spec, Instant enqueuedAt) throws InterruptedException {
        return RigQueues.run(this, room(number), spec, enqueuedAt, Duration.ofSeconds(30));
    }

    /** Runs a command through the executor on the calling thread, with the given run time. */
    public Outcome.Executed runUntil(int number, CommandSpec spec, Duration runTime) throws InterruptedException {
        return RigQueues.run(this, room(number), spec, clock.instant(), runTime);
    }

    /** How many reports the ramp watch has judged: a test that sends a report waits on it, not on the clock. */
    public int judged() {
        return wiring.judged();
    }

    /** Queues a command on a numbered player's room through the real queues and waits for its outcome. */
    public Outcome runQueued(int number, CommandSpec spec) throws Exception {
        return await(queues.enqueue(room(number), spec, CLIENT)).outcome();
    }

    /** For a rig whose queues have no workers: queues the command so the platform knows it, then runs it here. */
    public Outcome.Executed runEnqueued(int number, CommandSpec spec) throws InterruptedException {
        return RigQueues.runEnqueued(this, number, spec);
    }

    /** Queues a group volume on a numbered player's room through the real queues and waits for its outcome. */
    public Outcome groupVolume(int number, int volume) throws Exception {
        return RigQueues.groupVolume(this, number, volume);
    }

    /** Waits for a queued command to be final. */
    public CommandStatus await(CommandId id) throws Exception {
        return RigQueues.await(queues, id);
    }

    @Override
    public void close() {
        queues.shutdown(Duration.ofMillis(200));
    }
}
