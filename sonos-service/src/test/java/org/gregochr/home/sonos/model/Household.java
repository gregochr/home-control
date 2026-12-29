package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Predicate;

import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.testing.FakeIds;

/** What the speakers really do: how they start, stop and report. */
final class Household {

    static final String FAVOURITE_URI = "x-sonosapi-stream:s1?sid=254";
    static final String TRACK = "aac://" + "https://stream.example.com/one";
    static final String OTHER_URI = "x-sonosapi-stream:s2?sid=254";
    /** Which addresses are a favourite station's: the evenings have their own, the second station's apart. */
    Predicate<String> stations = Household::ourStation;
    static final String OTHER_TRACK = "aac://" + "https://stream.example.com/two";
    static final String ITEM_URI = "x-sonos-http:track:0.mp4?sid=204";
    static final String STREAM = "http://" + "stream.example.com/three.mp3";

    final World world;
    final Groups groups;
    /** When each speaker was last cut off from the service. */
    final long[] cutOffSince;
    final List<DeviceListener> listeners = new CopyOnWriteArrayList<>();
    /** The stations the running service's relay serves at an address. */
    Function<String, ModelStation> served = uri -> null;

    /**
     * An evening's steps say all a speaker does: it then draws nothing, sends no report of its own (the player says
     * what the service was shown) and passes a stream on as it stands.
     */
    boolean scripted;

    /** The loads that time out and land later. */
    final LateLoads late;

    Household(World world) {
        this.world = world;
        this.groups = new Groups(this);
        this.cutOffSince = new long[world.speakers.size()];
        java.util.Arrays.fill(cutOffSince, Long.MIN_VALUE);
        this.late = new LateLoads(this);
    }

    /** A speaker starts towards what it holds; {@code byUs} when the service sent it. */
    void start(Speaker speaker, boolean byUs, boolean ofAMove) {
        int generation = ++speaker.generation;
        speaker.state = TransportState.TRANSITIONING;
        speaker.usStartedAt = byUs ? world.now() : Long.MIN_VALUE;
        speaker.loading = byUs;
        report(speaker);
        int roll = world.quiet || !byUs ? 0 : station(speaker).nextInt(100);
        speaker.hollow = false;
        if (speaker.armed != Speaker.Hollow.NONE && !world.quiet) {
            startHollow(speaker, generation, ofAMove);
        } else if (speaker.onRelay()) {
            startRelayed(speaker, generation, roll, ofAMove);
        } else if (roll >= 96) {
            later(speaker, generation, 5_000, () -> failed(speaker, ofAMove, "never started"));
        } else {
            later(speaker, generation, 300 + station(speaker).nextInt(1_200), () -> playing(speaker));
        }
    }

    /** A start that says it goes well and brings no sound. */
    private void startHollow(Speaker speaker, int generation, boolean ofAMove) {
        Speaker.Hollow how = speaker.armed;
        speaker.armed = Speaker.Hollow.NONE;
        ModelStation station = speaker.onRelay() ? served.apply(speaker.uri) : null;
        later(speaker, generation, 500, () -> {
            speaker.hollow = true;
            speaker.loading = false;
            if (how == Speaker.Hollow.TAKES_NOTHING && station != null) {
                station.connectTakingNothing(speaker.address);
                speaker.station = station;
                world.truth.connected(groups.of(speaker.number));
                giveUpWriting(speaker, generation);
            }
            if (how != Speaker.Hollow.STUCK) {
                speaker.state = TransportState.PLAYING;
                speaker.sounding = world.truth.room(speaker.number).play;
            }
            world.log("speaker " + speaker.number + " says " + speaker.state + " with no sound (" + how + ")");
            silentByUs(speaker, ofAMove);
            report(speaker);
        });
    }

    /** The relay gives up a listener whose writes make no progress (WRITE_STUCK). */
    private void giveUpWriting(Speaker speaker, int generation) {
        later(speaker, generation, 20_000 + station(speaker).nextInt(20_000), () -> {
            lost(speaker, EndReason.WRITE_STUCK);
            speaker.disconnect(EndReason.WRITE_STUCK);
        });
    }

    /** Version 3: a listener dropped as STUCK is the relay's ending; one the speaker closed is not. */
    void lost(Speaker speaker, EndReason reason) {
        world.truth.cause(groups.of(speaker.number),
            reason == EndReason.WRITE_STUCK ? Room.Cause.LOST_STUCK : Room.Cause.PERSON_CAN_STOP);
    }

    /** A room of ours with no sound is owed it, whatever its speaker says (R4). */
    private void silentByUs(Speaker speaker, boolean ofAMove) {
        List<Integer> group = groups.of(speaker.number);
        if (speaker.usStartedAt != Long.MIN_VALUE) {
            world.truth.ourFailure(group, world.now(), ofAMove || speaker.onRelay());
        }
    }

    /** A speaker that plays loses its sound and says nothing of it: a rejoin that never happens. */
    void goHollow(int number, int value) {
        Speaker speaker = groups.head(number);
        if (value % 2 == 0 && speaker.audible() && speaker.station != null) {
            world.log("speaker " + speaker.number + " loses the relay and still says PLAYING");
            speaker.hollow = true;
            EndReason reason = station(speaker).nextBoolean() ? EndReason.WRITE_STUCK : EndReason.CLIENT_CLOSED;
            lost(speaker, reason);
            speaker.disconnect(reason);
            silentByUs(speaker, true);
        } else {
            speaker.armed = Speaker.Hollow.values()[1 + value % 3];
        }
    }

    private void startRelayed(Speaker speaker, int generation, int roll, boolean ofAMove) {
        ModelStation station = served.apply(speaker.uri);
        if (station == null) {
            later(speaker, generation, 500, () -> failed(speaker, ofAMove, "address not served"));
        } else if (roll < 60) {
            later(speaker, generation, 400 + station(speaker).nextInt(800),
                () -> connect(speaker, station, generation));
        } else if (roll < 70) {
            later(speaker, generation, 6_000 + station(speaker).nextInt(5_000),
                () -> connect(speaker, station, generation));
        } else if (roll < 90) {
            later(speaker, generation, givesUpAfter(speaker.number), () -> failed(speaker, ofAMove, "never connected"));
        } else {
            later(speaker, generation, 500, () -> {
                connect(speaker, station, generation);
                later(speaker, generation, 2_000 + station(speaker).nextInt(15_000),
                    () -> gaveUp(speaker));
            });
        }
    }

    /**
     * When a speaker that never connects says it stopped: at once, while our Play is still out; about when the time to
     * connect is over, before or after the service has looked; or well after it.
     */
    private long givesUpAfter(int room) {
        Random random = world.draws("station", room);
        return switch (random.nextInt(3)) {
            case 0 -> 50 + random.nextInt(400);
            case 1 -> 4_500 + random.nextInt(2_500);
            default -> 12_000;
        };
    }

    /** The draws for how one room's station behaves. */
    private Random station(Speaker speaker) {
        return world.draws("station", speaker.number);
    }

    private void later(Speaker speaker, int generation, long millis, Runnable action) {
        world.in(millis, () -> {
            if (speaker.generation == generation && !speaker.vanished) {
                action.run();
            }
        });
    }

    private void connect(Speaker speaker, ModelStation station, int generation) {
        if (served.apply(speaker.uri) != station) {
            world.truth.owedAgain(groups.of(speaker.number), world.now());
            stop(speaker, TransportState.STOPPED);
            report(speaker);
            return;
        }
        station.connect(speaker.address);
        speaker.station = station;
        world.truth.connected(groups.of(speaker.number));
        world.log("speaker " + speaker.number + " connects to the relay");
        later(speaker, generation, 300, () -> playing(speaker));
    }

    private void playing(Speaker speaker) {
        speaker.state = TransportState.PLAYING;
        speaker.leftOver = false;
        speaker.sounding = world.truth.room(speaker.number).play;
        speaker.loading = false;
        if (stations.test(speaker.uri) && !speaker.holdsReplaced()) {
            groups.of(speaker.number).forEach(world.truth::playing);
        }
        world.log("speaker " + speaker.number + " plays");
        report(speaker);
    }

    private void failed(Speaker speaker, boolean ofAMove, String how) {
        world.log("speaker " + speaker.number + " stops: " + how);
        // While the Play is unanswered the STOPPED is our load's; after that it is judged as any other (version 3,
        // section 3: "until that load's Play is answered").
        if (speaker.onRelay() && speaker.playAnsweredAt == Long.MIN_VALUE) {
            world.truth.ourFailure(groups.of(speaker.number), world.now(), ofAMove);
        } else if (speaker.onRelay()) {
            world.truth.appStopped(groups.of(speaker.number), world.now());
        } else if (ofAMove) {
            // Given its station's own address and giving up: to the service no different from a person's stop.
            world.truth.either(groups.of(speaker.number), "speaker-gave-up-by-itself");
        }
        stop(speaker, TransportState.STOPPED);
        report(speaker);
    }

    /** 3.5: a relayed speaker stopped or given up while out of reach is given its music within the ten minutes. */
    void stoppedOutOfReach(Speaker speaker) {
        if (stations.test(speaker.uri)) {
            world.truth.outOfReach(groups.of(speaker.number), world.now());
        } else {
            world.truth.either(groups.of(speaker.number), "stopped-while-unreachable");
        }
    }

    /**
     * Version 3, section 2, OUT_OF_REACH: "one of our stations, on the relay's address or the station's own, whoever
     * started it".
     */
    static boolean ourStation(String uri) {
        return isRelayAddress(uri) || uri.equals(FAVOURITE_URI) || uri.equals(OTHER_URI);
    }

    private void gaveUp(Speaker speaker) {
        world.log("speaker " + speaker.number + " gives up by itself (looks like a person's stop)");
        if (!speaker.reachable) {
            stoppedOutOfReach(speaker);
        } else {
            world.truth.appStopped(groups.of(speaker.number), world.now());
        }
        stop(speaker, TransportState.STOPPED);
        report(speaker);
    }

    /**
     * A speaker off the network may lose its stream too: the relay finds its writes stuck some seconds on, and when the
     * speaker is back it says PLAYING with no sound, or that it stopped. All three are assumed, and drawn.
     */
    void losesStream(Speaker speaker) {
        if (speaker.station == null || world.draws("stream when away", speaker.number).nextInt(3) != 0) {
            return;
        }
        int generation = speaker.generation;
        world.in(2_000 + world.draws("stream when away", speaker.number).nextInt(20_000), () -> {
            if (speaker.generation != generation || speaker.station == null || speaker.reachable) {
                return;
            }
            world.log("speaker " + speaker.number + " takes no more of its stream");
            world.truth.owedAgain(groups.of(speaker.number), world.now());
            lost(speaker, EndReason.WRITE_STUCK);
            speaker.disconnect(EndReason.WRITE_STUCK);
            speaker.hollow = true;
            if (world.draws("stream when away", speaker.number).nextBoolean()) {
                stop(speaker, TransportState.STOPPED);
            }
        });
    }

    void stop(Speaker speaker, TransportState state) {
        speaker.generation++;
        speaker.state = state;
        speaker.loading = false;
        speaker.hollow = false;
        speaker.disconnect();
    }

    /** The service and its relay are gone: a speaker they were feeding stops in a moment. */
    void relayDied() {
        for (Speaker speaker : world.speakers) {
            if (speaker.station != null) {
                speaker.disconnect();
                // At once, or only when its buffer runs dry: nobody has measured which.
                Random away = world.draws("stream when away", speaker.number);
                long after = away.nextBoolean() ? 2_000 + away.nextInt(4_000)
                    : 15_000 + away.nextInt(7_000);
                later(speaker, speaker.generation, after, () -> {
                    // The room gets its music back (3.5), its ten minutes from now.
                    // Not for a room the new run first hears stopped: that one is left quiet (3.5, start-up).
                    if (speaker.firstHeard != null && speaker.firstHeard != TransportState.STOPPED
                            && speaker.firstHeard != TransportState.PAUSED) {
                        world.truth.owedAgain(groups.of(speaker.number), world.now());
                    }
                    stop(speaker, TransportState.STOPPED);
                    report(speaker);
                });
            }
        }
    }

    /** A person presses play in the Sonos app. */
    void appPlay(int number) {
        Speaker speaker = groups.head(number);
        if (speaker.vanished || speaker.moving()) {
            return;
        }
        if (speaker.uri.isEmpty()) {
            speaker.uri = FAVOURITE_URI;
            speaker.track = TRACK;
        }
        int silences = world.truth.room(speaker.number).silences;
        int generation = ++speaker.generation;
        speaker.usStartedAt = Long.MIN_VALUE;
        ModelStation station = speaker.onRelay() ? served.apply(speaker.uri) : null;
        if (speaker.onRelay() && station == null) {
            world.log("app play on speaker " + speaker.number + " finds nothing at the address");
            return;
        }
        later(speaker, generation, 300, () -> appStarted(speaker, station, silences));
    }

    private void appStarted(Speaker speaker, ModelStation station, int silences) {
        if (speaker.swappedAt > 0 && world.now() - speaker.swappedAt < 120_000_000_000L) {
            world.reach("a quiet swap and then a start in the app");
        }
        if (station != null) {
            station.connect(speaker.address);
            speaker.station = station;
            world.truth.connected(groups.of(speaker.number));
        }
        groups.of(speaker.number).forEach(member -> world.speaker(member).wantedSince = true);
        Room room = world.truth.room(speaker.number);
        if (room.silences != silences) {
            world.truth.startCrossedPause(groups.of(speaker.number));
        } else if (room.silenced && speaker.replacedByUs) {
            // 3.5's list: the address a failed load replaced, chosen again in the app, is not "seen".
            world.truth.ambiguous("replaced-address-chosen-again");
        } else if (speaker.reachable || !room.silenced || room.lastShownStill) {
            // 3.5: out of reach, only a start after a stop or pause the service knows of ends the silence.
            world.truth.appPlayed(groups.of(speaker.number), world.now());
        }
        playing(speaker);
    }

    /** A person presses stop, or pause, in the Sonos app. */
    void appStop(int number, TransportState to) {
        Speaker speaker = groups.head(number);
        boolean something = speaker.moving() || to == TransportState.STOPPED && speaker.state == TransportState.PAUSED;
        if (speaker.vanished || !something) {
            return;
        }
        List<Integer> group = groups.of(speaker.number);
        if (!speaker.reachable) {
            stoppedOutOfReach(speaker);
        } else if (speaker.loading && speaker.state == TransportState.TRANSITIONING
                && speaker.playAnsweredAt == Long.MIN_VALUE) {
            world.truth.either(group, "stop-during-load");
        } else if (speaker.leftOver && speaker.onRelay()) {
            // Before the next run has dealt with what was left over, a stop is no different from the relay's death.
            world.truth.either(group, "stop-before-left-over-recovery");
        } else {
            personActed(speaker, group, to);
        }
        stop(speaker, to);
        report(speaker);
    }

    private void personActed(Speaker speaker, List<Integer> group, TransportState to) {
        // Row 20 for a pause: a person's. Row 16's wasThere: a stop of what an unsure load of ours was to replace.
        if (to == TransportState.PAUSED) {
            world.truth.appPaused(group, world.now());
        } else if (speaker.replacedByUs && !speaker.onRelay()) {
            world.truth.stoppedReplaced(group, world.now());
        } else {
            world.truth.appStopped(group, world.now());
        }
    }

    /** The speaker sends what it now is, which arrives later, in order, or not at all. */
    void report(Speaker speaker) {
        report(speaker, false);
    }

    /** The stop our own load caused, whose report may arrive after others have been taken for a start of it. */
    void reportOwnStop(Speaker speaker) {
        report(speaker, true);
    }

    /** A report, no read, of the address still held being stopped or paused. */
    private void toldOfStop(Speaker speaker, TransportState state, String uri) {
        if ((state == TransportState.STOPPED || state == TransportState.PAUSED) && uri.equals(speaker.uri)) {
            groups.of(speaker.number).forEach(world.truth::stopReported);
        }
    }

    private boolean unheard(Speaker speaker) {
        return !speaker.reachable || speaker.vanished || world.lost(speaker.number);
    }

    private boolean lostReport(Speaker speaker) {
        boolean lost = unheard(speaker);
        if (lost && speaker.state == TransportState.STOPPED) {
            world.reach("a lost stop report");
        }
        return lost;
    }

    private void report(Speaker speaker, boolean ownStop) {
        if (scripted || lostReport(speaker)) {
            return;
        }
        TransportState state = speaker.state;
        String uri = speaker.uri;
        String track = speaker.track;
        int sounding = speaker.sounding;
        long taken = world.now();
        long at = Math.max(speaker.lastDelivery, world.now() + world.reportDelay(speaker.number) * 1_000_000L);
        speaker.lastDelivery = at;
        world.in((at - world.now()) / 1_000_000L, () -> {
            world.log("report of " + speaker.number + " arrives: " + state + " " + kind(uri));
            shown(speaker.number, state, sounding);
            toldOfStop(speaker, state, uri);
            speaker.loadSeen |= state == TransportState.PLAYING && uri.equals(speaker.uri) && taken - speaker.setAt > 0;
            if (state == TransportState.PLAYING || state == TransportState.TRANSITIONING) {
                speaker.movingShownAt = world.now();
            } else if (ownStop && speaker.playAnsweredAt != Long.MIN_VALUE && speaker.movingShownAt != Long.MIN_VALUE
                    && speaker.movingShownAt - speaker.setAt > 0) {
                // 3.5's list: our own stop after a report of the address it replaced is taken for a person's.
                world.truth.either(groups.of(speaker.number), "our-own-stop-arrives-late");
            }
            PlayerReport report = new PlayerReport(state, uri, AppSwitch.sourceOf(uri), null, null, track,
                TrackState.ABSENT, null, null, null);
            listeners.forEach(listener -> listener.playerReport(FakeIds.player(speaker.number), report));
        });
    }

    /** The service is shown a speaker's state. */
    void shown(int number, TransportState state, int sounding) {
        Speaker shown = world.speaker(number);
        if (shown.leftOver && shown.firstHeard == null) {
            shown.firstHeard = state;
        }
        for (int member : groups.of(number)) {
            if (state == TransportState.PLAYING) {
                if (sounding == world.truth.room(member).play) {
                    world.truth.shownPlaying(member);
                }
                world.truth.shownMoving(member);
                world.truth.knownMoving(List.of(member));
            } else if (state == TransportState.TRANSITIONING) {
                world.truth.knownMoving(List.of(member));
            } else if (state == TransportState.PAUSED || state == TransportState.STOPPED) {
                world.truth.shownStill(member);
            }
        }
    }

    static String kind(String uri) {
        if (uri.startsWith("x-rincon-mp3radio:")) {
            return "(relay)";
        }
        return uri.isEmpty() ? "(empty)" : uri.startsWith("x-rincon:") ? "(member)" : "(direct)";
    }

    static String trackOf(String uri) {
        if (isRelayAddress(uri)) {
            return uri;
        }
        return switch (uri) {
            case FAVOURITE_URI -> TRACK;
            case OTHER_URI -> OTHER_TRACK;
            default -> uri;
        };
    }

    static boolean isRelayAddress(String uri) {
        return RelayUris.key(uri).isPresent();
    }

    List<Speaker> speakers() {
        return new ArrayList<>(world.speakers);
    }
}
