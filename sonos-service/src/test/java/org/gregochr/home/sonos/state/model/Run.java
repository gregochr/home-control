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
    /** Whether finding F2 showed. */
    boolean groupingStoodByWithNobodyToAsk;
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

    private void start() {
        loop.revive();
        service = new Service();
        InetAddress loopback = InetAddress.getLoopbackAddress();
        List<InetSocketAddress> seeds = world.speakers.stream().map(s -> World.address(s.number)).toList();
        // one household in eight has no address speakers can reach, so eventing is off and the reads are the source
        oracle.eventing = seed % 8 != 5;
        LinkSettings settings = new LinkSettings("", oracle.eventing ? Optional.of(loopback) : Optional.empty(),
            target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), seeds, LinkTimings.production(), Duration.ofSeconds(1),
            Optional.empty());
        service.link = SonosLink.create(settings, new LinkClocks(loop.clock, loop.clock.ticker()), loop, loop,
            new FakeSsdpChannel(loop.clock), new SpeakerAddresses(),
            address -> address.getPort() > 1400 && address.getPort() <= 1400 + World.PLAYERS);
        service.seams = ModelSeams.over(service.link, () -> new FakeHttp(world::handle));
        if (hubCapacity > 0) {
            service.seams.hubCapacity(hubCapacity);
        }
        oracle.note = text -> {
            world.log(text);
            if (Boolean.getBoolean("model.parts") && service.states != null && text.contains("av2")) {
                world.log("parts " + java.util.regex.Pattern.compile("Heard\\[[^\\]]*\\]").matcher(parts()).results()
                    .map(java.util.regex.MatchResult::group).toList() + " status="
                    + service.link.transport().status(new PlayerId(FakeIds.PLAYERS.get(1))));
            }
        };
        oracle.anchored = () -> service.seams.anchor().map(id -> FakeIds.PLAYERS.indexOf(id.uuid()) + 1).orElse(null);
        service.seams.observeStatus((id, status) -> tell(FakeIds.PLAYERS.indexOf(id.uuid()) + 1, status));
        service.states = new RoomStates(service.link.transport(), service.reports, TestSettings.defaults(),
            StateLock.plain());
        service.favourites = new FavouritesCache(loop, service.link.transport()::favourites, loop.clock.ticker(),
            Duration.ofSeconds(15), this::reading);
        service.link.transport().addListener(service.states);
        service.link.transport().addListener(service.favourites);
        SonosLink mine = service.link;
        service.link.transport().addListener((DeviceListener) Proxy.newProxyInstance(
            DeviceListener.class.getClassLoader(), new Class<?>[] {DeviceListener.class}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> "hook";
                    };
                }
                if (hubCapacity > 0 && method.getName().equals("lost")) {
                    // a change dropped by a full queue cannot be seen from outside: taken as the link tells it
                    dropped(args[0]);
                }
                if (Boolean.getBoolean("model.parts") && args != null) {
                    String told = java.util.Arrays.deepToString(args);
                    String at2 = java.util.Objects.toString(args[0]);
                    String who = args[0] instanceof PlayerId id ? "p" + (FakeIds.PLAYERS.indexOf(id.uuid()) + 1)
                        : args[0] instanceof org.gregochr.home.sonos.upnp.link.Losses l ? l.players().stream()
                            .map(x -> "p" + (FakeIds.PLAYERS.indexOf(x.player().uuid()) + 1) + x.service().name()
                                .substring(0, 1)).distinct().toList().toString() : "";
                    if (who.contains("p2")) {
                        world.log((mine == service.link ? "told " : "told(OLD) ") + method.getName() + " " + who + " " + told.replaceAll("ArtRef\\[[^\\]]*\\]|Track\\[[^\\]]*\\]", "")
                            + " -> " + ofTwo());
                        if (method.getName().equals("playerReport")) {
                            world.log("told from " + java.util.Arrays.stream(new Throwable().getStackTrace())
                                .filter(f -> f.getClassName().startsWith("org.gregochr.home.sonos"))
                                .map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "."
                                    + f.getMethodName() + ":" + f.getLineNumber()).limit(12).toList());
                        }
                    }
                }
                hook("heard " + method.getName());
                return null;
            }));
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

    @SuppressWarnings("unchecked")
    private void dropped(Object losses) {
        Record told = (Record) losses;
        for (RecordComponent component : told.getClass().getRecordComponents()) {
            Object part = component(told, component);
            if (part instanceof java.util.Collection<?> sources) {
                for (Object source : sources) {
                    Record one = (Record) source;
                    PlayerId player = (PlayerId) component(one, one.getClass().getRecordComponents()[0]);
                    String service = component(one, one.getClass().getRecordComponents()[1]).toString();
                    Oracle.Svc svc = service.startsWith("AV") ? Oracle.Svc.AV : Oracle.Svc.RC;
                    doubt(svc, FakeIds.PLAYERS.indexOf(player.uuid()) + 1);
                }
            } else if (part instanceof Boolean lost && lost) {
                Oracle.Svc svc = component.getName().equals("topology") ? Oracle.Svc.ZGT : Oracle.Svc.CD;
                doubt(svc, 0);
            }
        }
    }

    /** The link says it dropped something, later than it did: what was read in between may or may not stand. */
    private void doubt(Oracle.Svc svc, int player) {
        if (svc == Oracle.Svc.AV) {
            oracle.originDoubted.add(player);
        }
        oracle.source(svc, player).doubt = "told of a dropped change, which may be older than the last read";
    }

    private void tell(int player, PlayerStatus status) {
        oracle.status(player, status.reachable().said() ? status.reachable().value() : null,
            status.refuses().said() ? status.refuses().value() : null);
    }

    private String linkSources() {
        StringBuilder text = new StringBuilder();
        if (Boolean.getBoolean("model.parts")) {
            text.append(parts());
        }
        for (int p = 1; p <= World.PLAYERS; p++) {
            text.append(" p").append(p).append(':').append(service.seams.sources(new PlayerId(FakeIds.PLAYERS.get(p - 1))));
        }
        return text.toString();
    }

    /** For reading a fault by hand only, never judged. */
    private String parts() {
        try {
            java.lang.reflect.Field players = RoomStates.class.getDeclaredField("players");
            players.setAccessible(true);
            Object held = players.get(service.states);
            Method parts = held.getClass().getDeclaredMethod("parts");
            parts.setAccessible(true);
            return String.valueOf(parts.invoke(held));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private String ofTwo() {
        try {
            java.lang.reflect.Field players = RoomStates.class.getDeclaredField("players");
            players.setAccessible(true);
            Object held = players.get(service.states);
            Method of = held.getClass().getDeclaredMethod("of", PlayerId.class);
            of.setAccessible(true);
            Object parts = of.invoke(held, new PlayerId(FakeIds.PLAYERS.get(1)));
            java.util.regex.Matcher found = java.util.regex.Pattern.compile("enqueuedUri=[^,]*|Heard\\[[^\\]]*\\]")
                .matcher(String.valueOf(parts));
            StringBuilder text = new StringBuilder();
            while (found.find()) {
                text.append(found.group()).append(' ');
            }
            return text.toString();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void stop() {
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
    void hook(String where) {
        if (!interleaved || !running || settling || depth >= 2 || loop.dead || random.nextInt(9) != 0) {
            return;
        }
        depth++;
        try {
            for (int i = random.nextInt(3); i >= 0; i--) {
                int what = random.nextInt(14);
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
                if (world.speakers.stream().filter(x -> x.present).count() > 1 && speaker.present) {
                    ungroup(speaker);
                    speaker.present = false;
                    speaker.subs.clear();
                    world.topologyChanged();
                }
            }
            case RETURN -> {
                if (!speaker.present) {
                    speaker.present = true;
                    speaker.boot++;
                    speaker.mode = World.Mode.OK;
                    world.topologyChanged();
                }
            }
            case REBOOT -> {
                speaker.boot++;
                speaker.subs.clear();
                world.topologyChanged();
            }
            case FAIL_BROWSE -> world.speakers.forEach(x -> x.failBrowse = 1 + value % 3);
            case FAIL_TOPOLOGY -> speaker.failTopology = 1 + value % 3;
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
        Duration left = Duration.ofSeconds(SPANS[value % SPANS.length]);
        if (value % 1000 >= 900) {
            loop.advance(left);
            return;
        }
        elapse(left, value / 100 % 3 != 0);
    }

    private void elapse(Duration amount, boolean delivering) {
        Duration left = amount;
        while (!left.isZero() && !left.isNegative()) {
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

    private void deliverAll() {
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
            if (!speaker.present) {
                speaker.present = true;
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
        for (int i = 0; i < 130 && fault == null; i++) {
            elapse(Duration.ofSeconds(i < 60 ? 2 : 10), true);
            deliverAll();
            drain();
            judge(false);
            if (i == 70) {
                world.speakers.forEach(x -> world.changed(x, Oracle.Svc.AV, true));
            }
        }
        judge(true);
    }

    // ---- judging ------------------------------------------------------------

    private void judge(boolean settled) {
        if (fault != null || loop.ready() > 0 || depth > 0) {
            return;
        }
        if (interleaved) {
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
        expected.forEach((member, verdict) -> {
            boolean named = unknown.contains(member);
            judged++;
            if (verdict.label() == Oracle.Label.EITHER) {
                ambiguous.merge(verdict.why(), 1L, Long::sum);
            } else if (verdict.label() == Oracle.Label.KNOWN && named) {
                fail("UNKNOWN-ON-HEALTHY " + member, resource + "." + member + " is named unknown; " + unknown
                    + why(resource));
            } else if (verdict.label() == Oracle.Label.UNKNOWN && !named) {
                fail("KNOWN-ON-DEAD " + member, resource + "." + member + " is stood by; " + unknown + why(resource));
            }
        });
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
            .append(" heard=").append(oracle.heardUri).append(" subs=")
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

    /**
     * Finding F2, reported: with eventing off nothing loses the grouping when no speaker is left to ask it of. It
     * stays red, but is sorted apart so that it hides nothing else.
     */
    private void apart(Record state, Map<String, Oracle.Verdict> expected, String... grouping) {
        if (oracle.eventing || !oracle.nobodyUsable()) {
            return;
        }
        for (String member : grouping) {
            if (expected.get(member).label() == Oracle.Label.UNKNOWN && !unknownOf(state).contains(member)) {
                groupingStoodByWithNobodyToAsk = true;
                expected.remove(member);
            }
        }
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
        // "a group's shared members while a change of grouping may have been"; a member takes the coordinator's. A
        // member that is not heard itself is open: it "takes the coordinator's members", and what it played is named
        // a coordinator's own words are its own whatever the grouping: only a member takes another's
        Oracle.Verdict shared = c != p ? topology.and(led)
            : led.and(topology.label() == Oracle.Label.KNOWN ? Oracle.Verdict.KNOWN
                : Oracle.Verdict.either("the coordinator's own room while the grouping is unsure"));
        if (c != p && own.label() != Oracle.Label.KNOWN) {
            shared = shared.and(Oracle.Verdict.either("member unheard of a heard group"));
        }
        // "while the topology and a player's own transport disagree about who leads, or the coordinator itself says it
        // follows another, they are unknown"
        String follows = c == p ? null : "x-rincon:" + FakeIds.PLAYERS.get(c - 1);
        String said = oracle.heardUri.get(p);
        String headSaid = oracle.heardUri.get(c);
        boolean disagrees = said != null && (follows == null ? said.startsWith("x-rincon:") : !follows.equals(said))
            || headSaid != null && headSaid.startsWith("x-rincon:");
        Oracle.Verdict settledGroup = Oracle.Verdict.KNOWN;
        if (disagrees) {
            settledGroup = own.label() == Oracle.Label.KNOWN && topology.label() == Oracle.Label.KNOWN
                ? Oracle.Verdict.UNKNOWN : Oracle.Verdict.either("grouping contradicted by an unsure word");
            shared = shared.and(settledGroup);
        }
        Oracle.Verdict rendering = oracle.of(Oracle.Svc.RC, p);
        String uri = oracle.heardUri.get(c);
        boolean queue = uri != null && uri.startsWith("x-rincon-queue:");
        Oracle.Verdict media = shared.and(uri == null || queue && (!oracle.originHeard.containsKey(c)
            || oracle.originLost.contains(c)) ? Oracle.Verdict.UNKNOWN : Oracle.Verdict.KNOWN);
        if (queue && oracle.originDoubted.contains(c)) {
            media = media.and(Oracle.Verdict.either("queue's origin after a dropped change"));
        }
        boolean nothing = uri != null && uri.isEmpty();
        Oracle.Verdict favourite = media.and(nothing ? Oracle.Verdict.KNOWN : favouritesVerdict());
        if (queue && media.label() != Oracle.Label.UNKNOWN && favourite.label() != Oracle.Label.KNOWN) {
            // a queue filled from nothing has no favourite whatever the list holds
            favourite = state.favourite() == null ? Oracle.Verdict.either("queue that may be filled from nothing")
                : favourite;
        }
        boolean live = uri != null && (uri.startsWith("x-sonosapi-") || uri.startsWith("http"));
        Oracle.Verdict title = live || queue ? media.and(Oracle.Verdict.either("stream that may be older than the run"))
            : media;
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
        apart(state, expected, "coordinator", "members", "favourite");
        expect(state, "rooms/" + World.roomKey(p), expected);
    }

    private void judgeHome(HomeState state) {
        Oracle.Verdict topology = oracle.of(Oracle.Svc.ZGT, 1);
        List<Integer> players = List.copyOf(world.served.boots().keySet());
        boolean usable = players.stream().anyMatch(p -> oracle.contacted.contains(p) && !oracle.offline.contains(p)
            && !oracle.refusing.contains(p));
        boolean refusing = players.stream().anyMatch(oracle.refusing::contains);
        boolean everyApi = players.stream().anyMatch(oracle.apiAnswered::contains)
            && players.stream().allMatch(p -> oracle.apiAnswered.contains(p) || oracle.offline.contains(p));
        Map<String, Oracle.Verdict> expected = new LinkedHashMap<>();
        expected.put("id", Oracle.Verdict.KNOWN);
        expected.put("discovery", Oracle.Verdict.KNOWN);
        expected.put("playersFound", topology);
        expected.put("unresolved", topology.and(favouritesVerdict()));
        expected.put("online", usable || players.stream().allMatch(oracle.contacted::contains) ? Oracle.Verdict.KNOWN
            : Oracle.Verdict.UNKNOWN);
        expected.put("apiDisabled", refusing || everyApi ? Oracle.Verdict.KNOWN : Oracle.Verdict.UNKNOWN);
        boolean subscribed = oracle.subs.keySet().stream()
            .anyMatch(key -> oracle.live(key).label() == Oracle.Label.KNOWN && !oracle.offline.contains(key.player())
                && !oracle.refusing.contains(key.player()));
        expected.put("eventsSilent", subscribed ? Oracle.Verdict.KNOWN
            : Oracle.Verdict.either("no subscription heard, refused ones may still say silent"));
        expected.put("relay", Oracle.Verdict.UNKNOWN);
        apart(state, expected, "playersFound", "unresolved");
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
