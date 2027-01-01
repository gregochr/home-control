package org.gregochr.home.sonos.state.model;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;

/** What a step of a script does, and what may fall between two of the service's own steps. */
final class Steps {

    private static final int[] SPANS = {1, 1, 2, 3, 5, 11, 11, 21, 31, 61, 61, 130, 301, 620, 1500, 1900};

    /** Aimed: what a read is held across is the player going and coming, and the queue running. */
    private static final int[] AIMED = {0, 0, 0, 7, 7, 13, 13, 14, 15, 15};

    private static final Map<Integer, Script.Kind> FALLING = Map.of(8, Script.Kind.APP_MEDIA, 9, Script.Kind.GROUP,
        10, Script.Kind.SPEAKER, 11, Script.Kind.ANSWER, 12, Script.Kind.VOLUME,
        // a read under way while a player leaves the topology, or comes back
        13, Script.Kind.LEAVE, 14, Script.Kind.LEAVE, 15, Script.Kind.RETURN);

    private final Run run;

    Steps(Run run) {
        this.run = run;
    }

    /** What may happen while an exchange is in flight, or between two of the things a listener is told. */
    void fallIn(String where) {
        if (where.equals("deciding a loss")) {
            whileDecidingALoss(where);
            return;
        }
        for (int i = run.random.nextInt(3); i >= 0; i--) {
            int what = draw(where);
            run.world.log("  [during " + where + "] " + what);
            during(what);
        }
    }

    /** The anchor may go, and another be subscribed, heard and read, before the loss is counted. */
    private void whileDecidingALoss(String where) {
        if (run.anchor() != null && run.random.nextBoolean()) {
            int anchor = run.anchor();
            run.world.speaker(anchor).mode = World.Mode.REFUSED;
            run.checkAlone(anchor);
        }
        run.world.log("  [during " + where + "]");
        run.ahead();
        run.deliverAll();
        run.ahead();
    }

    private int draw(String where) {
        int what = !Script.narrow() ? run.random.nextInt(18) : AIMED[run.random.nextInt(AIMED.length)];
        // between two turns of the listeners, the anchor may be taken away by another thread
        if (where.equals("heard statusChanged") && run.anchor() != null
                && run.random.nextInt("f".equals(Script.aim) ? 2 : 6) == 0) {
            what = 18 + run.random.nextInt(2);
        }
        return what;
    }

    private void during(int what) {
        switch (what) {
            case 0, 1, 2, 3 -> run.loop.run(run.random.nextInt(1000));
            case 4, 5 -> run.world.deliver(run.random.nextInt(1000), false, false);
            case 6 -> run.world.deliver(run.random.nextInt(1000), true, false);
            case 7 -> run.loop.advance(Duration.ofSeconds(1 + run.random.nextInt(12)));
            default -> changeFallsIn(what);
        }
    }

    private void changeFallsIn(int what) {
        Script.Kind kind = FALLING.get(what);
        if (kind != null) {
            apply(falling(kind));
        } else if (what == 18) {
            int anchor = run.anchor();
            run.world.speaker(anchor).mode = run.random.nextBoolean() ? World.Mode.REFUSED : World.Mode.DISABLED;
            run.checkAlone(anchor);
        } else if (what == 19) {
            run.dropFromTopology(run.anchor());
        } else {
            apply(falling(run.random.nextBoolean() ? Script.Kind.FAIL_TOPOLOGY : Script.Kind.FAIL_BROWSE));
        }
    }

    private Script.Step falling(Script.Kind kind) {
        return new Script.Step(kind, 1 + run.random.nextInt(World.PLAYERS), run.random.nextInt(1000), 0, false);
    }

    void apply(Script.Step s) {
        World.Speaker speaker = run.world.speaker(s.player());
        int value = s.value();
        switch (s.kind()) {
            case APP_MEDIA, APP_PAUSE, VOLUME, MUTE, FAVOURITES_EDIT -> atTheApp(s.kind(), speaker, value);
            case DELIVER, DELIVER_ALL, LOSE, GARBLE, ADVANCE, RUN, DRAIN -> inTime(s.kind(), value);
            case ANSWER, SPEAKER, OUTAGE, RECOVER -> health(s.kind(), speaker, value);
            case GROUP, UNGROUP, LEAVE, RETURN -> grouping(s, speaker);
            case PLAY -> play(speaker, value);
            default -> breaking(s.kind(), speaker, value);
        }
    }

    /**
     * This service plays one of two addresses, one of them a station the app may load too, under one of two titles:
     * answered, refused, or taken and then timed out at either of its calls.
     */
    private void play(World.Speaker speaker, int value) {
        speaker.play = World.Play.values()[value % World.Play.values().length];
        run.play(speaker.number, value / 4 % 2 == 0 ? World.PLAYED : World.HTTP,
            value / 8 % 3 == 0 ? "Played again" : "Played here");
        speaker.play = World.Play.OK;
    }

    private void atTheApp(Script.Kind kind, World.Speaker speaker, int value) {
        switch (kind) {
            case APP_MEDIA -> {
                World.Media next = World.Media.values()[value % World.Media.values().length];
                // what is loaded again at the same address is what was there: nothing tells them apart
                if (next != speaker.media) {
                    speaker.media = next;
                    speaker.loadedTitle = null;
                }
                speaker.playing = true;
                run.world.changed(speaker, Oracle.Svc.AV, true);
            }
            case APP_PAUSE -> {
                speaker.playing = !speaker.playing;
                run.world.changed(speaker, Oracle.Svc.AV, false);
            }
            case VOLUME -> {
                speaker.volume = value % 60;
                run.world.changed(speaker, Oracle.Svc.RC, false);
            }
            case MUTE -> {
                speaker.muted = !speaker.muted;
                run.world.changed(speaker, Oracle.Svc.RC, false);
            }
            case FAVOURITES_EDIT -> {
                if (value % 3 == 0) {
                    run.world.twinFavourite = !run.world.twinFavourite;
                } else {
                    run.world.secondFavourite = !run.world.secondFavourite;
                }
                run.world.speakers.forEach(x -> run.world.changed(x, Oracle.Svc.CD, true));
            }
            default -> throw new IllegalStateException(kind.name());
        }
    }

    private void inTime(Script.Kind kind, int value) {
        switch (kind) {
            case DELIVER -> run.world.deliver(value, false, false);
            case DELIVER_ALL -> run.deliverAll();
            case LOSE -> run.world.deliver(value, true, false);
            case GARBLE -> run.world.deliver(value, false, true);
            case ADVANCE -> advance(value);
            case RUN -> {
                for (int i = 0; i <= value % 6; i++) {
                    run.loop.run(run.random.nextInt(1000));
                }
            }
            case DRAIN -> run.drain();
            default -> throw new IllegalStateException(kind.name());
        }
    }

    private void health(Script.Kind kind, World.Speaker speaker, int value) {
        switch (kind) {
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
                // half the silences are of a connection never taken, with the draws left where they were
                World.Mode drawn = modes[value % modes.length];
                speaker.mode = drawn == World.Mode.SILENT && value / modes.length % 2 == 1 ? World.Mode.CONNECT_TIMEOUT
                    : drawn;
            }
            case OUTAGE -> {
                World.Mode[] gone = {World.Mode.SILENT, World.Mode.REFUSED, World.Mode.DISABLED};
                run.world.speakers.forEach(x -> x.mode = gone[(value + x.number) % gone.length]);
            }
            case RECOVER -> {
                run.world.speaker(1 + value % World.PLAYERS).mode = World.Mode.OK;
                run.world.speaker(1 + (value + 1) % World.PLAYERS).mode = World.Mode.OK;
            }
            default -> throw new IllegalStateException(kind.name());
        }
    }

    private void breaking(Script.Kind kind, World.Speaker speaker, int value) {
        switch (kind) {
            case REBOOT -> {
                speaker.boot++;
                speaker.subs.clear();
                run.world.topologyChanged();
            }
            case FAIL_BROWSE -> run.world.speakers.forEach(x -> x.failBrowse = 1 + value % 3);
            case FAIL_TOPOLOGY -> {
                speaker.failTopology = 1 + value % 3;
                // aimed at the old anchor's late failure: the failing read is made at once
                if ("c".equals(Script.aim) && run.anchor() != null) {
                    run.world.speaker(run.anchor()).failTopology = 1;
                    run.call(run.anchor());
                }
            }
            case FAIL_READ -> speaker.failReads = 1 + value % 4;
            case SUSPEND, CLOCK_STEP, CLOCK_BACK -> clocks(kind);
            case RESTART -> {
                if (run.depth == 0) {
                    run.restart();
                }
            }
            default -> throw new IllegalStateException(kind.name());
        }
    }

    private void clocks(Script.Kind kind) {
        switch (kind) {
            case SUSPEND -> {
                run.loop.suspend(Loop.PAST_A_LEASE);
                jumped();
                run.oracle.slept();
            }
            case CLOCK_BACK -> {
                if (run.loop.wall.back()) {
                    run.oracle.clocksPutBack();
                }
            }
            case CLOCK_STEP -> {
                run.loop.wall.step(Loop.PAST_A_LEASE);
                jumped();
                run.oracle.wallStepped();
            }
            default -> throw new IllegalStateException(kind.name());
        }
    }

    private void grouping(Script.Step s, World.Speaker speaker) {
        int value = s.value();
        switch (s.kind()) {
            case GROUP -> group(speaker, 1 + (s.player() + value % (World.PLAYERS - 1)) % World.PLAYERS);
            case UNGROUP -> ungroup(speaker);
            case LEAVE -> leave(speaker, value);
            default -> comeBack(speaker, value);
        }
    }

    private void leave(World.Speaker drawn, int value) {
        World.Speaker speaker = drawn;
        Integer anchor = run.oracle.anchored.get();
        if (value % 2 == 0 && anchor != null) {
            speaker = run.world.speakers.get(anchor - 1);
        }
        if (run.world.speakers.stream().filter(x -> x.present && x.listed).count() > 1 && speaker.present
                && speaker.listed) {
            ungroup(speaker);
            if (value % 5 < 2) {
                speaker.listed = false;
            } else {
                speaker.present = false;
                speaker.subs.clear();
            }
            run.world.topologyChanged();
        }

    }

    private void comeBack(World.Speaker speaker, int value) {
        if (!speaker.present || !speaker.listed) {
            speaker.present = true;
            speaker.listed = true;
            speaker.boot++;
            speaker.mode = World.Mode.OK;
            // it may come back before it can be read
            speaker.failReads = value % 3 == 0 ? 1 + value % 4 : 0;
            run.world.topologyChanged();
        }

    }

    private void group(World.Speaker member, int other) {
        World.Speaker head = run.world.speaker(run.world.speaker(other).leader);
        if (!member.present || !head.present || head == member) {
            return;
        }
        ungroup(member);
        member.leader = head.number;
        run.world.topologyChanged();
        run.world.changed(member, Oracle.Svc.AV, true);
    }

    void ungroup(World.Speaker member) {
        boolean changed = false;
        if (member.leader != member.number) {
            member.leader = member.number;
            run.world.changed(member, Oracle.Svc.AV, true);
            changed = true;
        } else {
            List<World.Speaker> members = run.world.speakers.stream()
                .filter(x -> x != member && x.leader == member.number).toList();
            if (!members.isEmpty()) {
                int next = members.get(0).number;
                members.forEach(x -> x.leader = next);
                members.forEach(x -> run.world.changed(x, Oracle.Svc.AV, true));
                changed = true;
            }
        }
        if (changed) {
            run.world.topologyChanged();
        }
    }

    /** Time passes; the service's work is run as each timer falls due, unless it stalls meanwhile. */
    private void jumped() {
        run.world.streaks().clear();
        run.judge.clocksJumped();
        run.oracle.clocksJumped();
    }

    private void advance(int value) {
        // aimed runs keep within a sweep or two, so that a seed is cheap
        Duration left = Duration.ofSeconds(SPANS[value % (Script.narrow() ? SPANS.length - 3 : SPANS.length)]);
        if (value % 1000 >= 900) {
            run.loop.advance(left);
            return;
        }
        run.elapse(left, value / 100 % 3 != 0);
    }
}
