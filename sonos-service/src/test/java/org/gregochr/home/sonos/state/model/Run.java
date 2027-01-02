package org.gregochr.home.sonos.state.model;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.device.CallResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.upnp.link.ModelSeams;
import org.gregochr.home.sonos.upnp.link.SonosLink;

/** Plays a script against the real link and room states, and judges every label at every quiet point. */
final class Run {

    // before anything of a seed: see Hashes
    static {
        Hashes.pin();
    }

    /** The first thing found wrong: what kind it is, and what was seen. */
    record Fault(String kind, String detail, int step) {
    }

    /** One run of the service: everything a restart makes anew. */
    static final class Service {
        SonosLink link;
        ModelSeams seams;
        RoomStates states;
        FavouritesCache favourites;
        final RecordingReports reports = new RecordingReports();
    }

    final Loop loop = new Loop();
    final World world;
    Oracle oracle;
    Service service;
    final long seed;
    Random random;
    int depth;
    private boolean running = true;
    private boolean settling;
    Fault fault;
    /** How often each kind of "either" was met, and how many members were judged at all. */
    final Map<String, Long> ambiguous = new TreeMap<>();
    long judged;
    /** The values, without the labels, at each quiet point: for the run against main. */
    final List<String> values = new ArrayList<>();
    /** False for the run against main: nothing happens in the middle of anything, and nothing is judged. */
    final boolean interleaved;
    int step;
    int hubCapacity;
    /** When a full queue last dropped a change. */
    long droppedAt = -1;
    /** The number of the last grouping the listeners have been told. */
    long heardGrouping;
    /** What the service caught and only logged, since this start. */
    Swallowed swallowed;
    final Judge judge;
    private final Steps steps;

    private Run(long seed, boolean interleaved, boolean logging) {
        this.seed = seed;
        this.interleaved = interleaved;
        this.oracle = new Oracle(loop::nanos);
        this.world = new World(loop, oracle, this, seed);
        oracle.answeredTwin = () -> world.answeredTwin;
        oracle.reads.tracked = player -> service.seams.tracks(Wiring.id(player));
        this.judge = new Judge(this);
        this.steps = new Steps(this);
        world.logging = logging;
    }

    static Run play(long seed, List<Script.Step> steps, boolean interleaved, boolean logging) {
        Run run = new Run(seed, interleaved, logging);
        try {
            run.go(steps);
        } catch (RuntimeException | AssertionError e) {
            StringBuilder at = new StringBuilder();
            for (StackTraceElement element : e.getStackTrace()) {
                if (at.length() < 600) {
                    at.append(' ').append(element);
                }
            }
            run.fault = new Fault("CRASH " + e.getClass().getSimpleName(), e + at.toString(), run.step);
        } finally {
            run.stop();
        }
        return run;
    }

    List<String> log() {
        return world.log;
    }

    private void go(List<Script.Step> script) {
        random = new Random(seed);
        if (seed % 17 == 3) {
            // a listener queue small enough to overflow
            hubCapacity = 2 + (int) (seed % 5);
        }
        Wiring.start(this);
        drain();
        deliverAll();
        drain();
        for (step = 0; step < script.size() && fault == null; step++) {
            Script.Step next = script.get(step);
            random = new Random(next.seed());
            world.log("== " + next.kind() + " p" + next.player() + " " + next.value());
            steps.apply(next);
            if (!interleaved) {
                deliverAll();
                drain();
            } else if (next.drain()) {
                if (random.nextInt(4) != 0) {
                    deliverAll();
                }
                drain();
            }
            // "after everything queued has run": with something left to fall among the next step, nothing is judged
            if (loop.ready() == 0) {
                judge.judge(false);
            }
        }
        if (fault == null) {
            settle();
        }
    }

    private void stop() {
        if (service != null) {
            judge.judgeReports();
        }
        swallowed.unwatch();
        running = false;
        loop.kill();
        if (service != null && service.link != null) {
            service.link.stopScheduling();
            service.link.stopListener();
        }
    }

    void restart() {
        service.link.stopScheduling();
        service.link.stopListener();
        loop.kill();
        oracle = null;
        Oracle fresh = new Oracle(loop::nanos);
        fresh.answeredTwin = () -> world.answeredTwin;
        fresh.reads.tracked = player -> service.seams.tracks(Wiring.id(player));
        oracle = fresh;
        world.serviceRun++;
        world.restarted(fresh);
        judge.restarted();
        Wiring.start(this);
    }

    /** A hand-written story's own say at each place a step could fall, in place of the draws. */
    private Consumer<String> story;

    /** One story, in order, by hand: the same service, world and table as the random runs. */
    static Run story(long seed, Consumer<Run> body) {
        return story(seed, where -> { }, body);
    }

    /** As above, with a say from the first exchange on. */
    static Run story(long seed, Consumer<String> fromTheStart,
            Consumer<Run> body) {
        Run run = new Run(seed, true, true);
        run.world.undisturbed = true;
        try {
            run.random = new Random(seed);
            // nothing is drawn: all that happens is what the story does
            run.story = fromTheStart;
            starting = run;
            Wiring.start(run);
            run.drain();
            run.deliverAll();
            run.drain();
            body.accept(run);
        } finally {
            run.stop();
        }
        return run;
    }

    /** The story being started, for a say that is given before there is a run to hand it. */
    static Run starting;

    /** A sweep's time passes, and the labels are judged. */
    void pass(int seconds, boolean bound) {
        elapse(Duration.ofSeconds(seconds), true);
        drain();
        judge.judge(bound);
    }

    void at(Consumer<String> hooked) {
        story = hooked;
    }

    World world() {
        return world;
    }

    ModelSeams seams() {
        return service.seams;
    }

    /** Runs one task or timer at a time, so that a story can look at what is said between them. */
    void oneByOne(int seconds, BooleanSupplier look) {
        long end = loop.nanos() + Duration.ofSeconds(seconds).toNanos();
        while (loop.nanos() < end) {
            if (loop.ready() > 0) {
                loop.run(0);
                if (loop.ready() == 0) {
                    judge.judge(false);
                }
                if (look.getAsBoolean()) {
                    return;
                }
            } else {
                Duration next = loop.untilNext();
                loop.advance(next == null || next.isZero() || next.isNegative() ? Duration.ofMillis(1) : next);
            }
        }
    }

    /** Every report made, in order, by resource. */
    final java.util.List<java.util.Map.Entry<String, Object>> history = new java.util.ArrayList<>();

    /** This service plays a stream on a player, and records it as started only if the play was answered. */
    void play(int player, String stream) {
        play(player, stream, "Played here");
    }

    void play(int player, String stream, String title) {
        world.speaker(player).asked = stream;
        world.speaker(player).askedTitle = title;
        oracle.media.playSent(stream, title);
        service.states.sending(stream, title);
        CallResult<Void> result = service.link.transport().playStream(Wiring.id(player),
            new StreamTarget(stream, title),
            () -> Deadline.after(loop.clock.ticker(), TestPatience.NETWORK));
        if (result instanceof CallResult.Ok<Void>) {
            oracle.media.playOk(player, stream);
            service.states.playedStream(Wiring.id(player), title, stream);
        }
        deliverAll();
        drain();
        judge.judge(false);
    }

    Record published(String resource) {
        return service.reports.latest().entrySet().stream()
            .filter(entry -> entry.getKey().toString().contains(resource.substring(resource.indexOf('/') + 1)))
            .map(entry -> (Record) entry.getValue()).findFirst().orElse(null);
    }

    /** Lets the service's own work run ahead of what it tells, until it holds what is asked. */
    boolean gather(int seconds, BooleanSupplier until) {
        long end = loop.nanos() + Duration.ofSeconds(seconds).toNanos();
        while (!until.getAsBoolean() && loop.nanos() < end) {
            if (!loop.runAheadOfTheListeners()) {
                Duration next = loop.untilNext();
                loop.advance(next == null || next.isZero() || next.isNegative() ? Duration.ofMillis(1) : next);
            }
        }
        return until.getAsBoolean();
    }

    /** Whether the service takes the player for reachable, told or not. */
    boolean reachable(int player) {
        PlayerStatus status = service.link.transport().status(Wiring.id(player));
        return status.reachable().said() && status.reachable().value();
    }

    /** Set by a story that holds calls for longer than the service would wait for them; null for production. */
    static Duration heldCalls;

    /** A read of one of its sources, asked as a command asks it. */
    void read(int player, EventService source) {
        service.link.transport().refresh(Wiring.id(player), source);
    }

    /** A read asked of it now, which is how the service learns it is gone. */
    void call(int player) {
        service.link.transport().refresh(Wiring.id(player),
            EventService.ZONE_GROUP_TOPOLOGY);
    }

    /** Runs the service's own work that is ready, leaving the listeners' turns. */
    void ahead() {
        for (int i = 0; i < 20 && loop.runAheadOfTheListeners(); i++) {
            // whatever was asked for
        }
    }

    /** A topology read of another player says the household no longer has this one, though it still answers. */
    void dropFromTopology(int player) {
        World.Speaker gone = world.speaker(player);
        List<World.Speaker> stay = world.speakers.stream().filter(x -> x != gone && x.present && x.listed).toList();
        if (stay.isEmpty()) {
            return;
        }
        steps.ungroup(gone);
        gone.listed = false;
        world.topologyChanged();
        call(stay.getFirst().number);
        ahead();
    }

    /** The sweep's check of one player alone: no call of the service's own goes to it. Runs what that queues. */
    void checkAlone(int player) {
        service.seams.check(Wiring.id(player));
        ahead();
    }

    boolean answering(int player) {
        return oracle.contacted.contains(player) && !oracle.offline.contains(player);
    }

    String stateOf(String resource) {
        return judge.lastSaid(resource);
    }

    Integer anchor() {
        return oracle.anchored.get();
    }

    void hook(String where) {
        // at once, so that the log shows the report next to what made it
        if (running && service != null) {
            judge.judgeReports();
        }
        if (story != null) {
            story.accept(where);
            return;
        }
        if (!interleaved || !running || settling || depth >= 2 || loop.dead
                || random.nextInt(Script.narrow() ? 3 : 9) != 0) {
            return;
        }
        depth++;
        try {
            steps.fallIn(where);
        } finally {
            depth--;
        }
    }

    void deliverAll() {
        for (int i = 0; i < 400 && !world.wire.isEmpty(); i++) {
            world.deliver(random.nextInt(1000), false, false);
            if (interleaved && random.nextInt(3) == 0) {
                loop.run(random.nextInt(1000));
            }
        }
    }

    void elapse(Duration amount, boolean delivering) {
        Duration left = amount;
        while (!left.isZero() && !left.isNegative() && fault == null) {
            Duration next = loop.untilNext();
            Duration piece = next == null || next.compareTo(left) > 0 ? left : next;
            if (piece.isZero() || piece.isNegative()) {
                piece = Duration.ofMillis(1);
            }
            loop.advance(piece);
            left = left.minus(piece);
            if (delivering) {
                deliverAll();
            }
            drain();
        }
    }

    void drain() {
        for (int i = 0; i < 5000 && loop.ready() > 0; i++) {
            loop.run(interleaved ? random.nextInt(1000) : 0);
        }
        if (loop.ready() > 0) {
            fail("NEVER-QUIET", "work is still ready after 5000 tasks and no time has passed");
        }
    }

    /** Everything heals and a long quiet spell passes: then everything is to be known. */
    private void settle() {
        random = new Random(seed ^ 0x5151);
        if (hubCapacity > 0) {
            // a queue too small for one round of reads never heals, which says nothing of a real one
            hubCapacity = 0;
            service.seams.hubCapacity(10_000);
        }
        step = -1;
        settling = true;
        world.log("== SETTLE");
        heal();
        for (int i = 0; i < (Script.narrow() ? 95 : 130) && fault == null; i++) {
            elapse(Duration.ofSeconds(i < 60 ? 2 : 10), true);
            deliverAll();
            drain();
            judge.judge(false);
            if (i == 70) {
                world.speakers.forEach(x -> world.changed(x, Oracle.Svc.AV, true));
            }
        }
        judge.judge(true);
        if (!judge.judgedSettled()) {
            fail("NEVER-QUIET", "the settled end was never judged");
        } else if (interleaved && fault == null) {
            Reality.compare(this);
        }
    }

    private void heal() {
        for (World.Speaker speaker : world.speakers) {
            if (!speaker.present || !speaker.listed) {
                speaker.present = true;
                speaker.listed = true;
                speaker.boot++;
            }
            speaker.mode = World.Mode.OK;
            speaker.answers.clear();
            speaker.failBrowse = 0;
            speaker.failReads = 0;
            speaker.failTopology = 0;
        }
        world.topologyChanged();
        world.speakers.forEach(x -> {
            world.changed(x, Oracle.Svc.AV, true);
            world.changed(x, Oracle.Svc.RC, false);
        });
    }

    /** A story's own claim that it told what it is about. */
    void expect(boolean told, String what) {
        if (!told) {
            fail("STORY-NOT-TOLD", what);
        }
    }

    void fail(String kind, String detail) {
        if (fault == null) {
            fault = new Fault(kind, detail, step);
            world.log("FAULT " + kind + ": " + detail);
        }
    }
}
