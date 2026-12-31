package org.gregochr.home.sonos.state.model;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.upnp.link.LinkClocks;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.LinkTimings;
import org.gregochr.home.sonos.upnp.link.ModelSeams;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.gregochr.home.sonos.upnp.link.SpeakerAddresses;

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

    private final Loop loop = new Loop();
    private final World world;
    private Oracle oracle;
    Service service;
    private final long seed;
    private Random random;
    private int depth;
    private boolean running = true;
    private boolean settling;
    Fault fault;
    /** How often each kind of "either" was met, and how many members were judged at all. */
    final Map<String, Long> ambiguous = new TreeMap<>();
    long judged;
    /** The values, without the labels, at each quiet point: for the run against main. */
    final List<String> values = new ArrayList<>();
    /** False for the run against main: nothing happens in the middle of anything, and nothing is judged. */
    private final boolean interleaved;
    private int step;

    private Run(long seed, boolean interleaved, boolean logging) {
        this.seed = seed;
        this.interleaved = interleaved;
        this.oracle = new Oracle(loop::nanos);
        this.world = new World(loop, oracle, this, seed);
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

    private void go(List<Script.Step> steps) {
        random = new Random(seed);
        if (seed % 17 == 3) {
            // a listener queue small enough to overflow
            hubCapacity = 2 + (int) (seed % 5);
        }
        start();
        drain();
        deliverAll();
        drain();
        for (step = 0; step < steps.size() && fault == null; step++) {
            Script.Step next = steps.get(step);
            random = new Random(next.seed());
            world.log("== " + next.kind() + " p" + next.player() + " " + next.value());
            apply(next);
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
                judge(false);
            }
        }
        if (fault == null) {
            settle();
        }
    }

    private int hubCapacity;

    /** What the service caught and only logged, since this start. */
    private Swallowed swallowed;
    private boolean judgedSettled;

    private void start() {
        swallowed = Swallowed.watch();
        loop.revive();
        service = new Service();
        reportsChecked = 0;
        InetAddress loopback = InetAddress.getLoopbackAddress();
        List<InetSocketAddress> seeds = world.speakers.stream().map(s -> World.address(s.number)).toList();
        // one household in eight has no address speakers can reach, so eventing is off and the reads are the source
        oracle.eventing = !Script.narrow() && seed % 8 != 5;
        LinkSettings settings = new LinkSettings("", oracle.eventing ? Optional.of(loopback) : Optional.empty(),
            target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), seeds, timings(), Duration.ofSeconds(1),
            Optional.empty());
        service.link = SonosLink.create(settings, new LinkClocks(loop.clock, loop.clock.ticker()), loop, loop,
            new FakeSsdpChannel(loop.clock), new SpeakerAddresses(),
            address -> address.getPort() > 1400 && address.getPort() <= 1400 + World.PLAYERS);
        service.seams = ModelSeams.over(service.link, () -> new FakeHttp(world::handle));
        if (hubCapacity > 0) {
            service.seams.hubCapacity(hubCapacity);
        }
        service.seams.observeDrops(this::dropped);
        service.seams.observeRetries(loop.clock.ticker(), LinkTimings.production().reconcilePeriod().toNanos());
        oracle.note = world::log;
        oracle.anchored = () -> service.seams.anchor().map(id -> FakeIds.PLAYERS.indexOf(id.uuid()) + 1).orElse(null);
        oracle.named = () -> service.link.transport().topology().map(t -> t.players().stream()
            .map(x -> FakeIds.PLAYERS.indexOf(x.id().uuid()) + 1).collect(java.util.stream.Collectors.toSet()))
            .orElse(java.util.Set.of());
        service.seams.observeStatus((id, status) -> tell(FakeIds.PLAYERS.indexOf(id.uuid()) + 1, status));
        service.states = new RoomStates(service.link.transport(), service.reports, TestSettings.defaults(),
            StateLock.plain());
        service.favourites = new FavouritesCache(loop, service.link.transport()::favourites, loop.clock.ticker(),
            Duration.ofSeconds(15), this::reading);
        service.link.transport().addListener(service.states);
        service.link.transport().addListener(service.favourites);
        service.link.transport().addListener((DeviceListener) Proxy.newProxyInstance(
            DeviceListener.class.getClassLoader(), new Class<?>[] {DeviceListener.class}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> "hook";
                    };
                }
                // a queue of a few calls never holds one round of reads: only once it is widened has it caught up
                if (method.getName().equals("topologyChanged")) {
                    // whom the service has forgotten and tracked afresh with this grouping is asked of it first
                    for (int p = 1; p <= World.PLAYERS; p++) {
                        tell(p, service.link.transport().status(new PlayerId(FakeIds.PLAYERS.get(p - 1))));
                    }
                    oracle.lastGone();
                    oracle.namedNow();
                }
                // the grouping told from a read begun after the last drop: the hub's own book has caught up
                if (method.getName().equals("topologyChanged") && world.listReadSent > droppedAt) {
                    oracle.topologyDropped = false;
                }
                hook("heard " + method.getName());
                return null;
            }));
        service.seams.whereALossIsDecided(() -> hook("deciding a loss"));
        service.states.start();
        service.link.start();
        service.favourites.start(loop, Duration.ofMinutes(10));
    }

    /**
     * What takes a read of the favourites, wired as the service wires it: a head that tells the link how the read
     * went has a second argument, an older one has not. Both are the same test against either.
     */
    @SuppressWarnings("unchecked")
    private Consumer<CallResult<List<Favourite>>> reading() {
        SonosLink link = service.link;
        Object held = service.states.favourites();
        BooleanSupplier certain = link::favouritesLive;
        for (Method method : held.getClass().getMethods()) {
            if (method.getName().equals("reading") && method.getParameterCount() == 2) {
                Consumer<Boolean> read = answered -> {
                    try {
                        SonosLink.class.getMethod("favouritesRead", boolean.class).invoke(link, answered);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                };
                try {
                    return (Consumer<CallResult<List<Favourite>>>) method.invoke(held, certain, read);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return service.states.favourites().reading(link::favouritesLive);
    }

    /** When a full queue last dropped a change. */
    private long droppedAt = -1;

    /** A full queue drops a change: whatever it was of, every source is lost there and then. */
    private void dropped() {
        world.log("model: a full queue drops a change");
        droppedAt = loop.nanos();
        for (int p = 1; p <= World.PLAYERS; p++) {
            oracle.lose(new Oracle.Key(p, Oracle.Svc.AV), "dropped by a full queue");
            oracle.lose(new Oracle.Key(p, Oracle.Svc.RC), "dropped by a full queue");
        }
        oracle.lose(oracle.source(Oracle.Svc.ZGT, 0), "dropped by a full queue");
        oracle.lose(oracle.source(Oracle.Svc.CD, 0), "dropped by a full queue");
        oracle.topologyDropped = true;
    }

    private void tell(int player, PlayerStatus status) {
        oracle.status(player, status.reachable().said() ? status.reachable().value() : null,
            status.refuses().said() ? status.refuses().value() : null);
    }

    private String linkSources() {
        StringBuilder text = new StringBuilder();
        for (int p = 1; p <= World.PLAYERS; p++) {
            text.append(" p").append(p).append(':').append(service.seams.sources(new PlayerId(FakeIds.PLAYERS.get(p - 1))));
        }
        return text.toString();
    }

    private void stop() {
        if (service != null) {
            judgeReports();
        }
        swallowed.unwatch();
        running = false;
        loop.kill();
        if (service != null && service.link != null) {
            service.link.stopScheduling();
            service.link.stopListener();
        }
    }

    private void restart() {
        service.link.stopScheduling();
        service.link.stopListener();
        loop.kill();
        oracle = null;
        Oracle fresh = new Oracle(loop::nanos);
        oracle = fresh;
        world.restarted(fresh);
        start();
    }

    /** What may happen while an exchange is in flight, or between two of the things a listener is told. */
    /** A hand-written story's own say at each place a step could fall, in place of the draws. */
    private java.util.function.Consumer<String> story;

    /** One story, in order, by hand: the same service, world and table as the random runs. */
    static Run story(long seed, java.util.function.Consumer<Run> body) {
        return story(seed, where -> { }, body);
    }

    /** As above, with a say from the first exchange on. */
    static Run story(long seed, java.util.function.Consumer<String> fromTheStart,
            java.util.function.Consumer<Run> body) {
        Run run = new Run(seed, true, true);
        try {
            run.random = new Random(seed);
            // nothing is drawn: all that happens is what the story does
            run.story = fromTheStart;
            starting = run;
            run.start();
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
        judge(bound);
    }

    void at(java.util.function.Consumer<String> hooked) {
        story = hooked;
    }

    World world() {
        return world;
    }

    ModelSeams seams() {
        return service.seams;
    }

    /** Runs one task or timer at a time, so that a story can look at what is said between them. */
    void oneByOne(int seconds, java.util.function.BooleanSupplier look) {
        long end = loop.nanos() + Duration.ofSeconds(seconds).toNanos();
        while (loop.nanos() < end) {
            if (loop.ready() > 0) {
                loop.run(0);
                if (loop.ready() == 0) {
                    judge(false);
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

    Record published(String resource) {
        return service.reports.latest().entrySet().stream()
            .filter(entry -> entry.getKey().toString().contains(resource.substring(resource.indexOf('/') + 1)))
            .map(entry -> (Record) entry.getValue()).findFirst().orElse(null);
    }

    /** Lets the service's own work run ahead of what it tells, until it holds what is asked. */
    boolean gather(int seconds, java.util.function.BooleanSupplier until) {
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
        PlayerStatus status = service.link.transport().status(new PlayerId(FakeIds.PLAYERS.get(player - 1)));
        return status.reachable().said() && status.reachable().value();
    }

    /** Set by a story that holds calls for longer than the service would wait for them; null for production. */
    static Duration heldCalls;

    private static LinkTimings timings() {
        LinkTimings p = LinkTimings.production();
        Duration call = heldCalls == null ? p.callTimeout() : heldCalls;
        return new LinkTimings(p.ssdpSends(), p.ssdpInterval(), p.ssdpWindow(), p.confirmTimeout(), p.rediscoveryMin(),
            p.rediscoveryMax(), call, p.probeTimeout(), p.probePeriod(), p.reconcilePeriod(), p.initialEventWait(),
            p.renewRetry(), p.subscribeBackoffMin(), p.subscribeBackoffMax(), p.renewFraction(), p.shutdownBudget(),
            p.laneCapacity(), p.listenerPermits(), p.maxBodyBytes(), p.livenessWindow(), p.mdnsSends(),
            p.mdnsInterval(), p.mdnsWindow());
    }

    /** A read of one of its sources, asked as a command asks it. */
    void read(int player, org.gregochr.home.sonos.device.EventService source) {
        service.link.transport().refresh(new PlayerId(FakeIds.PLAYERS.get(player - 1)), source);
    }

    /** A read asked of it now, which is how the service learns it is gone. */
    void call(int player) {
        service.link.transport().refresh(new PlayerId(FakeIds.PLAYERS.get(player - 1)),
            org.gregochr.home.sonos.device.EventService.ZONE_GROUP_TOPOLOGY);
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
        ungroup(gone);
        gone.listed = false;
        world.topologyChanged();
        call(stay.getFirst().number);
        ahead();
    }

    /** The sweep's check of one player alone: no call of the service's own goes to it. Runs what that queues. */
    void checkAlone(int player) {
        service.seams.check(new PlayerId(FakeIds.PLAYERS.get(player - 1)));
        ahead();
    }

    boolean answering(int player) {
        return oracle.contacted.contains(player) && !oracle.offline.contains(player);
    }

    String stateOf(String resource) {
        return String.valueOf(last.get(resource));
    }

    Integer anchor() {
        return oracle.anchored.get();
    }

    void hook(String where) {
        // at once, so that the log shows the report next to what made it
        if (running && service != null) {
            judgeReports();
        }
        if (story != null) {
            story.accept(where);
            return;
        }
        if (!interleaved || !running || settling || depth >= 2 || loop.dead || random.nextInt(Script.narrow() ? 3 : 9) != 0) {
            return;
        }
        depth++;
        try {
            if (where.equals("deciding a loss")) {
                // the anchor may go, and another be subscribed, heard and read, before the loss is counted
                if (anchor() != null && random.nextBoolean()) {
                    int anchor = anchor();
                    world.speaker(anchor).mode = World.Mode.REFUSED;
                    checkAlone(anchor);
                }
                world.log("  [during " + where + "]");
                ahead();
                deliverAll();
                ahead();
                return;
            }
            for (int i = random.nextInt(3); i >= 0; i--) {
                // aimed: what a read is held across is the player going and coming, and the queue running
                int[] aimed = {0, 0, 0, 7, 7, 13, 13, 14, 15, 15};
                int what = !Script.narrow() ? random.nextInt(18) : aimed[random.nextInt(aimed.length)];
                // between two turns of the listeners, the anchor may be taken away by another thread
                if (where.equals("heard statusChanged") && anchor() != null
                        && random.nextInt("f".equals(Script.aim) ? 2 : 6) == 0) {
                    what = 18 + random.nextInt(2);
                }
                world.log("  [during " + where + "] " + what);
                switch (what) {
                    case 0, 1, 2, 3 -> loop.run(random.nextInt(1000));
                    case 4, 5 -> world.deliver(random.nextInt(1000), false, false);
                    case 6 -> world.deliver(random.nextInt(1000), true, false);
                    case 7 -> loop.advance(Duration.ofSeconds(1 + random.nextInt(12)));
                    case 8 -> apply(hookStep(Script.Kind.APP_MEDIA));
                    case 9 -> apply(hookStep(Script.Kind.GROUP));
                    case 10 -> apply(hookStep(Script.Kind.SPEAKER));
                    case 11 -> apply(hookStep(Script.Kind.ANSWER));
                    case 12 -> apply(hookStep(Script.Kind.VOLUME));
                    // a read under way while a player leaves the topology, or comes back
                    case 13, 14 -> apply(hookStep(Script.Kind.LEAVE));
                    case 15 -> apply(hookStep(Script.Kind.RETURN));
                    case 18 -> {
                        int anchor = anchor();
                        world.speaker(anchor).mode = random.nextBoolean() ? World.Mode.REFUSED : World.Mode.DISABLED;
                        checkAlone(anchor);
                    }
                    case 19 -> dropFromTopology(anchor());
                    default -> apply(hookStep(random.nextBoolean() ? Script.Kind.FAIL_TOPOLOGY
                        : Script.Kind.FAIL_BROWSE));
                }
            }
        } finally {
            depth--;
        }
    }

    private Script.Step hookStep(Script.Kind kind) {
        return new Script.Step(kind, 1 + random.nextInt(World.PLAYERS), random.nextInt(1000), 0, false);
    }

    private void apply(Script.Step s) {
        World.Speaker speaker = world.speaker(s.player());
        int value = s.value();
        switch (s.kind()) {
            case APP_MEDIA -> {
                speaker.media = World.Media.values()[value % World.Media.values().length];
                speaker.playing = true;
                world.changed(speaker, Oracle.Svc.AV, true);
            }
            case APP_PAUSE -> {
                speaker.playing = !speaker.playing;
                world.changed(speaker, Oracle.Svc.AV, false);
            }
            case VOLUME -> {
                speaker.volume = value % 60;
                world.changed(speaker, Oracle.Svc.RC, false);
            }
            case MUTE -> {
                speaker.muted = !speaker.muted;
                world.changed(speaker, Oracle.Svc.RC, false);
            }
            case FAVOURITES_EDIT -> {
                world.secondFavourite = !world.secondFavourite;
                world.speakers.forEach(x -> world.changed(x, Oracle.Svc.CD, true));
            }
            case DELIVER -> world.deliver(value, false, false);
            case DELIVER_ALL -> deliverAll();
            case LOSE -> world.deliver(value, true, false);
            case GARBLE -> world.deliver(value, false, true);
            case ADVANCE -> advance(value);
            case RUN -> {
                for (int i = 0; i <= value % 6; i++) {
                    loop.run(random.nextInt(1000));
                }
            }
            case DRAIN -> drain();
            case ANSWER -> {
                Oracle.Svc svc = Oracle.Svc.values()[value % 4];
                World.Gena answer = World.Gena.values()[1 + value / 4 % (World.Gena.values().length - 1)];
                var queue = speaker.answers.computeIfAbsent(svc, x -> new ArrayDeque<>());
                for (int i = value % 3 == 0 ? 2 : 0; i >= 0; i--) {
                    queue.add(answer);
                }
            }
            case SPEAKER -> {
                World.Mode[] modes = {World.Mode.OK, World.Mode.OK, World.Mode.SILENT, World.Mode.SILENT,
                    World.Mode.REFUSED, World.Mode.DISABLED};
                speaker.mode = modes[value % modes.length];
            }
            case GROUP -> group(speaker, 1 + (s.player() + value % (World.PLAYERS - 1)) % World.PLAYERS);
            case UNGROUP -> ungroup(speaker);
            case LEAVE -> {
                Integer anchor = oracle.anchored.get();
                if (value % 2 == 0 && anchor != null) {
                    speaker = world.speakers.get(anchor - 1);
                }
                if (world.speakers.stream().filter(x -> x.present && x.listed).count() > 1 && speaker.present
                        && speaker.listed) {
                    ungroup(speaker);
                    if (value % 5 < 2) {
                        speaker.listed = false;
                    } else {
                        speaker.present = false;
                        speaker.subs.clear();
                    }
                    world.topologyChanged();
                }
            }
            case RETURN -> {
                if (!speaker.present || !speaker.listed) {
                    speaker.present = true;
                    speaker.listed = true;
                    speaker.boot++;
                    speaker.mode = World.Mode.OK;
                    // it may come back before it can be read
                    speaker.failReads = value % 3 == 0 ? 1 + value % 4 : 0;
                    world.topologyChanged();
                }
            }
            case OUTAGE -> {
                World.Mode[] gone = {World.Mode.SILENT, World.Mode.REFUSED, World.Mode.DISABLED};
                world.speakers.forEach(x -> x.mode = gone[(value + x.number) % gone.length]);
            }
            case RECOVER -> {
                world.speaker(1 + value % World.PLAYERS).mode = World.Mode.OK;
                world.speaker(1 + (value + 1) % World.PLAYERS).mode = World.Mode.OK;
            }
            case REBOOT -> {
                speaker.boot++;
                speaker.subs.clear();
                world.topologyChanged();
            }
            case FAIL_BROWSE -> world.speakers.forEach(x -> x.failBrowse = 1 + value % 3);
            case FAIL_TOPOLOGY -> {
                speaker.failTopology = 1 + value % 3;
                // aimed at the old anchor's late failure: the failing read is made at once
                if ("c".equals(Script.aim) && anchor() != null) {
                    world.speaker(anchor()).failTopology = 1;
                    call(anchor());
                }
            }
            case FAIL_READ -> speaker.failReads = 1 + value % 4;
            case RESTART -> {
                if (depth == 0) {
                    restart();
                }
            }
        }
    }

    private void group(World.Speaker member, int other) {
        World.Speaker head = world.speaker(world.speaker(other).leader);
        if (!member.present || !head.present || head == member) {
            return;
        }
        ungroup(member);
        member.leader = head.number;
        world.topologyChanged();
        world.changed(member, Oracle.Svc.AV, true);
    }

    private void ungroup(World.Speaker member) {
        boolean changed = false;
        if (member.leader != member.number) {
            member.leader = member.number;
            world.changed(member, Oracle.Svc.AV, true);
            changed = true;
        } else {
            List<World.Speaker> members = world.speakers.stream()
                .filter(x -> x != member && x.leader == member.number).toList();
            if (!members.isEmpty()) {
                int next = members.get(0).number;
                members.forEach(x -> x.leader = next);
                members.forEach(x -> world.changed(x, Oracle.Svc.AV, true));
                changed = true;
            }
        }
        if (changed) {
            world.topologyChanged();
        }
    }

    private static final int[] SPANS = {1, 1, 2, 3, 5, 11, 11, 21, 31, 61, 61, 130, 301, 620, 1500, 1900};

    /** Time passes; the service's work is run as each timer falls due, unless it stalls meanwhile. */
    private void advance(int value) {
        // aimed runs keep within a sweep or two, so that a seed is cheap
        Duration left = Duration.ofSeconds(SPANS[value % (Script.narrow() ? SPANS.length - 3 : SPANS.length)]);
        if (value % 1000 >= 900) {
            loop.advance(left);
            return;
        }
        elapse(left, value / 100 % 3 != 0);
    }

    private void elapse(Duration amount, boolean delivering) {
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

    void deliverAll() {
        for (int i = 0; i < 400 && !world.wire.isEmpty(); i++) {
            world.deliver(random.nextInt(1000), false, false);
            if (interleaved && random.nextInt(3) == 0) {
                loop.run(random.nextInt(1000));
            }
        }
    }

    private void drain() {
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
        for (int i = 0; i < (Script.narrow() ? 95 : 130) && fault == null; i++) {
            elapse(Duration.ofSeconds(i < 60 ? 2 : 10), true);
            deliverAll();
            drain();
            judge(false);
            if (i == 70) {
                world.speakers.forEach(x -> world.changed(x, Oracle.Svc.AV, true));
            }
        }
        judge(true);
        if (!judgedSettled) {
            fail("NEVER-QUIET", "the settled end was never judged");
        } else if (interleaved && fault == null) {
            compareWithSpeakers();
        }
    }

    /** At the settled end every member a room stands by is what the speaker really has. */
    private void compareWithSpeakers() {
        for (World.Speaker speaker : world.speakers) {
            Object published = service.reports.latest().get(SonosKinds.room(ResourceKey.of(
                World.roomKey(speaker.number))));
            if (!(published instanceof RoomState state)) {
                continue;
            }
            World.Speaker leader = world.speaker(speaker.leader);
            Map<String, Object> real = new LinkedHashMap<>();
            real.put("coordinator", World.roomKey(leader.number));
            real.put("members", world.speakers.stream().filter(x -> x.leader == leader.number)
                .map(x -> World.roomKey(x.number)).collect(java.util.stream.Collectors.toSet()));
            real.put("volume", speaker.volume);
            real.put("muted", speaker.muted);
            real.put("fixedVolume", false);
            real.put("playback", leader.playing ? "PLAYING" : "PAUSED");
            real.put("source", switch (leader.media) {
                case RADIO_FAV -> "radio";
                case HTTP_STREAM -> "stream";
                case QUEUE_FAV, QUEUE_OWN -> "queue";
                case EMPTY -> "none";
            });
            real.put("favourite", switch (leader.media) {
                case RADIO_FAV -> "radio_one";
                case QUEUE_FAV -> world.secondFavourite ? "playlist_two" : null;
                default -> null;
            });
            Map<String, Object> said = new LinkedHashMap<>();
            said.put("coordinator", state.coordinator());
            said.put("members", state.members() == null ? null : java.util.Set.copyOf(state.members()));
            said.put("volume", state.volume());
            said.put("muted", state.muted());
            said.put("fixedVolume", state.fixedVolume());
            said.put("playback", state.playback());
            said.put("source", state.source());
            said.put("favourite", state.favourite());
            List<String> unknown = state.unknown() == null ? List.of() : state.unknown().names();
            real.forEach((member, value) -> {
                if (!unknown.contains(member) && !java.util.Objects.equals(value, said.get(member))) {
                    fail("WRONG-AS-KNOWN " + member, World.roomKey(speaker.number) + "." + member + " is "
                        + said.get(member) + " and the speaker has " + value);
                }
            });
        }
    }

    // ---- judging ------------------------------------------------------------

    /** What a room whose player is known not to be usable stands by none of, whoever leads its group. */
    private static final List<String> STOOD_BY_BY_NOBODY = List.of("volume", "muted", "fixedVolume", "playback",
        "source", "track", "favourite", "item", "streamTitle", "art");

    /** Whether the report itself stands by its player being offline or refusing. */
    private static boolean unusable(RoomState room) {
        List<String> unknown = room.unknown() == null ? List.of() : room.unknown().names();
        return !room.online() && !unknown.contains("online")
            || room.apiDisabled() && !unknown.contains("apiDisabled");
    }

    /** How many of this start's reports have been looked at. */
    private int reportsChecked;

    /** Holds every report, not only the latest at a quiet point: what is said for a moment is recorded by history. */
    private void judgeReports() {
        List<RecordingReports.Report> reports = service.reports.reports();
        for (; reportsChecked < reports.size(); reportsChecked++) {
            if (interleaved && reports.get(reportsChecked).state() instanceof RoomState room && unusable(room)) {
                List<String> unknown = room.unknown() == null ? List.of() : room.unknown().names();
                for (String member : STOOD_BY_BY_NOBODY) {
                    if (!unknown.contains(member) && !Boolean.getBoolean("model.pastS7")) {
                        fail("UNUSABLE-STOOD-BY " + member, "offline=" + !room.online() + " refusing="
                            + room.apiDisabled() + " and " + member + " not named unknown: " + unknown + " " + room);
                    }
                }
            }
        }
    }

    /** A story's own claim that it told what it is about. */
    void expect(boolean told, String what) {
        if (!told) {
            fail("STORY-NOT-TOLD", what);
        }
    }

    private void judge(boolean settled) {
        judgeReports();
        if (swallowed.first() != null) {
            fail("SWALLOWED", swallowed.first());
        }
        if (fault != null || loop.ready() > 0 || depth > 0) {
            return;
        }
        judgedSettled |= settled;
        oracle.answersAreIn();
        if (interleaved) {
            judgeHealth();
            // what is held of each speaker's health is not always told: a first failed contact changes no value
            for (int p = 1; p <= World.PLAYERS; p++) {
                if (world.served != null) {
                    tell(p, service.link.transport().status(new PlayerId(FakeIds.PLAYERS.get(p - 1))));
                }
            }
        }
        Map<String, String> snapshot = new LinkedHashMap<>();
        Map<org.gregochr.home.platform.core.ResourceId, Object> latest = service.reports.latest();
        for (World.Speaker speaker : world.speakers) {
            Object state = latest.get(SonosKinds.room(ResourceKey.of(World.roomKey(speaker.number))));
            if (state instanceof Record record) {
                snapshot.put(World.roomKey(speaker.number), valuesOf(record));
                if (interleaved && state instanceof RoomState room && world.served != null
                        && world.served.boots().containsKey(speaker.number)) {
                    judgeRoom(speaker.number, room);
                }
            }
        }
        Object home = latest.get(SonosKinds.HOME);
        if (home instanceof Record record) {
            snapshot.put("home", valuesOf(record));
            if (interleaved && home instanceof HomeState state && world.served != null) {
                judgeHome(state);
            }
        }
        values.add(step + " " + snapshot);
        if (interleaved && fault == null) {
            judgeBound(settled);
        }
    }

    /** Since when each player has been, without a break, one the household served and the service holds. */
    private final Map<Integer, Long> heldSince = new java.util.HashMap<>();

    /**
     * The service's word on a player's health is bounded by the world's, not taken: one whose calls have all failed
     * for two probe periods is offline or refusing, and one that has answered them that long is usable. Inside the
     * bound it may say either.
     */
    private void judgeHealth() {
        long bound = 2 * LinkTimings.production().probePeriod().toNanos();
        for (int p = 1; p <= World.PLAYERS; p++) {
            if (world.served == null || !world.served.boots().containsKey(p) || !oracle.named.get().contains(p)) {
                heldSince.remove(p);
                continue;
            }
            long held = heldSince.computeIfAbsent(p, key -> loop.nanos());
            World.Streak calls = world.streak(p);
            if (calls == null || calls.until() - Math.max(held, calls.from()) < bound) {
                continue;
            }
            PlayerStatus status = service.link.transport().status(new PlayerId(FakeIds.PLAYERS.get(p - 1)));
            boolean offline = status.reachable().said() && !status.reachable().value();
            boolean refusing = status.refuses().said() && status.refuses().value();
            boolean within = switch (calls.how()) {
                case FAILED, DISABLED -> offline || refusing;
                case ANSWERED -> status.reachable().said() && status.reachable().value() && !refusing;
            };
            if (!within) {
                fail("HEALTH " + calls.how(), "player " + p + " has had its calls " + calls.how() + " for "
                    + (calls.until() - calls.from()) / 1_000_000_000L + " s and is held to be " + status);
            }
        }
    }

    private static Object component(Record record, RecordComponent component) {
        try {
            return component.getAccessor().invoke(record);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String valuesOf(Record record) {
        StringBuilder text = new StringBuilder();
        for (RecordComponent component : record.getClass().getRecordComponents()) {
            if (!component.getName().equals("unknown") && !component.getName().equals("art")
                    && !component.getName().equals("mediaKey")) {
                text.append(component.getName()).append('=').append(component(record, component)).append(';');
            }
        }
        return text.toString();
    }

    private static List<String> unknownOf(Record record) {
        for (RecordComponent component : record.getClass().getRecordComponents()) {
            if (component.getName().equals("unknown")) {
                Record unknown = (Record) component(record, component);
                @SuppressWarnings("unchecked")
                List<String> names = (List<String>) component(unknown, unknown.getClass().getRecordComponents()[0]);
                return names;
            }
        }
        return List.of();
    }

    private void expect(Record state, String resource, Map<String, Oracle.Verdict> expected) {
        last.put(resource, state);
        List<String> unknown = unknownOf(state);
        List<String> members = java.util.Arrays.stream(state.getClass().getRecordComponents())
            .map(RecordComponent::getName).toList();
        if (!members.containsAll(unknown) || unknown.stream().distinct().count() != unknown.size()) {
            fail("ENVELOPE " + resource, "unknown names " + unknown);
        }
        service.seams.retryTooLong().ifPresent(why -> fail("RETRY-TOO-LONG", why));
        expected.forEach((member, verdict) -> {
            boolean named = unknown.contains(member);
            judged++;
            if (verdict.label() == Oracle.Label.EITHER) {
                ambiguous.merge(verdict.why(), 1L, Long::sum);
            } else if (verdict.label() == Oracle.Label.KNOWN && named && dueAnswer(member)) {
                ambiguous.merge("eventing off: a failed read's retry is still to come, or nobody has answered", 1L,
                    Long::sum);
            } else if (verdict.label() == Oracle.Label.KNOWN && named) {
                fail("UNKNOWN-ON-HEALTHY " + member, resource + "." + member + " is named unknown; " + unknown
                    + why(resource));
            } else if (verdict.label() == Oracle.Label.UNKNOWN && !named) {
                fail("KNOWN-ON-DEAD " + member, resource + "." + member + " is stood by; " + unknown + why(resource));
            }
        });
    }

    /**
     * With eventing off a failed read of the grouping or the list is a loss, made up by "the anchor of the time,
     * asked after the usual wait"; with no anchor, by "a read begun afterwards, from whichever player answers first".
     */
    private boolean dueAnswer(String member) {
        if (oracle.eventing || !java.util.Set.of("coordinator", "members", "playersFound", "unresolved", "favourite")
                .contains(member)) {
            return false;
        }
        if (service.seams.anchor().isEmpty()) {
            return oracle.nobodyUsable();
        }
        long timeout = LinkTimings.production().callTimeout().toNanos();
        return service.seams.retryPending(EventService.ZONE_GROUP_TOPOLOGY, loop.nanos(), timeout)
            || (member.equals("favourite") || member.equals("unresolved"))
                && service.seams.retryPending(EventService.CONTENT_DIRECTORY, loop.nanos(), timeout);
    }

    private final Map<String, Record> last = new java.util.HashMap<>();

    private String why(String resource) {
        StringBuilder text = new StringBuilder(" |");
        for (int p = 1; p <= World.PLAYERS; p++) {
            for (Oracle.Svc svc : new Oracle.Svc[] {Oracle.Svc.AV, Oracle.Svc.RC}) {
                text.append(' ').append(describe(svc, p));
            }
        }
        text.append(" contacted=").append(oracle.contacted).append(" offline=").append(oracle.offline)
            .append(" refusing=").append(oracle.refusing).append(" answered=").append(oracle.apiAnswered)
            .append(" served=").append(world.served.boots().keySet()).append(" status=")
            .append(java.util.stream.IntStream.rangeClosed(1, World.PLAYERS).mapToObj(p -> {
                PlayerStatus st = service.link.transport().status(new PlayerId(FakeIds.PLAYERS.get(p - 1)));
                return p + ":" + st.reachable().value() + "/" + st.refuses().value();
            }).toList()).append(" heard=").append(oracle.heardUri).append(" subs=")
            .append(oracle.subs.keySet().stream().map(k -> k.svc() + "" + k.player()).sorted().toList());
        return text.append(' ').append(describe(Oracle.Svc.ZGT, 1)).append(' ').append(describe(Oracle.Svc.CD, 1))
            .append(" now=").append(last.get(resource)).append(" link=").append(linkSources()).append(" resource=").append(resource).toString();
    }

    private String describe(Oracle.Svc svc, int player) {
        Oracle.Source source = oracle.source(svc, player);
        return source.name + "=" + oracle.of(svc, player).label() + (source.heard() ? "" : "(" + source.lossWhy + ")");
    }

    private void fail(String kind, String detail) {
        if (fault == null) {
            fault = new Fault(kind, detail, step);
            world.log("FAULT " + kind + ": " + detail);
        }
    }

    private Oracle.Verdict favouritesVerdict() {
        return oracle.favouritesRead ? oracle.of(Oracle.Svc.CD, 0) : Oracle.Verdict.UNKNOWN;
    }

    private void judgeRoom(int p, RoomState state) {
        int c = p;
        for (int n = 1; n <= World.PLAYERS; n++) {
            if (World.roomKey(n).equals(state.coordinator())) {
                c = n;
            }
        }
        Oracle.Verdict topology = oracle.of(Oracle.Svc.ZGT, p);
        Oracle.Verdict own = oracle.of(Oracle.Svc.AV, p);
        Oracle.Verdict led = oracle.of(Oracle.Svc.AV, c);
        // "a group's shared members while a change of grouping may have been"; a member takes the coordinator's, and
        // needs its own transport only where that is heard and contradicts. A room that leads itself by its own
        // transport needs that alone
        Oracle.Verdict shared = c != p ? topology.and(led) : led;
        // "while the topology and a player's own transport disagree about who leads, or the coordinator itself says it
        // follows another, they are unknown"
        String follows = c == p ? null : "x-rincon:" + FakeIds.PLAYERS.get(c - 1);
        String said = oracle.heardUri.get(p);
        String headSaid = oracle.heardUri.get(c);
        boolean contradicts = said != null && (follows == null ? said.startsWith("x-rincon:") : !follows.equals(said));
        if (contradicts && (c == p || own.label() == Oracle.Label.KNOWN)) {
            shared = shared.and(Oracle.Verdict.UNKNOWN);
        } else if (contradicts && own.label() != Oracle.Label.UNKNOWN) {
            shared = shared.and(Oracle.Verdict.either("grouping contradicted by an unsure word"));
        }
        if (c != p && headSaid != null && headSaid.startsWith("x-rincon:")) {
            shared = shared.and(Oracle.Verdict.UNKNOWN);
        }
        Oracle.Verdict rendering = oracle.of(Oracle.Svc.RC, p);
        String uri = oracle.heardUri.get(c);
        boolean queue = uri != null && uri.startsWith("x-rincon-queue:");
        Oracle.Verdict media = shared.and(uri == null || queue && (!oracle.originHeard.containsKey(c)
            || oracle.originLost.contains(c)) ? Oracle.Verdict.UNKNOWN : Oracle.Verdict.KNOWN);
        if (queue && oracle.originRaced.contains(c)) {
            media = shared.and(Oracle.Verdict.either("queue named as its player became usable"));
        }
        boolean nothing = uri != null && uri.isEmpty();
        // a queue filled from nothing has no favourite whatever the list holds; one filled from a container has
        // the one the list says, so it needs the list
        boolean blank = nothing || queue && "".equals(oracle.originHeard.get(c));
        Oracle.Verdict favourite = media.and(blank ? Oracle.Verdict.KNOWN : favouritesVerdict());
        boolean live = uri != null && (uri.startsWith("x-sonosapi-") || uri.startsWith("http"));
        Oracle.Verdict title = live ? media.and(oracle.title(c)) : media;
        Map<String, Oracle.Verdict> expected = new LinkedHashMap<>();
        expected.put("id", Oracle.Verdict.KNOWN);
        expected.put("online", oracle.contacted.contains(p) ? Oracle.Verdict.KNOWN : Oracle.Verdict.UNKNOWN);
        expected.put("apiDisabled", oracle.apiAnswered.contains(p) ? Oracle.Verdict.KNOWN : Oracle.Verdict.UNKNOWN);
        expected.put("coordinator", topology);
        expected.put("members", topology);
        expected.put("playback", shared);
        expected.put("source", shared);
        expected.put("track", shared);
        expected.put("volume", rendering);
        expected.put("muted", rendering);
        expected.put("fixedVolume", rendering);
        expected.put("favourite", favourite);
        expected.put("item", media);
        expected.put("streamTitle", title);
        expected.put("art", shared);
        // one rule for every report: an offline or refusing room stands by nothing it plays, whoever leads it
        if (unusable(state) && !Boolean.getBoolean("model.pastS7")) {
            STOOD_BY_BY_NOBODY.forEach(member -> expected.put(member, Oracle.Verdict.UNKNOWN));
        }
        expect(state, "rooms/" + World.roomKey(p), expected);
    }

    /** Each player of the grouping the service holds, and who leads it. */
    private Map<Integer, Integer> groupingHeld() {
        Map<Integer, Integer> leaders = new java.util.TreeMap<>();
        service.link.transport().topology().ifPresent(t -> t.groups().forEach(group -> group.members().forEach(
            member -> leaders.put(FakeIds.PLAYERS.indexOf(member.uuid()) + 1,
                FakeIds.PLAYERS.indexOf(group.coordinator().uuid()) + 1))));
        return leaders;
    }

    private void judgeHome(HomeState state) {
        Oracle.Verdict topology = oracle.of(Oracle.Svc.ZGT, 1);
        List<Integer> served = List.copyOf(world.served.boots().keySet());
        // the household's flags are said of the players the service has read of; a served one it has not is no
        // player of its yet. That the list it holds catches up with the served one is checked on its own.
        List<Integer> players = oracle.named.get().isEmpty() ? served : List.copyOf(oracle.named.get());
        boolean usable = players.stream().anyMatch(p -> oracle.contacted.contains(p) && !oracle.offline.contains(p)
            && !oracle.refusing.contains(p));
        boolean refusing = players.stream().anyMatch(oracle.refusing::contains);
        // ADR-0045: "enough players have answered a check to say it" - "none" needs one that answered
        boolean everyApi = players.stream().anyMatch(oracle.apiAnswered::contains)
            && players.stream().allMatch(p -> oracle.apiAnswered.contains(p) || oracle.offline.contains(p));
        Map<String, Oracle.Verdict> expected = new LinkedHashMap<>();
        expected.put("id", Oracle.Verdict.KNOWN);
        expected.put("discovery", Oracle.Verdict.KNOWN);
        expected.put("playersFound", topology);
        expected.put("unresolved", topology.and(favouritesVerdict()));
        expected.put("online", usable || players.stream().allMatch(oracle.contacted::contains) ? Oracle.Verdict.KNOWN
            : Oracle.Verdict.UNKNOWN);
        // the grouping held must be the one served: once a full read has taken the latest answer in and the grouping
        // is vouched for, its players and who leads them are that answer's
        if (topology == Oracle.Verdict.KNOWN && world.listRead == world.served.stamp()
            && !groupingHeld().equals(world.served.leaders())) {
            fail("STALE-GROUPING", "the grouping held is " + groupingHeld() + " though " + world.served.leaders()
                + " was read");
        }
        expected.put("apiDisabled", refusing || everyApi ? Oracle.Verdict.KNOWN : Oracle.Verdict.UNKNOWN);
        // only a queue of a few calls, this run's own, stays behind: the real one holds 1024 (ListenerHub) and the
        // full read that follows an overflow brings the grouping again (ADR-0045, "a full queue ... its own drops")
        if (oracle.topologyDropped && !served.containsAll(oracle.named.get())) {
            expected.put("online", Oracle.Verdict.either("household counted from before a dropped change"));
            expected.put("apiDisabled", Oracle.Verdict.either("household counted from before a dropped change"));
        }
        // "unknown until a subscription exists, and again when none is left"; one refused and to be tried again may
        // still say silent. With eventing off there is none to wait for, and it is known
        // the household's two are held on the anchor's behalf, and an offline player is no anchor: the link drops
        // them without a word to it
        boolean held = oracle.subs.keySet().stream().anyMatch(key -> oracle.named.get().contains(key.player())
            && (key.svc() == Oracle.Svc.AV || key.svc() == Oracle.Svc.RC || !oracle.offline.contains(key.player())));
        boolean retrying = oracle.refusedSubscribe.stream().anyMatch(key -> oracle.named.get().contains(key.player()));
        expected.put("eventsSilent", !oracle.eventing || held ? Oracle.Verdict.KNOWN
            : retrying ? Oracle.Verdict.either("no subscription held, a refused one is to be tried again")
            : Oracle.Verdict.UNKNOWN);
        expected.put("relay", Oracle.Verdict.UNKNOWN);
        expect(state, "household/home", expected);
    }

    /** Unknown for good on a healthy source is the worst kind: nothing may stay lost past its retry waits. */
    private void judgeBound(boolean settled) {
        if (world.served == null) {
            if (settled) {
                fail("NO-HOUSEHOLD", "no topology after a long healthy spell");
            }
            return;
        }
        List<String> late = new ArrayList<>();
        for (World.Speaker speaker : world.speakers) {
            if (world.served.boots().containsKey(speaker.number)) {
                late.add(oracle.overdue(Oracle.Svc.AV, speaker.number));
                late.add(oracle.overdue(Oracle.Svc.RC, speaker.number));
            }
        }
        late.add(oracle.overdue(Oracle.Svc.ZGT, 1));
        late.add(oracle.overdue(Oracle.Svc.CD, 1));
        late.stream().filter(java.util.Objects::nonNull).findFirst()
            .ifPresent(what -> fail("OVERDUE " + what.substring(0, what.indexOf(' ')).replaceAll("\\d", ""), what));
        if (settled) {
            for (World.Speaker speaker : world.speakers) {
                // a story may leave a speaker broken, or out of the grouping, on purpose: nothing of it can be heard
                if (speaker.mode != World.Mode.OK || !speaker.listed || !speaker.present) {
                    continue;
                }
                for (Oracle.Svc svc : Oracle.Svc.values()) {
                    Oracle.Verdict verdict = oracle.of(svc, speaker.number);
                    // a subscription granted and then silent is unknown steadily, however healthy the speaker is
                    if (verdict.label() == Oracle.Label.UNKNOWN && !oracle.silent(svc, speaker.number)) {
                        fail("UNKNOWN-AFTER-SETTLE " + svc, describe(svc, speaker.number) + " subs="
                            + oracle.subs.keySet().stream().map(k -> k.svc() + "" + k.player()).sorted().toList()
                            + " anchor=" + oracle.anchor(svc) + " home=" + last.get("household/home")
                            + " link=" + linkSources());
                    }
                }
            }
        }
    }
}
