package org.gregochr.home.hue.state.model;

import static org.gregochr.home.hue.state.model.Records.component;
import static org.gregochr.home.hue.state.model.Records.unknownOf;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.Snapshot;

/** A story told by hand: turns, one at each wait of the loop, in place of the script's steps; nothing is drawn. */
final class HueStory {

    private final HueRun run;
    private final Deque<Runnable> turns = new ArrayDeque<>();
    private Consumer<String> hooked = where -> { };

    private HueStory(HueRun run) {
        this.run = run;
    }

    /** Plays the turns the story adds. */
    static void tell(Consumer<HueStory> story) {
        HueRun run = new HueRun(1, List.of(), false, true);
        HueStory told = new HueStory(run);
        run.story = told;
        story.accept(told);
        run.live();
    }

    /** The next turn, or null when the story is told. */
    Runnable next() {
        return turns.poll();
    }

    void hooked(String where) {
        hooked.accept(where);
    }

    void turn(Runnable turn) {
        turns.add(turn);
    }

    void at(Consumer<String> hook) {
        hooked = hook;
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
        run.bridge.change(value, false);
    }

    void toldOf(int value) {
        run.bridge.change(value, true);
    }

    /** A thread has counted a loss and not yet delivered it when a command's snapshot publishes. */
    void publishBetweenCountAndTelling() {
        run.life.seams.countALoss();
        Catalogue.Group group = run.life.catalogue.catalogue().orElseThrow().rooms().getFirst();
        run.life.catalogue.snapshotTaken(group, new Snapshot(run.clock.instant(), Map.of()));
    }

    /** The timer being cancelled as this hook is called. */
    Timer cancelling() {
        return run.cancelling;
    }

    /** Whether this is the stale-stream timer, armed for the longest wait between two attempts. */
    boolean stale(Timer timer) {
        return timer.due - run.now() >= TimeUnit.SECONDS.toNanos(50);
    }

    /** The bridge refuses every connection from now. */
    void refuse() {
        run.bridge.mode(HueBridge.Mode.REFUSED);
    }

    /** What the clock has made due is run: the probe, the reconciliation and the timers. */
    void runDue() {
        while (!run.life.started.isEmpty()) {
            run.life.started.removeFirst().run();
        }
    }

    /** The last line of the run's log. */
    String last() {
        return run.log().getLast();
    }

    void dropStream() {
        run.bridge.endStream(run.life.stream, null);
    }

    void startTopologyRead() {
        run.life.topology();
    }

    /** Lets the read under way go on that many stands, or to its end. */
    void onward(int stands) {
        for (int i = 0; i < stands && !run.life.sides.isEmpty(); i++) {
            run.life.resume(0);
        }
    }

    /** What each resource's state last said of the member, and whether it was stood by. */
    Map<String, String> said(String member) {
        Map<String, String> said = new LinkedHashMap<>();
        run.life.reported.forEach((resource, state) -> {
            Object value = component((Record) state, member);
            if (value != null) {
                said.put(resource, value + (unknownOf((Record) state).contains(member) ? " unknown" : ""));
            }
        });
        return said;
    }
}
