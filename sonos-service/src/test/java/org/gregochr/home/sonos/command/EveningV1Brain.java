package org.gregochr.home.sonos.command;

import java.time.Duration;

/** Version 1 of the decision, and what was known by it: throwaway, kept so that the red run can be repeated. */
final class EveningV1Brain implements EveningBrain {

    private static final long QUICK = Duration.ofSeconds(30).toNanos();
    private static final long ASKED = Duration.ofSeconds(10).toNanos();
    private static final long NEVER = Long.MIN_VALUE / 2;

    private Restore.Last last = Restore.Last.NONE;
    private boolean reached;
    private boolean byApp;
    private boolean waits;
    private long pressAt = NEVER;
    private boolean asked;
    private boolean seenSincePress;
    private boolean undone;
    private Restore.Owed owed;
    private Restore.Owed before;
    private boolean seenBefore;
    private boolean connectedBefore;
    private String loaded;
    private String replaced;
    private boolean musicSeen;
    private boolean connected;
    private boolean awaiting;
    private long from = NEVER;
    private boolean woken;
    private boolean answered;
    private Restore.Doing doing;

    @Override
    public void press(boolean music, boolean ran, long now) {
        woken = true;
        last = music ? Restore.Last.MUSIC : Restore.Last.SILENCE;
        reached = ran;
        byApp = false;
        if (music) {
            pressAt = now;
            asked = true;
            seenSincePress = false;
            undone = false;
        }
    }

    @Override
    public void waiting(boolean is) {
        waits = is;
        woken = true;
    }

    @Override
    public void loadSent(By by, String address, String old, boolean playing, long now) {
        before = owed;
        seenBefore = musicSeen;
        connectedBefore = connected;
        woken = true;
        boolean own = by == By.RESTORE;
        int tries = own && owed != null ? owed.tries() + 1 : 0;
        long made = own && owed != null ? owed.madeAt() : now;
        owed = new Restore.Owed("key", Restore.Cause.LOADED, made, now + Restore.waitAfter(tries).toNanos(), tries,
            address.equals("RADIO_DIRECT") ? Restore.Loaded.DIRECT : Restore.Loaded.RELAY, Restore.Sureness.UNSURE,
            "RADIO_DIRECT".equals(old));
        loaded = address;
        replaced = old;
        musicSeen = false;
        connected = false;
        asked = false;
        from = now;
    }

    @Override
    public void outcome(Outcome outcome, long now) {
        if (outcome == Outcome.NEVER) {
            owed = before;
            musicSeen = seenBefore;
            connected = connectedBefore;
        } else if (outcome == Outcome.ANSWERED && owed != null) {
            owed = new Restore.Owed(owed.key(), owed.cause(), owed.madeAt(), owed.due(), owed.tries(), owed.loaded(),
                Restore.Sureness.SURE, owed.replacedIsDirect());
        }
    }

    @Override
    public void plainPlay(String address, long now) {
        // Version 1 knows no such debt.
    }

    @Override
    public void report(String address, Restore.Doing said, Restore.Evidence heard, long now) {
        if (said == Restore.Doing.PLAYING) {
            musicSeen = true;
            seenSincePress = true;
            connected |= heard.connectedSinceLoad();
            if (last == Restore.Last.SILENCE && doing != Restore.Doing.PLAYING) {
                last = Restore.Last.MUSIC;
                byApp = true;
            }
        } else if (said != Restore.Doing.TRANSITIONING && last != Restore.Last.SILENCE && !awaiting
                && (doing == Restore.Doing.PLAYING || doing == Restore.Doing.TRANSITIONING)) {
            last = Restore.Last.SILENCE;
            reached = true;
            byApp = true;
        }
        doing = said;
    }

    @Override
    public void judged(Restore.Cause cause, String address, Restore.Doing said, long now) {
        if (owed != null || last == Restore.Last.SILENCE) {
            return;
        }
        long due = cause == Restore.Cause.OUT_OF_REACH ? now + ASKED : now;
        owed = new Restore.Owed("key", cause, now, due, 0,
            address.equals("RADIO_DIRECT") ? Restore.Loaded.DIRECT : Restore.Loaded.RELAY, Restore.Sureness.SURE,
            false);
        loaded = address;
        replaced = null;
    }

    @Override
    public void offline(String address, Restore.Doing said, long now) {
        if (address.startsWith("RADIO") && (said == Restore.Doing.PLAYING || said == Restore.Doing.TRANSITIONING)) {
            judged(Restore.Cause.OUT_OF_REACH, address, said, now);
            awaiting = true;
        }
    }

    @Override
    public void firstWord(long now) {
        // Version 1 notes it at the first read answered.
    }

    @Override
    public void closing(long now) {
        // Version 1 says nothing of shutdown.
    }

    @Override
    public boolean owes() {
        return owed != null;
    }

    @Override
    public long from() {
        return from;
    }

    @Override
    public Restore.Decision decide(String address, Restore.Doing said, Restore.Evidence heard, long now) {
        answered = address != null;
        boolean quick = last == Restore.Last.SILENCE && byApp && !undone && !seenSincePress && pressAt != NEVER
            && now - pressAt <= QUICK;
        Restore.Intent intent = new Restore.Intent(last, reached, byApp, waits, false,
            asked && now - pressAt < ASKED, quick);
        Restore.Evidence evidence = new Restore.Evidence(connected || heard.connectedSinceLoad(), heard.audioSent(),
            heard.connectedNow(), heard.lastEnding());
        return Restore.decide(intent, owed,
            new Restore.Observation(shown(address), said, awaiting, musicSeen), evidence, now);
    }

    @Override
    public boolean woken() {
        boolean was = woken;
        woken = false;
        return was;
    }

    private Restore.Shown shown(String address) {
        if (address == null) {
            return Restore.Shown.NO_ANSWER;
        }
        if (address.equals("EMPTY")) {
            return Restore.Shown.UNREADABLE;
        }
        if (address.equals("RADIO_DIRECT")) {
            return Restore.Shown.OWN_DIRECT;
        }
        if (address.equals(loaded)) {
            return Restore.Shown.OWED_RELAY;
        }
        return address.equals(replaced) ? Restore.Shown.REPLACED : Restore.Shown.OTHER;
    }

    @Override
    public void apply(Restore.Decision decision, long now) {
        awaiting &= !answered;
        if (decision instanceof Restore.Leave leave) {
            owed = null;
            if (leave.why().silences()) {
                last = Restore.Last.SILENCE;
                reached = true;
                byApp = true;
            }
        } else if (decision instanceof Restore.Send && last == Restore.Last.SILENCE) {
            undone = true;
            last = Restore.Last.MUSIC;
        }
    }
}
