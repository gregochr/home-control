package org.gregochr.home.hue.state.model;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.net.ConnectException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.Condition;

import javax.net.ssl.SSLHandshakeException;

import org.gregochr.home.hue.bridge.BridgeStatusListener;
import org.gregochr.home.hue.bridge.ModelHueSeams;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.Pins;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The real stream loop, health, probe, reconciliation and catalogue over a fake bridge, on one thread: the script
 * plays wherever the loop waits, and other threads' work falls in wherever no lock of the service is held. The model
 * is the Hue row of ADR-0045's table, fed only with what happens at the network, and judged wherever the loop waits.
 */
final class HueRun implements HueNet.Server, Waiter, Scheduler {

    // before anything of a seed: see Hashes
    static {
        Hashes.pin();
    }

    record Fault(String kind, String detail, int step) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BRIDGE_ID = "0000000000000000";
    private static final long SECOND = 1_000_000_000L;
    /** The longest the service may take to be good again on a healthy bridge: backoff 60 s, request 5 s, slack. */
    private static final long BOUND = 140 * SECOND;

    enum Mode { OK, REFUSED, SILENT, BOOTING, KEY, TLS, RESET, ERROR, WRONG_ID }

    private static final class Timer implements ScheduledHandle {
        private final Runnable task;
        private final long due;
        private boolean cancelled;
        private final HueRun run;

        private Timer(HueRun run, Runnable task, long due) {
            this.run = run;
            this.task = task;
            this.due = due;
        }

        @Override
        public void cancel() {
            run.hook("cancelling a timer");
            cancelled = true;
        }
    }

    /** One life of the service. */
    private final class Life {
        ModelHueSeams seams;
        final Map<String, Object> reported = new LinkedHashMap<>();
        final List<Timer> timers = new ArrayList<>();
        /** Fired timers whose tasks have started and not yet taken a lock. */
        final List<Runnable> started = new ArrayList<>();
        HueNet.Stream stream;
        /** The probes and reconciliations under way. */
        final List<Side> sides = new ArrayList<>();
        /** When the periodic probe and reconciliation are next due. */
        long probeDue;
        long reconcileDue;
        /** The number of the stream on which a full read was answered, or 0. */
        int readOn;
        boolean attemptEnded;
        boolean requested;
        boolean tlsAnswered;
        boolean keyAnswered;
        boolean everRead;
    }

    final ManualClock clock = new ManualClock();
    private final long seed;
    private Life life;
    private ArrayNode resources;
    private Mode mode = Mode.OK;
    private int failReads;
    private boolean slowRead;
    private int streams;
    private long healthySince;
    private long lastGood;
    private boolean toldSinceRead;
    private boolean restart;
    private List<HueScript.Step> steps;
    private int next;
    private int settling;
    private long advanceLeft;
    private Random random;
    private int depth;
    private final boolean interleaved;
    private final boolean logging;
    private final List<String> log = new ArrayList<>();
    Fault fault;
    long judged;
    final Map<String, Long> ambiguous = new TreeMap<>();
    final List<String> values = new ArrayList<>();

    private HueRun(long seed, List<HueScript.Step> steps, boolean interleaved, boolean logging) {
        this.seed = seed;
        this.steps = steps;
        this.interleaved = interleaved;
        this.logging = logging;
        this.random = new Random(seed);
        try (var in = HueRun.class.getResourceAsStream("/hue/fixtures/resources.json")) {
            this.resources = (ArrayNode) JSON.readTree(in).get("data");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static HueRun play(long seed, List<HueScript.Step> steps, boolean interleaved, boolean logging) {
        HueRun run = new HueRun(seed, steps, interleaved, logging);
        try {
            do {
                run.restart = false;
                run.live();
            } while (run.restart);
        } catch (RuntimeException | AssertionError e) {
            StringBuilder at = new StringBuilder();
            for (StackTraceElement element : e.getStackTrace()) {
                if (at.length() < 800) {
                    at.append(' ').append(element);
                }
            }
            run.fault = new Fault("CRASH " + e.getClass().getSimpleName(), e + at.toString(), run.next);
        }
        return run;
    }

    List<String> log() {
        return log;
    }

    private void log(String line) {
        if (logging) {
            log.add(String.format("%8.1fs %s", now() / 1e9, line));
        }
    }

    private long now() {
        return Duration.between(ManualClock.DEFAULT_START, clock.instant()).toNanos();
    }

    private void live() {
        Life started = new Life();
        life = started;
        // the monitor's two periods
        started.probeDue = now() + 30 * SECOND;
        started.reconcileDue = now() + 300 * SECOND;
        healthySince = now();
        CatalogueService catalogue = new CatalogueService(Pins.NONE, (DeviceReports) Proxy.newProxyInstance(
            DeviceReports.class.getClassLoader(), new Class<?>[] {DeviceReports.class}, (proxy, method, args) -> {
                if (method.getName().equals("report")) {
                    Object before = started.reported.put(args[0].toString(), args[1]);
                    published(args[0].toString(), (Record) before, (Record) args[1]);
                }
                return null;
            }));
        catalogue.start();
        BridgeStatusListener listener = (BridgeStatusListener) Proxy.newProxyInstance(
            BridgeStatusListener.class.getClassLoader(), new Class<?>[] {BridgeStatusListener.class},
            (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> "listener";
                    };
                }
                try {
                    method.invoke(catalogue, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
                if (method.getName().equals("attempted")) {
                    started.attemptEnded = true;
                }
                log("told " + method.getName() + (args != null && args[0] instanceof Boolean b ? " " + b : ""));
                hook("told " + method.getName());
                return null;
            });
        started.seams = new ModelHueSeams(new HueNet(this), listener, clock, this, this, new Random(seed ^ 77),
            seed % 7 == 3 ? 2 : 1000, BRIDGE_ID);
        started.seams.run();
        started.seams.kill();
        while (!started.sides.isEmpty()) {
            resume(0);
        }
    }

    /**
     * A topology read's correction is never told as known: the loss is said before it is merged. While one is under
     * way, on a stream that has told nothing since its full read, a known value has nothing else to change it. This is
     * judged as each state is published, since the service comes to rest only once it has said the loss.
     */
    private void published(String resource, Record before, Record now) {
        if (!interleaved || before == null || toldSinceRead || life.sides.stream().noneMatch(Side::correcting)) {
            return;
        }
        for (String member : List.of("on", "brightness")) {
            Object was = component(before, member);
            Object is = component(now, member);
            if (was != null && is != null && !was.equals(is) && !unknownOf(before).contains(member)
                    && !unknownOf(now).contains(member)) {
                failNow("CORRECTION-TOLD-AS-KNOWN " + member, resource + "." + member + " " + was + " -> " + is);
            }
        }
    }

    // ---- a story told by hand ----------------------------------------------

    /** Turns of a story, one at each wait of the loop, in place of the script's steps; nothing else is drawn. */
    private Deque<Runnable> story;
    private Consumer<String> told = where -> { };

    /** Plays the turns the story adds, then settles as a run does. */
    static HueRun tell(Consumer<HueRun> story) {
        HueRun run = new HueRun(1, List.of(), false, true);
        run.story = new ArrayDeque<>();
        story.accept(run);
        run.live();
        return run;
    }

    void turn(Runnable turn) {
        story.add(turn);
    }

    void at(Consumer<String> hooked) {
        told = hooked;
    }

    /** Whether this is called on the thread of a read beside the loop. */
    boolean besideTheLoop() {
        return Side.ON.get() != null;
    }

    /** Stops the read beside the loop where it is, until it is let on. */
    void standHere() {
        Side.ON.get().stand();
    }

    void quietly(int value) {
        change(value, false);
    }

    void toldOf(int value) {
        change(value, true);
    }

    void dropStream() {
        endStream(life.stream, null);
    }

    void startTopologyRead() {
        topology();
    }

    /** Lets the read under way go on that many stands, or to its end. */
    void onward(int stands) {
        for (int i = 0; i < stands && !life.sides.isEmpty(); i++) {
            resume(0);
        }
    }

    /** What each resource's state last said of the member, and whether it was stood by. */
    Map<String, String> said(String member) {
        Map<String, String> said = new LinkedHashMap<>();
        life.reported.forEach((resource, state) -> {
            Object value = component((Record) state, member);
            if (value != null) {
                said.put(resource, value + (unknownOf((Record) state).contains(member) ? " unknown" : ""));
            }
        });
        return said;
    }

    // ---- what runs beside the loop ------------------------------------------

    /** Starts one of the monitor's background reads, unless one of its name is still going. */
    private Side beside(String name, Runnable work) {
        if (life.sides.stream().anyMatch(side -> side.name.equals(name))) {
            return null;
        }
        Side side = new Side(name, work);
        life.sides.add(side);
        return side;
    }

    private void probe() {
        beside("probe", life.seams::probe);
    }

    private void reconcile() {
        beside("reconcile", life.seams::reconcile);
    }

    /** The topology's read shares the reconciliation's name: one of the two at a time. */
    private void topology() {
        Side started = beside("reconcile", life.seams::reconcileTopology);
        if (started != null) {
            started.forces = true;
        }
    }

    private void resume(int pick) {
        if (life.sides.isEmpty()) {
            return;
        }
        Side side = life.sides.get(Math.floorMod(pick, life.sides.size()));
        if (side.resume()) {
            life.sides.remove(side);
        }
    }

    // ---- the loop's waits: where the script plays ----------------------------

    @Override
    public boolean awaitUntil(Condition condition, Deadline deadline) {
        if (Side.ON.get() != null) {
            clock.advance(Duration.ofSeconds(1));
            return false;
        }
        if (fault != null || restart) {
            life.seams.stop();
            return false;
        }
        // a real wait lets its lock go: without that nothing beside the loop could say or force anything meanwhile
        List<Runnable> back = new ArrayList<>();
        for (ReentrantLock lock : life.seams.waitLocks()) {
            while (lock.isHeldByCurrentThread()) {
                lock.unlock();
                back.add(lock::lock);
            }
        }
        try {
            return waited(deadline);
        } finally {
            back.forEach(Runnable::run);
        }
    }

    private boolean waited(Deadline deadline) {
        if (story != null) {
            if (story.isEmpty()) {
                life.seams.stop();
            } else {
                story.remove().run();
                advanceLeft = 5 * SECOND;
                pass(deadline);
            }
            return !deadline.hasPassed();
        }
        if (depth > 0) {
            // a wait inside a call that fell into a hook: let the time pass
            clock.advance(Duration.ofSeconds(1));
            return false;
        }
        drainStarted();
        judge();
        if (advanceLeft > 0) {
            pass(deadline);
        } else if (next < steps.size()) {
            HueScript.Step step = steps.get(next++);
            random = new Random(step.seed());
            log("== " + step.kind() + " " + step.value());
            apply(step, deadline);
        } else {
            settle(deadline);
        }
        return !deadline.hasPassed();
    }

    /** What the timers started is run, mostly before the loop goes on. */
    private void drainStarted() {
        while (!life.started.isEmpty() && (!interleaved || random.nextInt(4) != 0)) {
            life.started.remove(random.nextInt(life.started.size())).run();
        }
        // background reads move on too, though one may be left standing across what comes next
        for (int i = 0; i < 40 && !life.sides.isEmpty() && (!interleaved || random.nextInt(4) != 0); i++) {
            resume(random.nextInt(8));
        }
    }

    /** Lets time pass, no further than the loop's own deadline, firing timers as they fall due. */
    private void pass(Deadline deadline) {
        long piece = Math.min(advanceLeft, Math.min(5 * SECOND, Math.max(1, deadline.remaining().toNanos())));
        advance(piece);
        advanceLeft -= piece;
    }

    private void advance(long nanos) {
        clock.advance(Duration.ofNanos(nanos));
        if (life.probeDue <= now()) {
            life.probeDue = now() + 30 * SECOND;
            life.started.add(this::probe);
        }
        if (life.reconcileDue <= now()) {
            life.reconcileDue = now() + 300 * SECOND;
            life.started.add(this::reconcile);
        }
        for (int i = 0; i < life.timers.size(); i++) {
            Timer timer = life.timers.get(i);
            if (timer.cancelled || timer.due <= now()) {
                life.timers.remove(i--);
                if (!timer.cancelled) {
                    log("timer fired");
                    life.started.add(timer.task);
                }
            }
        }
    }

    private static final int[] SPANS = {1, 1, 2, 3, 5, 9, 15, 30, 45, 58, 61, 70, 130, 300};

    private void apply(HueScript.Step step, Deadline deadline) {
        int value = step.value();
        HueNet.Stream stream = life.stream;
        switch (step.kind()) {
            case CHANGE -> change(value, true);
            case SILENT_CHANGE -> change(value, false);
            case ADVANCE -> {
                advanceLeft = SPANS[value % SPANS.length] * SECOND;
                pass(deadline);
            }
            case TICK -> pass(deadline);
            case STREAM_DROP -> {
                if (stream != null) {
                    endStream(stream, null);
                }
            }
            case STREAM_FAIL -> {
                if (stream != null) {
                    endStream(stream, new IOException("Connection reset"));
                }
            }
            case MODE -> {
                mode = Mode.values()[1 + value % (Mode.values().length - 1)];
                if ((mode == Mode.REFUSED || mode == Mode.BOOTING) && stream != null && value % 3 == 0) {
                    endStream(stream, new IOException("Connection reset"));
                }
            }
            case HEAL -> heal();
            case FAIL_READ -> failReads = 1 + value % 3;
            case SLOW_READ -> slowRead = true;
            case FLOOD -> {
                for (int i = 0; i < 4; i++) {
                    change(value + i, true);
                }
            }
            case PROBE -> {
                probe();
                resumeSome();
            }
            case RECONCILE -> {
                reconcile();
                resumeSome();
            }
            case TOPOLOGY -> {
                topology();
                resumeSome();
            }
            case RESUME -> resume(value);
            case RESTART -> restart = true;
        }
    }

    /** A background read just started goes some of its way, or all of it. */
    private void resumeSome() {
        for (int i = random.nextInt(8); i > 0; i--) {
            resume(life.sides.size() - 1);
        }
    }

    /** The bridge ends the stream: the bound on recovering starts again. */
    private void endStream(HueNet.Stream stream, IOException failure) {
        if (stream.open()) {
            healthySince = now();
            stream.end(failure);
        }
    }

    private void heal() {
        if (mode != Mode.OK || failReads > 0 || slowRead) {
            healthySince = now();
        }
        mode = Mode.OK;
        failReads = 0;
        slowRead = false;
    }

    private void settle(Deadline deadline) {
        if (settling == 0) {
            log("== SETTLE");
            heal();
            healthySince = now();
        }
        if (++settling > 600 || now() - healthySince > BOUND + 40 * SECOND) {
            life.seams.stop();
            return;
        }
        advanceLeft = deadline.remaining().toNanos();
        pass(deadline);
        if (advanceLeft > 0) {
            advanceLeft = 0;
        }
    }

    /** A light group changes; with {@code told}, the open stream says so. */
    private void change(int value, boolean told) {
        if (!told) {
            changeQuietly(value);
        }
        List<ObjectNode> groups = new ArrayList<>();
        resources.forEach(r -> {
            if (r.get("type").asString().equals("grouped_light")) {
                groups.add((ObjectNode) r);
            }
        });
        ObjectNode group = groups.get(value % groups.size());
        ObjectNode patch = JSON.createObjectNode();
        patch.put("id", group.get("id").asString());
        patch.put("type", "grouped_light");
        if (value / 5 % 2 == 0) {
            ObjectNode on = JSON.createObjectNode().put("on", !group.get("on").get("on").asBoolean());
            group.set("on", on);
            patch.set("on", on);
        } else {
            ObjectNode dimming = JSON.createObjectNode().put("brightness", (double) (value % 100));
            group.set("dimming", dimming);
            patch.set("dimming", dimming);
        }
        if (told && life.stream != null && mode == Mode.OK) {
            ObjectNode update = JSON.createObjectNode().put("creationtime", "2026-12-05T10:00:00Z")
                .put("id", "00000000-0000-4000-8000-000000000400").put("type", "update");
            update.putArray("data").add(patch);
            toldSinceRead = true;
            life.stream.push("[" + update + "]");
        }
    }

    /** Differences of more than one type, that only a reconciliation can find. */
    private void changeQuietly(int value) {
        List<ObjectNode> scenes = new ArrayList<>();
        resources.forEach(r -> {
            if (r.get("type").asString().equals("scene") && r.has("status")) {
                scenes.add((ObjectNode) r);
            }
        });
        if (value % 2 == 0) {
            ObjectNode scene = scenes.get(value / 2 % scenes.size());
            boolean active = !scene.get("status").get("active").asString().equals("inactive");
            scene.set("status", JSON.createObjectNode().put("active", active ? "inactive" : "static"));
        }
    }

    // ---- what falls in between -----------------------------------------------

    void hook(String where) {
        if (story != null) {
            told.accept(where);
            return;
        }
        // a background read's own calls are not places for the harness to move: it stands at its requests instead
        if (Side.ON.get() != null || !interleaved || depth >= 2 || restart || next >= steps.size() && settling > 1) {
            return;
        }
        // a timer's task that has started, run just as a stream is told heard: the window of the stale timer
        if (where.equals("told streamHeard") && !life.started.isEmpty() && random.nextBoolean()) {
            depth++;
            try {
                life.started.remove(random.nextInt(life.started.size())).run();
            } finally {
                depth--;
            }
        }
        if (random.nextInt(8) != 0) {
            return;
        }
        depth++;
        try {
            for (int i = random.nextInt(3); i >= 0; i--) {
                int what = random.nextInt(16);
                log("  [during " + where + "] " + what);
                // a timer is armed and cancelled with locks of the service held: no other thread gets in there
                if (where.endsWith("a timer") && what != 3 && what != 5 && what != 11) {
                    continue;
                }
                switch (what) {
                    case 0, 1, 2 -> {
                        if (!life.started.isEmpty()) {
                            life.started.remove(random.nextInt(life.started.size())).run();
                        }
                    }
                    case 3 -> advance((1 + random.nextInt(10)) * SECOND);
                    case 4 -> {
                        if (life.stream != null) {
                            endStream(life.stream, random.nextBoolean() ? null : new IOException("Connection reset"));
                        }
                    }
                    case 5 -> change(random.nextInt(1000), true);
                    case 6 -> {
                        mode = Mode.values()[random.nextInt(Mode.values().length)];
                        healthySince = now();
                    }
                    case 7 -> heal();
                    case 8, 9 -> {
                        probe();
                        resume(random.nextInt(8));
                    }
                    case 10 -> {
                        reconcile();
                        resume(random.nextInt(8));
                    }
                    case 12 -> {
                        topology();
                        resumeSome();
                    }
                    case 13, 14, 15 -> resume(random.nextInt(8));
                    default -> change(random.nextInt(1000), false);
                }
            }
        } finally {
            depth--;
        }
    }

    // ---- the bridge -----------------------------------------------------------

    private static HueNet.Failure fail(IOException cause) {
        return new HueNet.Failure(cause);
    }

    @Override
    public HueNet.Answer request(HttpRequest request) {
        Side side = Side.ON.get();
        if (side != null) {
            side.stand();
        }
        Life asked = life;
        String path = request.uri().getPath();
        boolean streamOpen = path.startsWith("/eventstream");
        boolean full = path.equals("/clip/v2/resource");
        int connection = asked.stream == null ? 0 : asked.stream.number;
        hook("sent " + path);
        Mode answered = mode;
        boolean failed = answered == Mode.OK && full && failReads > 0;
        if (failed) {
            failReads--;
        }
        ArrayNode data = JSON.createArrayNode();
        String type = path.substring(path.lastIndexOf('/') + 1);
        resources.forEach(r -> {
            if (full || r.get("type").asString().equals(type)) {
                JsonNode copy = r.deepCopy();
                if (answered == Mode.WRONG_ID && r.get("type").asString().equals("bridge")) {
                    ((ObjectNode) copy).put("bridge_id", "1111111111111111");
                }
                data.add(copy);
            }
        });
        if (full && slowRead) {
            slowRead = false;
            advance(4 * SECOND);
        }
        if (side != null) {
            side.stand();
        }
        hook("answered " + path);
        log("request " + path + " -> " + answered + (failed ? " failed" : ""));
        if (answered != Mode.OK && answered != Mode.WRONG_ID) {
            healthySince = now();
        }
        switch (answered) {
            case REFUSED -> throw fail(new ConnectException("Connection refused"));
            case SILENT -> throw fail(new HttpTimeoutException("request timed out"));
            case TLS -> {
                asked.tlsAnswered = true;
                throw fail(new SSLHandshakeException("certificate"));
            }
            case RESET -> throw fail(new IOException("Connection reset"));
            case BOOTING -> {
                asked.tlsAnswered = true;
                return new HueNet.Answer(503, "");
            }
            case KEY -> {
                asked.tlsAnswered = true;
                asked.keyAnswered = true;
                return new HueNet.Answer(401, "{\"errors\":[{\"description\":\"unauthorized\"}]}");
            }
            case ERROR -> {
                asked.tlsAnswered = true;
                return new HueNet.Answer(500, "{\"errors\":[{\"description\":\"internal\"}]}");
            }
            default -> {
                asked.tlsAnswered = true;
                asked.keyAnswered = true;
            }
        }
        if (failed) {
            healthySince = now();
            return new HueNet.Answer(500, "{\"errors\":[{\"description\":\"internal\"}]}");
        }
        if (streamOpen) {
            return new HueNet.Answer(200, "");
        }
        if (full && answered == Mode.OK && asked.stream != null && asked.stream.number == connection
                && asked.stream.open()) {
            asked.readOn = connection;
            asked.everRead = true;
            toldSinceRead = false;
        }
        if (answered == Mode.WRONG_ID) {
            healthySince = now();
        }
        ObjectNode body = JSON.createObjectNode();
        body.putArray("errors");
        body.set("data", data);
        return new HueNet.Answer(200, body.toString());
    }

    @Override
    public HueNet.Stream stream() {
        life.stream = new HueNet.Stream(++streams);
        return life.stream;
    }

    @Override
    public ScheduledHandle schedule(Runnable task, Duration delay) {
        hook("arming a timer");
        Timer timer = new Timer(this, task, now() + delay.toNanos());
        life.timers.add(timer);
        return timer;
    }

    @Override
    public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
        throw new IllegalStateException("the stream loop has no periodic timer");
    }

    // ---- judging ------------------------------------------------------------

    private static Object component(Record record, String name) {
        for (RecordComponent component : record.getClass().getRecordComponents()) {
            if (component.getName().equals(name)) {
                try {
                    return component.getAccessor().invoke(record);
                } catch (IllegalAccessException | InvocationTargetException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return null;
    }

    private static List<String> unknownOf(Record record) {
        Object unknown = component(record, "unknown");
        if (unknown == null) {
            return List.of();
        }
        @SuppressWarnings("unchecked")
        List<String> names = (List<String>) component((Record) unknown, "names");
        return names;
    }

    private void failNow(String kind, String detail) {
        if (fault == null) {
            fault = new Fault(kind, detail, next);
            log("FAULT " + kind + ": " + detail);
        }
    }

    private void expect(Record state, String resource, String member, Boolean known) {
        boolean named = unknownOf(state).contains(member);
        judged++;
        if (known == null) {
            ambiguous.merge("online: only a probe has answered, no attempt has ended", 1L, Long::sum);
        } else if (known && named) {
            failNow("UNKNOWN-ON-HEALTHY " + member, resource + "." + member + " is named unknown "
                + unknownOf(state));
        } else if (!known && !named) {
            failNow("KNOWN-ON-DEAD " + member, resource + "." + member + " is stood by " + unknownOf(state));
        }
    }

    private void judge() {
        if (fault != null || depth > 0 || !life.started.isEmpty() || !life.sides.isEmpty()) {
            return;
        }
        StringBuilder snapshot = new StringBuilder().append(next).append(' ');
        life.reported.forEach((resource, state) -> {
            snapshot.append(resource).append('{');
            for (RecordComponent component : ((Record) state).getClass().getRecordComponents()) {
                if (!component.getName().equals("unknown")) {
                    snapshot.append(component((Record) state, component.getName())).append(';');
                }
            }
            snapshot.append('}');
        });
        values.add(snapshot.toString());
        if (!interleaved) {
            return;
        }
        boolean heard = life.stream != null && life.stream.open() && life.readOn == life.stream.number;
        boolean online = false;
        for (Map.Entry<String, Object> entry : life.reported.entrySet()) {
            Record state = (Record) entry.getValue();
            List<String> unknown = unknownOf(state);
            List<String> members = java.util.Arrays.stream(state.getClass().getRecordComponents())
                .map(RecordComponent::getName).toList();
            if (!members.containsAll(unknown) || unknown.stream().distinct().count() != unknown.size()) {
                failNow("ENVELOPE", entry.getKey() + " " + unknown);
            }
            if (Boolean.TRUE.equals(component(state, "gone"))) {
                continue;
            }
            Boolean onlineKnown = life.attemptEnded ? Boolean.TRUE : null;
            if (!life.tlsAnswered && !life.keyAnswered && !life.attemptEnded) {
                onlineKnown = Boolean.FALSE;
            }
            if (members.contains("tlsFailed")) {
                online = Boolean.TRUE.equals(component(state, "online"));
                if (onlineKnown == Boolean.TRUE && !online && !life.everRead
                        && Boolean.FALSE.equals(component(state, "tlsFailed"))) {
                    onlineKnown = Boolean.TRUE;
                }
                expect(state, entry.getKey(), "online", onlineKnown);
                expect(state, entry.getKey(), "tlsFailed", life.tlsAnswered);
                expect(state, entry.getKey(), "keyRejected", life.keyAnswered);
                expect(state, entry.getKey(), "id", life.everRead);
                expect(state, entry.getKey(), "on", heard);
                expect(state, entry.getKey(), "unresolved", heard);
            } else {
                expect(state, entry.getKey(), "online", onlineKnown);
                expect(state, entry.getKey(), "on", heard);
                expect(state, entry.getKey(), "brightness", heard);
                expect(state, entry.getKey(), "mirek", heard);
                expect(state, entry.getKey(), "activeScene", heard);
            }
        }
        boolean healthy = mode == Mode.OK && failReads == 0 && !slowRead;
        if (heard && online) {
            lastGood = now();
        }
        // the service may itself end a good stream, as a reconciliation does: the bound runs from when it was good
        long since = Math.max(healthySince, lastGood);
        if (healthy && now() - since > BOUND && !(heard && online)) {
            failNow("OVERDUE", "healthy for " + (now() - since) / SECOND + " s, heard=" + heard + " online="
                + online + " stream=" + (life.stream == null ? "none" : life.stream.number + " open="
                + life.stream.open()) + " readOn=" + life.readOn);
        }
    }
}
